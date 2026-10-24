package kavalex.remembrancer.ui;

import javafx.application.Platform;
import javafx.scene.control.Label;
import javafx.scene.control.TreeItem;
import javafx.scene.control.TreeView;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.VBox;
import kavalex.remembrancer.i18n.I18n;
import kavalex.remembrancer.services.TopicUiService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.List;

@Slf4j
@Component
public class TopicTreeView {

    private final I18n i18n;
    private final TopicUiService topicUiService;

    private BorderPane root;
    private TreeView<String> treeView;
    private boolean built;

    public TopicTreeView(I18n i18n, TopicUiService topicUiService) {
        this.i18n = i18n;
        this.topicUiService = topicUiService;
    }

    public BorderPane getRoot() {
        ensureBuilt();
        return root;
    }

    public void refresh() {
        ensureBuilt();
        List<kavalex.remembrancer.services.TopicSummary> topics = topicUiService.activeTopics();
        Platform.runLater(() -> {
            TreeItem<String> rootItem = new TreeItem<>(i18n.get("topic.tree.title"));
            rootItem.setExpanded(true);
            for (kavalex.remembrancer.services.TopicSummary topic : topics) {
                rootItem.getChildren().add(new TreeItem<>(topic.displayName()));
            }
            treeView.setRoot(rootItem);
            treeView.setShowRoot(true);
        });
    }

    private void ensureBuilt() {
        if (built) {
            return;
        }
        Label title = new Label(i18n.get("topic.tree.title"));
        title.setStyle("-fx-font-weight: bold;");
        treeView = new TreeView<>();
        treeView.setShowRoot(false);
        VBox box = new VBox(4, title, treeView);
        box.setStyle("-fx-padding: 8;");
        root = new BorderPane();
        root.setTop(box);
        built = true;
        refresh();
    }
}
