package kavalex.remembrancer;

import javafx.application.Application;
import javafx.application.Platform;
import javafx.stage.Stage;
import kavalex.remembrancer.ui.StageReadyEvent;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.event.EventListener;

/**
 * Точка входа JavaFX-приложения.
 * Spring-контекст поднимается в init(), публикуется StageReadyEvent,
 * окно создаётся Spring-бином MainWindow.
 *
 * <p>Запуск из командной строки — через {@link Launcher} (обход перехвата
 * JVM-лаунчером, см. ralph/DECISIONS.md 00/03). В jpackage-сборке (Phase 13)
 * точка входа — нативный launcher с Info.plist.
 */
public class RemembrancerApplication extends Application {

    private ConfigurableApplicationContext context;

    @Override
    public void init() {
        context = new SpringApplicationBuilder(RemembrancerConfig.class)
                .run(getParameters().getRaw().toArray(new String[0]));
    }

    @Override
    public void start(Stage primaryStage) {
        context.publishEvent(new StageReadyEvent(primaryStage, context));
    }

    @Override
    public void stop() {
        if (context != null) {
            context.close();
        }
    }

    @EventListener(ApplicationReadyEvent.class)
    void registerShutdownHook() {
        Platform.exit();
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            if (context != null) {
                context.close();
            }
        }));
    }

    public static void main(String[] args) {
        launch(args);
    }
}
