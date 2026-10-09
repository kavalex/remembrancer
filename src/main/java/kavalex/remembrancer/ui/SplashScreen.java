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
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.event.EventListener;
import org.springframework.core.task.TaskExecutor;
import org.springframework.stereotype.Component;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * Splash-экран с прогрессом pre-flight (шаг 00-06, ARCHITECTURE §3).
 *
 * <p>Открывается по {@link StageReadyEvent}, асинхронно запускает
 * {@link StartupChecker#check(java.util.function.Consumer)} в фоновом потоке и
 * обновляет UI только через {@link Platform#runLater}. При успехе публикует
 * {@link MainWindowReadyEvent}; при провале открывает {@link DiagnosticScreen}.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SplashScreen {

    private static final int TOTAL_CHECKS = 6;

    private final StartupChecker startupChecker;
    private final DiagnosticScreen diagnosticScreen;
    private final I18n i18n;

    @Qualifier("preFlightExecutor")
    private final TaskExecutor executor;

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

        AtomicInteger done = new AtomicInteger();
        executor.execute(() -> {
            CheckResult result = startupChecker.check(item -> Platform.runLater(() -> {
                int current = done.incrementAndGet();
                progress.setProgress(Math.min(1.0, (double) current / TOTAL_CHECKS));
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
