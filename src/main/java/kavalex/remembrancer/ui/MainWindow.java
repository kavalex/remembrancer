package kavalex.remembrancer.ui;

import javafx.geometry.Orientation;
import javafx.scene.Scene;
import javafx.scene.control.SplitPane;
import javafx.scene.layout.BorderPane;
import javafx.stage.Stage;
import kavalex.remembrancer.i18n.I18n;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Главное окно приложения (шаги 00-06, чат-форма — 00-07, статус-бар — 01-05,
 * панель саммари — 02-05). Открывается только после успешного pre-flight —
 * по событию {@link MainWindowReadyEvent}.
 */
@Component
public class MainWindow {

    private final I18n i18n;
    private final ChatView chatView;
    private final StatusBar statusBar;
    private final SummaryView summaryView;
    private final TopicTreeView topicTreeView;
    private final String modelName;

    public MainWindow(
            I18n i18n,
            ChatView chatView,
            StatusBar statusBar,
            SummaryView summaryView,
            TopicTreeView topicTreeView,
            @Value("${spring.ai.ollama.chat.options.model:qwen2.5:14b-instruct}") String modelName) {
        this.i18n = i18n;
        this.chatView = chatView;
        this.statusBar = statusBar;
        this.summaryView = summaryView;
        this.topicTreeView = topicTreeView;
        this.modelName = modelName;
    }

    @EventListener
    public void onMainWindowReady(MainWindowReadyEvent event) {
        Stage stage = event.getStage();
        BorderPane root = new BorderPane();
        SplitPane leftColumn = new SplitPane(topicTreeView.getRoot(), summaryView.getRoot());
        leftColumn.setOrientation(Orientation.VERTICAL);
        leftColumn.setDividerPositions(0.4);
        root.setLeft(leftColumn);
        root.setCenter(chatView.getRoot());
        root.setBottom(statusBar.getRoot());

        // Окно открывается только после успешного pre-flight — LLM уже доступна (шаг 01-05).
        statusBar.setLlmOk();
        statusBar.setModel(modelName);

        stage.setTitle(i18n.get("app.title"));
        stage.setScene(new Scene(root, 1280, 800));
        stage.setMinWidth(800);
        stage.setMinHeight(600);
        stage.setOnCloseRequest(e -> event.getContext().publishEvent(
                new ApplicationShutdownEvent(this)));

        // Шаг 02-05: первичная загрузка саммари после показа окна.
        summaryView.refresh();
        topicTreeView.refresh();
        stage.show();
    }
}
