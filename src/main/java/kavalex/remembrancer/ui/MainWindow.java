package kavalex.remembrancer.ui;

import javafx.geometry.Orientation;
import javafx.scene.Scene;
import javafx.scene.control.SplitPane;
import javafx.scene.layout.BorderPane;
import javafx.stage.Stage;
import kavalex.remembrancer.i18n.I18n;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.model.ollama.autoconfigure.OllamaChatProperties;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Главное окно приложения (шаги 00-06, чат-форма — 00-07, статус-бар — 01-05,
 * панель саммари — 02-05). Открывается только после успешного pre-flight —
 * по событию {@link MainWindowReadyEvent}.
 */
@Component
@RequiredArgsConstructor
public class MainWindow {

    private final I18n i18n;
    private final ChatView chatView;
    private final StatusBar statusBar;
    private final SummaryView summaryView;
    private final TopicTreeView topicTreeView;
    private final OllamaChatProperties ollamaChatProperties;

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
        statusBar.setModel(ollamaChatProperties.getModel());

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
