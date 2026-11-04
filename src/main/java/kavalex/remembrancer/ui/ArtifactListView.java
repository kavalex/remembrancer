package kavalex.remembrancer.ui;

import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ChoiceDialog;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.SplitPane;
import javafx.scene.control.TextArea;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import kavalex.remembrancer.i18n.I18n;
import kavalex.remembrancer.services.ArtifactService;
import kavalex.remembrancer.services.EditEntity;
import kavalex.remembrancer.services.ArtifactService.ArtifactDetail;
import kavalex.remembrancer.services.ArtifactService.ArtifactRef;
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
 * Экран артефактов с просмотром, удалением и перепривязкой (шаг 05-02, FR-A-07, FR-A-08).
 *
 * <p>Слева — список {@link ArtifactRef} по убыванию даты создания; справа — превью
 * содержимого {@link ArtifactDetail}. Кнопки «Удалить» и «Перепривязать» доступны только
 * при выбранном элементе.
 *
 * <p>Дефект {@code SessionListView} (шаг 04-audit-fixup/02) здесь не повторяется:
 * {@link #updateButtons()} вызывается и из {@link #refresh()}, и из listener'а выбора.
 *
 * <p>Сервисы вызываются на {@code chatExecutor}, UI обновляется через
 * {@link Platform#runLater} (ENGINEERING §3.5). UI не знает о {@code storage} —
 * работает только с DTO {@code services} (граница {@code ui ∤ storage}).
 */
@Component
@Slf4j
@RequiredArgsConstructor
public class ArtifactListView {

    /** Лимит списка — объём локальный, пагинация не нужна. */
    public static final int RECENT_LIMIT = 200;

    private final I18n i18n;
    private final ArtifactService artifactService;
    private final TopicUiService topicUiService;
    private final EditCoordinator editCoordinator;
    @Qualifier("chatExecutor")
    private final TaskExecutor executor;

    private BorderPane root;
    private ListView<ArtifactRef> list;
    private TextArea detailArea;
    private Label statusLabel;
    private Button deleteButton;
    private Button reassignButton;
    private Button editButton;
    private boolean built;

    public BorderPane getRoot() {
        ensureBuilt();
        return root;
    }

    /**
     * Перечитывает список артефактов в фоне (05-audit-fixup/05).
     */
    public void refresh() {
        ensureBuilt();
        FxTasks.run(
                executor,
                () -> artifactService.recent(RECENT_LIMIT),
                items -> {
                    list.getItems().setAll(items);
                    detailArea.clear();
                    statusLabel.setText(items.isEmpty()
                            ? i18n.get("artifact.list.empty")
                            : items.size() + " " + i18n.get("artifact.count.suffix"));
                    updateButtons();
                },
                error -> {
                    log.error("Не удалось загрузить список артефактов", error);
                    detailArea.setText(i18n.get("artifact.list.error", String.valueOf(error.getMessage())));
                });
    }

    private void ensureBuilt() {
        if (built) {
            return;
        }
        Label title = new Label(i18n.get("artifact.list.title"));
        title.setStyle("-fx-font-weight: bold;");

        list = new ListView<>();
        list.setPrefWidth(340);
        list.setCellFactory(v -> new ListCell<>() {
            @Override
            protected void updateItem(ArtifactRef item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) {
                    setText(null);
                } else {
                    setText(formatDate(item.created()) + " · [" + item.type() + "] "
                            + item.title());
                }
            }
        });
        list.getSelectionModel().selectedItemProperty().addListener((obs, oldV, newV) -> {
            showDetail(newV);
            updateButtons();
        });

        Button refreshButton = new Button(i18n.get("artifact.list.refresh"));
        refreshButton.setOnAction(e -> refresh());

        deleteButton = new Button(i18n.get("artifact.list.delete"));
        deleteButton.setOnAction(e -> onDelete());

        reassignButton = new Button(i18n.get("artifact.list.reassign"));
        reassignButton.setOnAction(e -> onReassign());

        editButton = new Button(i18n.get("artifact.list.edit"));
        editButton.setOnAction(e -> onEdit());

        HBox topBar = new HBox(title, refreshButton);
        topBar.setSpacing(8);
        HBox.setHgrow(title, Priority.ALWAYS);

        HBox actions = new HBox(editButton, deleteButton, reassignButton);
        actions.setSpacing(8);

        VBox left = new VBox(topBar, list, actions);
        left.setSpacing(8);
        left.setPadding(new Insets(8));

        detailArea = new TextArea();
        detailArea.setEditable(false);
        detailArea.setWrapText(true);
        detailArea.setPromptText(i18n.get("artifact.detail.empty"));

        VBox right = new VBox(detailArea);
        right.setSpacing(8);
        right.setPadding(new Insets(8));
        VBox.setVgrow(detailArea, Priority.ALWAYS);

        SplitPane split = new SplitPane(left, right);
        split.setDividerPositions(0.4);

        statusLabel = new Label();

        root = new BorderPane(split);
        root.setBottom(statusLabel);
        BorderPane.setMargin(statusLabel, new Insets(0, 8, 8, 8));

        built = true;
        updateButtons();
    }

    private void updateButtons() {
        boolean none = list == null || list.getSelectionModel().getSelectedItem() == null;
        deleteButton.setDisable(none);
        reassignButton.setDisable(none);
        editButton.setDisable(none);
    }

    private void showDetail(ArtifactRef ref) {
        if (ref == null) {
            detailArea.clear();
            return;
        }
        String artifactId = ref.artifactId();
        detailArea.setText("");
        FxTasks.run(
                executor,
                () -> artifactService.findDetail(artifactId),
                detail -> detail.ifPresentOrElse(
                        d -> detailArea.setText(i18n.get("artifact.detail.title", formatDate(d.created()))
                                + "\n" + i18n.get("artifact.detail.type", d.type())
                                + "\n\n" + d.content()),
                        () -> detailArea.setText(i18n.get("artifact.detail.missing"))),
                error -> {
                    log.error("Не удалось прочитать артефакт {}", artifactId, error);
                    detailArea.setText(i18n.get("artifact.list.error", String.valueOf(error.getMessage())));
                });
    }

    /** Открывает выбранный артефакт в Markdown-редакторе (шаг 05-09). */
    private void onEdit() {
        ArtifactRef selected = list.getSelectionModel().getSelectedItem();
        if (selected == null) {
            return;
        }
        editCoordinator.open(EditEntity.ARTIFACT, selected.artifactId());
    }

    private void onDelete() {
        ArtifactRef selected = list.getSelectionModel().getSelectedItem();
        if (selected == null) {
            return;
        }
        Alert confirm = new Alert(Alert.AlertType.CONFIRMATION,
                i18n.get("artifact.list.delete.confirm"), ButtonType.OK, ButtonType.CANCEL);
        confirm.setHeaderText(null);
        Optional<ButtonType> answer = confirm.showAndWait();
        if (answer.isEmpty() || answer.get() != ButtonType.OK) {
            return;
        }
        String artifactId = selected.artifactId();
        executor.execute(() -> {
            try {
                artifactService.delete(artifactId);
                Platform.runLater(this::refresh);
            } catch (RuntimeException e) {
                log.error("Не удалось удалить артефакт {}", artifactId, e);
                Platform.runLater(() -> showError(i18n.get("artifact.list.error", e.getMessage())));
            }
        });
    }

    private void onReassign() {
        ArtifactRef selected = list.getSelectionModel().getSelectedItem();
        if (selected == null) {
            return;
        }
        String artifactId = selected.artifactId();
        FxTasks.run(
                executor,
                topicUiService::activeTopics,
                topics -> chooseAndReassign(artifactId, topics),
                error -> {
                    log.error("Не удалось получить список тем", error);
                    showError(i18n.get("artifact.list.error", String.valueOf(error.getMessage())));
                });
    }

    private void chooseAndReassign(String artifactId, List<TopicSummary> topics) {
        List<String> names = new ArrayList<>();
        names.add(i18n.get("artifact.list.reassign.none"));
        topics.forEach(t -> names.add(t.displayName()));

        ChoiceDialog<String> dialog = new ChoiceDialog<>(names.get(0), names);
        dialog.setTitle(i18n.get("artifact.list.reassign.title"));
        dialog.setHeaderText(null);
        dialog.setContentText(i18n.get("artifact.list.reassign"));
        Optional<String> choice = dialog.showAndWait();
        if (choice.isEmpty()) {
            return;
        }

        int index = names.indexOf(choice.get());
        String topicId = index <= 0 ? null : topics.get(index - 1).topicId();
        executor.execute(() -> {
            try {
                artifactService.reassign(artifactId, topicId);
                Platform.runLater(this::refresh);
            } catch (RuntimeException e) {
                log.error("Не удалось перепривязать артефакт {}", artifactId, e);
                Platform.runLater(() -> showError(i18n.get("artifact.list.error", e.getMessage())));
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
