package kavalex.remembrancer.ui;

import javafx.scene.Scene;
import javafx.scene.control.Label;
import javafx.scene.layout.BorderPane;
import javafx.stage.Stage;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Корневое окно приложения.
 * Создаётся Spring-бином, реагирует на {@link StageReadyEvent}.
 */
@Component
public class MainWindow {

    @EventListener
    public void onStageReady(StageReadyEvent event) {
        Stage stage = event.getStage();
        var context = event.getContext();

        BorderPane root = new BorderPane();
        root.setCenter(new Label("Remembrancer"));

        Scene scene = new Scene(root, 1280, 800);

        stage.setScene(scene);
        stage.setTitle("Remembrancer");
        stage.setMinWidth(800);
        stage.setMinHeight(600);
        stage.setOnCloseRequest(e -> context.publishEvent(new ApplicationShutdownEvent(this)));
        stage.show();
    }
}
