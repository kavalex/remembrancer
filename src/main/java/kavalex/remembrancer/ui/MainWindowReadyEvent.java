package kavalex.remembrancer.ui;

import javafx.stage.Stage;
import org.springframework.context.ApplicationEvent;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * Публикуется splash/diagnostic-экраном после успешного pre-flight, чтобы
 * {@code MainWindow} открылось (шаг 00-06).
 */
public class MainWindowReadyEvent extends ApplicationEvent {

    private final Stage stage;
    private final ConfigurableApplicationContext context;

    public MainWindowReadyEvent(Stage stage, ConfigurableApplicationContext context) {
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
