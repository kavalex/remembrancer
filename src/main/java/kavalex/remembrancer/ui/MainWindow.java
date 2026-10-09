package kavalex.remembrancer.ui;

import kavalex.remembrancer.i18n.I18n;
import javafx.scene.Scene;
import javafx.scene.layout.BorderPane;
import javafx.stage.Stage;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Главное окно приложения (шаг 00-06, чат-форма — шаг 00-07). Открывается только
 * после успешного pre-flight — по событию {@link MainWindowReadyEvent}.
 */
@Component
public class MainWindow {

    private final I18n i18n;
    private final ChatView chatView;

    public MainWindow(I18n i18n, ChatView chatView) {
        this.i18n = i18n;
        this.chatView = chatView;
    }

    @EventListener
    public void onMainWindowReady(MainWindowReadyEvent event) {
        Stage stage = event.getStage();
        BorderPane root = new BorderPane();
        root.setCenter(chatView.getRoot());

        stage.setTitle(i18n.get("app.title"));
        stage.setScene(new Scene(root, 1280, 800));
        stage.setMinWidth(800);
        stage.setMinHeight(600);
        stage.setOnCloseRequest(e -> event.getContext().publishEvent(
                new ApplicationShutdownEvent(this)));
        stage.show();
    }
}
