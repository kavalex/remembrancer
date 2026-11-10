package kavalex.remembrancer.ui;

import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Orientation;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ChoiceDialog;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.control.SplitPane;
import javafx.scene.control.TextArea;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import kavalex.remembrancer.i18n.I18n;
import kavalex.remembrancer.services.EditEntity;
import kavalex.remembrancer.services.SummaryDetail;
import kavalex.remembrancer.services.SummaryRef;
import kavalex.remembrancer.services.SummaryRegenerationService;
import kavalex.remembrancer.services.SummaryService;
import kavalex.remembrancer.services.TopicSummary;
import kavalex.remembrancer.services.TopicUiService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Панель сохранённых L1-саммари с операциями удаления и перепривязки
 * (шаги 02-05, 04-01; FR-M-02/03/05/08, NFR-U-01).
 *
 * <p>Слева — плоский список {@link SummaryRef}, отсортированный по {@code created DESC}
 * (LIMIT = {@link #RECENT_LIMIT} = 50). По клику — детальное содержимое {@link SummaryDetail}
 * в read-only {@code TextArea}. Под списком — кнопки «Удалить» и «Перепривязать»,
 * доступные только при выбранном элементе.
 *
 * <p>Кнопка «В редактор» (шаг 05-09, FR-M-04) открывает {@link EditCoordinator}; сам
 * диалог и сохранение живут вне панели, чтобы не дублировать путь записи.
 *
 * <p>Все обращения к сервисам выполняются на {@code chatExecutor}, обновление UI —
 * через {@link Platform#runLater} (ENGINEERING §3.5). UI получает только DTO из
 * {@code services}-слоя (граница {@code ui ∤ storage}, ENGINEERING §1).
 *
 * <p>Контролы создаются лениво в {@link #getRoot()} — Spring создаёт бин раньше,
 * чем инициализируется JavaFX toolkit (см. {@link ChatView}).
 */
@Component
@Slf4j
@RequiredArgsConstructor
public class SummaryView {

    /** Жёсткий лимит списка — не грузить всю таблицу (шаг 02-05 §5). */
    public static final int RECENT_LIMIT = 50;

    private final I18n i18n;
    private final SummaryService summaryService;
    private final SummaryRegenerationService regenerationService;
    private final TopicUiService topicUiService;
    private final EditCoordinator editCoordinator;
    @Qualifier("chatExecutor")
    private final TaskExecutor executor;

    private BorderPane root;
    private ListView<SummaryRef> list;
    private TextArea detailArea;
    private Label statusLabel;
    private Button deleteButton;
    private Button reassignButton;
    private Button regenerateButton;
    private Button editButton;
    private String topicFilter;
    private boolean built;

    public BorderPane getRoot() {
        ensureBuilt();
        return root;
    }

    /**
     * Перечитывает список саммари из БД.
     *
     * <p>Вызывается из {@link MainWindow} по {@link MainWindowReadyEvent},
     * по кнопке «Обновить» и после удаления/перепривязки.
     */
    public void refresh() {
        ensureBuilt();
        String filter = topicFilter;
        FxTasks.run(
                executor,
                () -> filter == null
                        ? summaryService.recentSummaries(RECENT_LIMIT)
                        : summaryService.recentByTopic(filter, RECENT_LIMIT),
                items -> {
                    list.getItems().setAll(items);
                    if (items.isEmpty()) {
                        statusLabel.setText(i18n.get("summary.list.empty"));
                    } else {
                        statusLabel.setText(items.size() + " " + i18n.get("summary.count.suffix"));
                    }
                    updateActionButtons();
                },
                error -> {
                    log.error("Не удалось загрузить список саммари", error);
                    statusLabel.setText(i18n.get("summary.list.error", String.valueOf(error.getMessage())));
                });
    }

    /**
     * Показывает саммари выбранной темы (шаг 04-audit-fixup/04, FR-M-06).
     *
     * @param topicId идентификатор темы либо {@code null} — «все темы»
     */
    public void showTopic(String topicId) {
        ensureBuilt();
        this.topicFilter = topicId;
        list.getSelectionModel().clearSelection();
        detailArea.clear();
        refresh();
    }

    private void ensureBuilt() {
        if (built) {
            return;
        }
        Label title = new Label(i18n.get("summary.panel.title"));
        title.setStyle("-fx-font-weight: bold;");

        list = new ListView<>();
        list.setPrefWidth(300);
        list.setCellFactory(v -> new javafx.scene.control.ListCell<>() {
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
        list.getSelectionModel().selectedItemProperty().addListener((obs, oldV, newV) -> {
            showDetail(newV);
            updateActionButtons();
        });

        Button refreshButton = new Button(i18n.get("summary.refresh"));
        refreshButton.setOnAction(e -> refresh());

        deleteButton = new Button(i18n.get("summary.delete"));
        deleteButton.setOnAction(e -> onDelete());

        reassignButton = new Button(i18n.get("summary.reassign"));
        reassignButton.setOnAction(e -> onReassign());

        regenerateButton = new Button(i18n.get("summary.regenerate"));
        regenerateButton.setOnAction(e -> onRegenerate());

        editButton = new Button(i18n.get("summary.edit"));
        editButton.setOnAction(e -> onEdit());

        HBox topBar = new HBox(title, refreshButton);
        topBar.setSpacing(8);
        HBox.setHgrow(title, Priority.ALWAYS);

        HBox actions = new HBox(regenerateButton, editButton, deleteButton, reassignButton);
        actions.setSpacing(8);

        detailArea = new TextArea();
        detailArea.setEditable(false);
        detailArea.setWrapText(true);
        detailArea.setPrefRowCount(8);
        detailArea.setPromptText(i18n.get("summary.detail.prompt"));

        statusLabel = new Label();

        // 05-audit-59: раньше list и detailArea делили высоту через BorderPane(top, center),
        // и ListView забирал всю вычисленную высоту (332 px из 441), а detailArea сжималась
        // до 39 px — то есть до полоски, в которой не видно текста саммари. Теперь два
        // содержательных региона делят остаток панели через SplitPane: видны оба при любом
        // размере окна, пропорция — за пользователем. Mins сброшены, иначе SplitPane
        // складывает минимальные высоты детей и раздувает панель (тот же дефект, что
        // 05-audit-57 в левой колонке главного окна).
        SplitPane listAndDetail = new SplitPane(list, detailArea);
        listAndDetail.setOrientation(Orientation.VERTICAL);
        listAndDetail.setDividerPositions(0.45);
        listAndDetail.setMinHeight(0);
        list.setMinHeight(0);
        detailArea.setMinHeight(0);
        VBox.setVgrow(listAndDetail, Priority.ALWAYS);

        VBox left = new VBox(topBar, listAndDetail, actions, statusLabel);
        left.setSpacing(8);
        left.setPadding(new Insets(8));

        root = new BorderPane();
        root.setCenter(left);

        built = true;
        updateActionButtons();
    }

    private void updateActionButtons() {
        boolean none = list == null || list.getSelectionModel().getSelectedItem() == null;
        deleteButton.setDisable(none);
        reassignButton.setDisable(none);
        regenerateButton.setDisable(none);
        editButton.setDisable(none);
    }

    /**
     * Открывает выбранное саммари в Markdown-редакторе (шаг 05-09, FR-M-04).
     *
     * <p>Редактор открывается на FX-потоке; загрузка и сохранение идут в
     * {@link EditCoordinator} на {@code chatExecutor}.
     */
    private void onEdit() {
        SummaryRef selected = list.getSelectionModel().getSelectedItem();
        if (selected == null) {
            return;
        }
        editCoordinator.open(EditEntity.SUMMARY, selected.summaryId());
    }

    private void showDetail(SummaryRef ref) {
        if (ref == null) {
            detailArea.clear();
            return;
        }
        String summaryId = ref.summaryId();
        detailArea.setText("");
        FxTasks.run(
                executor,
                () -> summaryService.findDetail(summaryId),
                detail -> detail.ifPresentOrElse(
                        d -> detailArea.setText(
                                i18n.get("summary.detail.title", formatDate(d.created())) + "\n\n" + d.content()),
                        () -> detailArea.setText(i18n.get("summary.detail.missing"))),
                error -> {
                    log.error("Не удалось прочитать саммари {}", summaryId, error);
                    detailArea.setText(i18n.get("summary.list.error", String.valueOf(error.getMessage())));
                });
    }

    /**
     * Подтверждение и удаление выбранного саммари (FR-M-05, FR-M-08).
     *
     * <p>Сервис вызывается на {@code chatExecutor}; ошибка показывается через
     * {@link Alert} в FX-потоке, без fallback (D-FAIL-FAST).
     */
    private void onDelete() {
        SummaryRef selected = list.getSelectionModel().getSelectedItem();
        if (selected == null) {
            return;
        }
        Alert confirm = new Alert(Alert.AlertType.CONFIRMATION,
                i18n.get("summary.delete.confirm"), ButtonType.OK, ButtonType.CANCEL);
        confirm.setHeaderText(null);
        Optional<ButtonType> answer = confirm.showAndWait();
        if (answer.isEmpty() || answer.get() != ButtonType.OK) {
            return;
        }
        String summaryId = selected.summaryId();
        executor.execute(() -> {
            try {
                summaryService.deleteSummary(summaryId);
                Platform.runLater(() -> {
                    detailArea.clear();
                    refresh();
                });
            } catch (RuntimeException e) {
                log.error("Не удалось удалить саммари {}", summaryId, e);
                Platform.runLater(() -> showError(i18n.get("summary.delete.error", e.getMessage())));
            }
        });
    }

    /**
     * Выбор темы и перепривязка выбранного саммари (FR-M-08).
     */
    private void onReassign() {
        SummaryRef selected = list.getSelectionModel().getSelectedItem();
        if (selected == null) {
            return;
        }
        String summaryId = selected.summaryId();
        FxTasks.run(
                executor,
                topicUiService::activeTopics,
                topics -> chooseAndReassign(summaryId, topics),
                error -> {
                    log.error("Не удалось получить список тем", error);
                    showError(i18n.get("summary.reassign.error", String.valueOf(error.getMessage())));
                });
    }

    private void chooseAndReassign(String summaryId, List<TopicSummary> topics) {
        if (topics.isEmpty()) {
            showError(i18n.get("summary.reassign.error", i18n.get("topic.command.empty")));
            return;
        }

        List<String> names = new ArrayList<>();
        names.add(i18n.get("summary.reassign.none"));
        topics.forEach(t -> names.add(t.displayName()));

        ChoiceDialog<String> dialog = new ChoiceDialog<>(names.get(0), names);
        dialog.setTitle(i18n.get("summary.reassign.title"));
        dialog.setHeaderText(null);
        dialog.setContentText(i18n.get("summary.reassign"));
        Optional<String> choice = dialog.showAndWait();
        if (choice.isEmpty()) {
            return;
        }

        int index = names.indexOf(choice.get());
        String topicId = index <= 0 ? null : topics.get(index - 1).topicId();
        executor.execute(() -> {
            try {
                summaryService.reassignSummary(summaryId, topicId);
                Platform.runLater(this::refresh);
            } catch (RuntimeException e) {
                log.error("Не удалось перепривязать саммари {}", summaryId, e);
                Platform.runLater(() -> showError(i18n.get("summary.reassign.error", e.getMessage())));
            }
        });
    }

    /**
     * Перегенерация выбранного саммари новой ревизией (FR-M-05, FR-M-06).
     *
     * <p>LLM-вызов идёт на {@code chatExecutor}; старая ревизия помечается
     * {@code superseded_by}, поэтому история сохраняется.
     */
    private void onRegenerate() {
        SummaryRef selected = list.getSelectionModel().getSelectedItem();
        if (selected == null) {
            return;
        }
        Alert confirm = new Alert(Alert.AlertType.CONFIRMATION,
                i18n.get("summary.regenerate.confirm"), ButtonType.OK, ButtonType.CANCEL);
        confirm.setHeaderText(null);
        Optional<ButtonType> answer = confirm.showAndWait();
        if (answer.isEmpty() || answer.get() != ButtonType.OK) {
            return;
        }
        String summaryId = selected.summaryId();
        executor.execute(() -> {
            try {
                regenerationService.regenerate(summaryId);
                Platform.runLater(() -> {
                    detailArea.clear();
                    list.getSelectionModel().clearSelection();
                    refresh();
                });
            } catch (RuntimeException e) {
                log.error("Не удалось перегенерировать саммари {}", summaryId, e);
                Platform.runLater(() -> showError(i18n.get("summary.regenerate.error", e.getMessage())));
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
