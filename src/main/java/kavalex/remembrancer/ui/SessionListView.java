package kavalex.remembrancer.ui;

import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.SplitPane;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import kavalex.remembrancer.i18n.I18n;
import kavalex.remembrancer.services.ArchiveProcessingService;
import kavalex.remembrancer.services.SessionListService;
import kavalex.remembrancer.services.SessionListService.SessionRef;
import kavalex.remembrancer.services.SummaryRef;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Экран истории сессий и разбора архива (шаг 04-03, FR-M-06, WF-8).
 *
 * <p>Слева — список сессий ({@link SessionRef}); справа — саммари выбранной сессии и
 * кнопки «Создать саммари», «Перегенерировать», «Удалить».
 *
 * <p>Сервисы вызываются на {@code chatExecutor}, UI обновляется через
 * {@link Platform#runLater} (ENGINEERING §3.5). UI не знает о {@code storage} —
 * работает только с DTO {@code services} (граница {@code ui ∤ storage}).
 */
@Component
@Slf4j
@RequiredArgsConstructor
public class SessionListView {

    /** Лимит списка — объём локальный, пагинация не нужна (шаг 04-03 §4). */
    public static final int RECENT_LIMIT = 200;

    private final I18n i18n;
    private final SessionListService sessionListService;
    private final ArchiveProcessingService archiveProcessingService;
    @Qualifier("chatExecutor")
    private final TaskExecutor executor;

    private BorderPane root;
    private ListView<SessionRef> sessionList;
    private ListView<SummaryRef> summaryList;
    private Label summaryStatus;
    private Button createButton;
    private Button regenerateButton;
    private Button deleteButton;
    private boolean built;

    public BorderPane getRoot() {
        ensureBuilt();
        return root;
    }

    /**
     * Перечитывает список сессий.
     *
     * <p>Чтение выполняется на {@code chatExecutor} через {@link FxTasks}: панель
     * открывается при выборе таба, и синхронный SQLite-запрос на FX-потоке подвешивал
     * отрисовку (05-audit-17).
     */
    public void refresh() {
        ensureBuilt();
        FxTasks.run(
                executor,
                () -> sessionListService.recent(RECENT_LIMIT),
                this::showSessions,
                this::showRefreshError);
    }

    private void showSessions(List<SessionRef> items) {
        sessionList.getItems().setAll(items);
        summaryList.getItems().clear();
        summaryStatus.setText(items.isEmpty()
                ? i18n.get("session.list.empty")
                : items.size() + " " + i18n.get("session.count.suffix"));
        updateButtons();
    }

    private void showRefreshError(Throwable error) {
        log.error("Не удалось загрузить список сессий: {}", error.getMessage(), error);
        showError(i18n.get("session.list.error", String.valueOf(error.getMessage())));
    }

    private void ensureBuilt() {
        if (built) {
            return;
        }
        Label title = new Label(i18n.get("session.list.title"));
        title.setStyle("-fx-font-weight: bold;");

        sessionList = new ListView<>();
        sessionList.setPrefWidth(340);
        sessionList.setCellFactory(v -> new ListCell<>() {
            @Override
            protected void updateItem(SessionRef item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) {
                    setText(null);
                } else {
                    String topic = item.topicDisplayName() != null
                            ? item.topicDisplayName()
                            : i18n.get("session.list.topic.none");
                    String reason = item.endReason() != null ? item.endReason() : "—";
                    setText(formatDate(item.startedAt()) + " · " + topic
                            + " · " + item.messageCount() + " · " + reason
                            + (item.processed() ? " ✓" : ""));
                }
            }
        });
        sessionList.getSelectionModel().selectedItemProperty()
                .addListener((obs, oldV, newV) -> loadSummaries(newV));

        Button refreshButton = new Button(i18n.get("session.list.refresh"));
        refreshButton.setOnAction(e -> refresh());

        HBox topBar = new HBox(title, refreshButton);
        topBar.setSpacing(8);
        HBox.setHgrow(title, Priority.ALWAYS);

        VBox left = new VBox(topBar, sessionList);
        left.setSpacing(8);
        left.setPadding(new Insets(8));

        summaryList = new ListView<>();
        summaryList.setCellFactory(v -> new ListCell<>() {
            @Override
            protected void updateItem(SummaryRef item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) {
                    setText(null);
                } else {
                    setText(formatDate(item.created()) + " — " + item.snippet());
                }
            }
        });
        summaryList.getSelectionModel().selectedItemProperty()
                .addListener((obs, oldV, newV) -> updateButtons());

        createButton = new Button(i18n.get("session.list.create"));
        createButton.setOnAction(e -> onCreate());
        regenerateButton = new Button(i18n.get("session.list.regenerate"));
        regenerateButton.setOnAction(e -> onRegenerate());
        deleteButton = new Button(i18n.get("session.list.delete"));
        deleteButton.setOnAction(e -> onDelete());

        HBox actions = new HBox(createButton, regenerateButton, deleteButton);
        actions.setSpacing(8);

        summaryStatus = new Label();

        VBox right = new VBox(actions, summaryList, summaryStatus);
        right.setSpacing(8);
        right.setPadding(new Insets(8));

        SplitPane split = new SplitPane(left, right);
        split.setDividerPositions(0.4);

        root = new BorderPane(split);
        built = true;
        updateButtons();
    }

    private void updateButtons() {
        SessionRef session = sessionList.getSelectionModel().getSelectedItem();
        SummaryRef summary = summaryList.getSelectionModel().getSelectedItem();
        createButton.setDisable(session == null);
        regenerateButton.setDisable(summary == null);
        deleteButton.setDisable(summary == null);
    }

    private void loadSummaries(SessionRef session) {
        if (session == null) {
            summaryList.getItems().clear();
            updateButtons();
            return;
        }
        FxTasks.run(
                executor,
                () -> archiveProcessingService.summariesOf(session.sessionId()),
                this::showSummaries,
                this::showSummariesError);
    }

    private void showSummaries(List<SummaryRef> items) {
        summaryList.getItems().setAll(items);
        summaryStatus.setText(items.isEmpty()
                ? i18n.get("session.list.summaries.empty")
                : items.size() + " " + i18n.get("summary.count.suffix"));
        updateButtons();
    }

    private void showSummariesError(Throwable error) {
        log.error("Не удалось загрузить саммари сессии: {}", error.getMessage(), error);
        showError(i18n.get("session.list.error", String.valueOf(error.getMessage())));
    }

    private void onCreate() {
        SessionRef session = sessionList.getSelectionModel().getSelectedItem();
        if (session == null) {
            return;
        }
        String sessionId = session.sessionId();
        executor.execute(() -> {
            try {
                archiveProcessingService.createSummary(sessionId);
                Platform.runLater(() -> loadSummaries(session));
            } catch (RuntimeException e) {
                log.error("Не удалось создать саммари для сессии {}", sessionId, e);
                Platform.runLater(() -> showError(i18n.get("session.list.error", e.getMessage())));
            }
        });
    }

    private void onRegenerate() {
        SummaryRef summary = summaryList.getSelectionModel().getSelectedItem();
        SessionRef session = sessionList.getSelectionModel().getSelectedItem();
        if (summary == null || session == null) {
            return;
        }
        Alert confirm = new Alert(Alert.AlertType.CONFIRMATION,
                i18n.get("summary.regenerate.confirm"), ButtonType.OK, ButtonType.CANCEL);
        confirm.setHeaderText(null);
        Optional<ButtonType> answer = confirm.showAndWait();
        if (answer.isEmpty() || answer.get() != ButtonType.OK) {
            return;
        }
        String summaryId = summary.summaryId();
        executor.execute(() -> {
            try {
                archiveProcessingService.regenerate(summaryId);
                Platform.runLater(() -> loadSummaries(session));
            } catch (RuntimeException e) {
                log.error("Не удалось перегенерировать саммари {}", summaryId, e);
                Platform.runLater(() -> showError(i18n.get("summary.regenerate.error", e.getMessage())));
            }
        });
    }

    private void onDelete() {
        SummaryRef summary = summaryList.getSelectionModel().getSelectedItem();
        SessionRef session = sessionList.getSelectionModel().getSelectedItem();
        if (summary == null || session == null) {
            return;
        }
        Alert confirm = new Alert(Alert.AlertType.CONFIRMATION,
                i18n.get("summary.delete.confirm"), ButtonType.OK, ButtonType.CANCEL);
        confirm.setHeaderText(null);
        Optional<ButtonType> answer = confirm.showAndWait();
        if (answer.isEmpty() || answer.get() != ButtonType.OK) {
            return;
        }
        String summaryId = summary.summaryId();
        executor.execute(() -> {
            try {
                archiveProcessingService.deleteSummary(summaryId);
                Platform.runLater(() -> loadSummaries(session));
            } catch (RuntimeException e) {
                log.error("Не удалось удалить саммари {}", summaryId, e);
                Platform.runLater(() -> showError(i18n.get("summary.delete.error", e.getMessage())));
            }
        });
    }

    private void showError(String message) {
        Alert alert = new Alert(Alert.AlertType.ERROR, message, ButtonType.OK);
        alert.setHeaderText(null);
        alert.showAndWait();
    }

    private static String formatDate(Instant instant) {
        return UiFormats.formatDateTime(instant);
    }
}
