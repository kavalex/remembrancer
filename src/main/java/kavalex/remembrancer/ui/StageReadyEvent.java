package kavalex.remembrancer.ui;

import javafx.stage.Stage;
import org.springframework.context.ApplicationEvent;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * Событие, публикуемое когда JavaFX Stage готов к отображению.
 * Слушатель ({@link MainWindow}) создаёт и показывает окно.
 */
public class StageReadyEvent extends ApplicationEvent {

    private final Stage stage;
    private final ConfigurableApplicationContext context;

    public StageReadyEvent(Stage stage, ConfigurableApplicationContext context) {
        super(stage);
        this.stage = stage;
        this.context = context;
    }

    public Stage getStage() {
        return stage;
    }

    public ConfigurableApplicationContext getContext() {
        return context;
    }
}
