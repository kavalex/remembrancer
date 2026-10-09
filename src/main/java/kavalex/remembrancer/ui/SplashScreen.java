package kavalex.remembrancer.ui;

import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressBar;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import kavalex.remembrancer.i18n.I18n;
import kavalex.remembrancer.services.CheckResult;
import kavalex.remembrancer.services.StartupChecker;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Splash-экран с прогрессом pre-flight (шаг 00-06, ARCHITECTURE §3).
 *
 * <p>Открывается по {@link StageReadyEvent}, асинхронно запускает
 * {@link StartupChecker#check(java.util.function.Consumer)} в фоновом потоке и
 * обновляет UI только через {@link Platform#runLater}. При успехе публикует
 * {@link MainWindowReadyEvent}; при провале открывает {@link DiagnosticScreen}.
 */
@Component
public class SplashScreen {

    private static final Logger log = LoggerFactory.getLogger(SplashScreen.class);

    private static final int TOTAL_CHECKS = 6;

    private final StartupChecker startupChecker;
    private final DiagnosticScreen diagnosticScreen;
    private final I18n i18n;

    private final java.util.concurrent.ExecutorService executor = java.util.concurrent.Executors
            .newSingleThreadExecutor(r -> {
                Thread thread = new Thread(r, "pre-flight");
                thread.setDaemon(true);
                return thread;
            });

    public SplashScreen(StartupChecker startupChecker, DiagnosticScreen diagnosticScreen, I18n i18n) {
        this.startupChecker = startupChecker;
        this.diagnosticScreen = diagnosticScreen;
        this.i18n = i18n;
    }

    @EventListener
    public void onStageReady(StageReadyEvent event) {
        Stage splash = new Stage();
        splash.setTitle(i18n.get("app.title"));

        Label title = new Label(i18n.get("splash.title"));
        title.setStyle("-fx-font-size: 18px; -fx-font-weight: bold;");

        ProgressBar progress = new ProgressBar(0);
        progress.setPrefWidth(360);

        Label step = new Label(i18n.get("splash.check.starting"));

        VBox root = new VBox(14, title, progress, step);
        root.setAlignment(Pos.CENTER);
        root.setPadding(new Insets(24));
        splash.setScene(new Scene(root, 440, 180));
        splash.show();

        int total = 6;
        java.util.concurrent.atomic.AtomicInteger done = new java.util.concurrent.atomic.AtomicInteger();
        executor.submit(() -> {
            CheckResult result = startupChecker.check(item -> Platform.runLater(() -> {
                int current = done.incrementAndGet();
                progress.setProgress(Math.min(1.0, (double) current / total));
                step.setText(i18n.get("splash.check." + item.name()));
            }));
            Platform.runLater(() -> {
                splash.close();
                if (result.ok()) {
                    log.info("Pre-flight пройден");
                    event.getContext().publishEvent(
                            new MainWindowReadyEvent(event.getStage(), event.getContext()));
                } else {
                    log.warn("Pre-flight не пройден: {}", result.failedCritical());
                    diagnosticScreen.show(result, event.getStage(), event.getContext());
                }
            });
        });
    }
}
