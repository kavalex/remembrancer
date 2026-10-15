package kavalex.remembrancer.ui;

import javafx.scene.Scene;
import javafx.scene.layout.BorderPane;
import javafx.stage.Stage;
import kavalex.remembrancer.i18n.I18n;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Главное окно приложения (шаг 00-06, чат-форма — шаг 00-07, статус-бар — шаг 01-05).
 * Открывается только после успешного pre-flight — по событию {@link MainWindowReadyEvent}.
 */
@Component
public class MainWindow {

    private final I18n i18n;
    private final ChatView chatView;
    private final StatusBar statusBar;
    private final String modelName;

    public MainWindow(
            I18n i18n,
            ChatView chatView,
            StatusBar statusBar,
            @Value("${spring.ai.ollama.chat.options.model:qwen2.5:14b-instruct}") String modelName) {
        this.i18n = i18n;
        this.chatView = chatView;
        this.statusBar = statusBar;
        this.modelName = modelName;
    }

    @EventListener
    public void onMainWindowReady(MainWindowReadyEvent event) {
        Stage stage = event.getStage();
        BorderPane root = new BorderPane();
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
        stage.show();
    }
}
