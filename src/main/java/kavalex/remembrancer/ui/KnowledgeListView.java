package kavalex.remembrancer.ui;

import javafx.geometry.Insets;
import javafx.scene.control.Button;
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
import kavalex.remembrancer.services.EditEntity;
import kavalex.remembrancer.services.KnowledgeService;
import kavalex.remembrancer.services.KnowledgeService.KnowledgeDetail;
import kavalex.remembrancer.services.KnowledgeService.KnowledgeRef;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.stereotype.Component;

import java.time.Instant;

/**
 * Экран знаний: просмотр каталога и переход в Markdown-редактор (шаг 05-09,
 * FR-EDIT-01, FR-K-07).
 *
 * <p>Слева — каталог без содержимого ({@link KnowledgeRef}), справа — прочитанное
 * по требованию содержимое ({@link KnowledgeDetail}). Правка открывается через
 * {@link EditCoordinator} — сама панель БД не пишет.
 *
 * <p>Категория приходит из {@code services} как {@link kavalex.remembrancer.services.KnowledgeCategory},
 * поэтому {@code ui} не зависит от {@code storage} (граница {@code ui ∤ storage}).
 * Контролы создаются лениво: Spring создаёт бин до инициализации JavaFX toolkit.
 *
 * <p>Чтения из БД выполняются на {@code chatExecutor} через {@link FxTasks}
 * (05-audit-fixup/05): синхронный вызов на FX-потоке блокировал отрисовку.
 */
@Component
@Slf4j
@RequiredArgsConstructor
public class KnowledgeListView {

    /** Лимит каталога: знаний немного, полная таблица не нужна. */
    public static final int CATALOG_LIMIT = 200;

    private final I18n i18n;
    private final KnowledgeService knowledgeService;
    private final EditCoordinator editCoordinator;
    @Qualifier("chatExecutor")
    private final TaskExecutor executor;

    private BorderPane root;
    private ListView<KnowledgeRef> list;
    private TextArea detailArea;
    private Label statusLabel;
    private Button editButton;
    private boolean built;

    public BorderPane getRoot() {
        ensureBuilt();
        return root;
    }

    /** Перечитывает каталог знаний в фоне. */
    public void refresh() {
        ensureBuilt();
        FxTasks.run(
                executor,
                () -> knowledgeService.catalog(CATALOG_LIMIT),
                items -> {
                    list.getItems().setAll(items);
                    detailArea.clear();
                    statusLabel.setText(items.isEmpty()
                            ? i18n.get("knowledge.list.empty")
                            : items.size() + " " + i18n.get("knowledge.count.suffix"));
                    updateButtons();
                },
                error -> {
                    log.error("Не удалось загрузить каталог знаний", error);
                    detailArea.setText(i18n.get("knowledge.error", String.valueOf(error.getMessage())));
                });
    }

    private void ensureBuilt() {
        if (built) {
            return;
        }
        Label title = new Label(i18n.get("knowledge.list.title"));
        title.setStyle("-fx-font-weight: bold;");

        list = new ListView<>();
        list.setPrefWidth(340);
        list.setCellFactory(v -> new ListCell<>() {
            @Override
            protected void updateItem(KnowledgeRef item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) {
                    setText(null);
                } else {
                    String marker = item.needsReview() ? "⚠ " : "";
                    setText(marker + formatDate(item.reviewAfter()) + " · ["
                            + item.category().dbValue() + "] " + item.displayName());
                }
            }
        });
        list.getSelectionModel().selectedItemProperty().addListener((obs, oldV, newV) -> {
            showDetail(newV);
            updateButtons();
        });

        Button refreshButton = new Button(i18n.get("knowledge.list.refresh"));
        refreshButton.setOnAction(e -> refresh());

        editButton = new Button(i18n.get("knowledge.list.edit"));
        editButton.setOnAction(e -> onEdit());

        HBox topBar = new HBox(title, refreshButton);
        topBar.setSpacing(8);
        HBox.setHgrow(title, Priority.ALWAYS);

        HBox actions = new HBox(editButton);
        actions.setSpacing(8);

        VBox left = new VBox(topBar, list, actions);
        left.setSpacing(8);
        left.setPadding(new Insets(8));

        detailArea = new TextArea();
        detailArea.setEditable(false);
        detailArea.setWrapText(true);
        detailArea.setPromptText(i18n.get("knowledge.list.prompt"));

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
        editButton.setDisable(none);
    }

    private void showDetail(KnowledgeRef ref) {
        if (ref == null) {
            detailArea.clear();
            return;
        }
        String knowledgeId = ref.knowledgeId();
        detailArea.setText("");
        FxTasks.run(
                executor,
                () -> knowledgeService.findDetail(knowledgeId),
                detail -> detail.ifPresentOrElse(
                        d -> detailArea.setText(i18n.get("knowledge.list.detail.title",
                                d.displayName(), d.category().dbValue()) + "\n\n" + d.content()),
                        () -> detailArea.setText(i18n.get("knowledge.list.missing"))),
                error -> {
                    log.error("Не удалось прочитать знание {}", knowledgeId, error);
                    detailArea.setText(i18n.get("knowledge.error", String.valueOf(error.getMessage())));
                });
    }

    private void onEdit() {
        KnowledgeRef selected = list.getSelectionModel().getSelectedItem();
        if (selected == null) {
            return;
        }
        editCoordinator.open(EditEntity.KNOWLEDGE, selected.knowledgeId());
    }

    private static String formatDate(Instant instant) {
        return instant == null ? "" : UiFormats.formatDateTime(instant);
    }
}
