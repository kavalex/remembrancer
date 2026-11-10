package kavalex.remembrancer.ui;

import javafx.scene.control.Label;
import javafx.scene.control.TreeCell;
import javafx.scene.control.TreeItem;
import javafx.scene.control.TreeView;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.VBox;
import kavalex.remembrancer.i18n.I18n;
import kavalex.remembrancer.services.TopicSummary;
import kavalex.remembrancer.services.TopicUiService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.function.Consumer;

/**
 * Левая панель с деревом тем (шаг 02-05; клик по теме — шаг 04-audit-fixup/04, FR-M-06).
 *
 * <p>Первый узел — «Все темы» (в обработчик уходит {@code null}); далее — активные темы.
 * Выбор сообщается наружу через {@link #setTopicSelectedHandler}, чтобы {@link MainWindow}
 * связал дерево с панелью саммари, не заводя зависимости {@code services → ui}.
 *
 * <p>Чтение тем идёт через {@link TopicUiService} (граница {@code ui ∤ storage}); сам запрос
 * выполняется на {@code chatExecutor}, а перестройка дерева — на FX-потоке через
 * {@link FxTasks} (ENGINEERING §3.5). Синхронное чтение на FX-потоке подвешивало отрисовку
 * при каждом обновлении темы (05-audit-18).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TopicTreeView {

    private final I18n i18n;
    private final TopicUiService topicUiService;
    @Qualifier("chatExecutor")
    private final TaskExecutor executor;

    private BorderPane root;
    private TreeView<TopicNode> treeView;
    private Consumer<String> topicSelectedHandler;
    private boolean built;

    public BorderPane getRoot() {
        ensureBuilt();
        return root;
    }

    /**
     * Обработчик выбора темы: {@code null} — выбрано «Все темы».
     */
    public void setTopicSelectedHandler(Consumer<String> handler) {
        this.topicSelectedHandler = handler;
    }

    public void refresh() {
        ensureBuilt();
        FxTasks.run(
                executor,
                topicUiService::activeTopics,
                this::rebuildTree,
                error -> log.warn("Не удалось обновить дерево тем: {}", error.getMessage()));
    }

    private void rebuildTree(List<TopicSummary> topics) {
        TreeItem<TopicNode> rootItem = new TreeItem<>(null);
        rootItem.setExpanded(true);
        rootItem.getChildren().add(new TreeItem<>(new TopicNode(null, i18n.get("topic.tree.all"))));
        for (TopicSummary topic : topics) {
            rootItem.getChildren().add(
                    new TreeItem<>(new TopicNode(topic.topicId(), topic.displayName())));
        }
        treeView.setRoot(rootItem);
    }

    private void ensureBuilt() {
        if (built) {
            return;
        }
        Label title = new Label(i18n.get("topic.tree.title"));
        title.setStyle("-fx-font-weight: bold;");
        treeView = new TreeView<>();
        treeView.setShowRoot(false);
        treeView.setCellFactory(v -> new TreeCell<>() {
            @Override
            protected void updateItem(TopicNode item, boolean empty) {
                super.updateItem(item, empty);
                setText(empty || item == null ? null : item.label());
            }
        });
        treeView.getSelectionModel().selectedItemProperty()
                .addListener((obs, oldV, newV) -> notifySelection(newV));
        VBox box = new VBox(4, title, treeView);
        box.setStyle("-fx-padding: 8;");
        root = new BorderPane();
        root.setTop(box);
        built = true;
        refresh();
    }

    private void notifySelection(TreeItem<TopicNode> item) {
        if (item == null || item.getValue() == null || topicSelectedHandler == null) {
            return;
        }
        topicSelectedHandler.accept(item.getValue().topicId());
    }

    /**
     * Узел дерева: тема либо псевдо-тема «Все темы» ({@code topicId == null}).
     */
    record TopicNode(String topicId, String label) {
    }
}
