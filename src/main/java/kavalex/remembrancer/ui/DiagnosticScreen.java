package kavalex.remembrancer.ui;

import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import kavalex.remembrancer.i18n.I18n;
import kavalex.remembrancer.services.CheckCategory;
import kavalex.remembrancer.services.CheckItem;
import kavalex.remembrancer.services.CheckResult;
import kavalex.remembrancer.services.CheckStatus;
import kavalex.remembrancer.services.StartupChecker;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.task.TaskExecutor;
import org.springframework.stereotype.Component;

/**
 * Экран диагностики при провале pre-flight (шаг 00-06; инструкции — шаг 06-02, ARCHITECTURE §3).
 *
 * <p>Показывает список проверок с индикацией, инструкции по критичным ошибкам и
 * кнопки «Повторить»/«Выход». Успешный повтор открывает {@link MainWindow}.
 */
@Component
@RequiredArgsConstructor
public class DiagnosticScreen {

    private final StartupChecker startupChecker;
    private final I18n i18n;

    @Qualifier("preFlightExecutor")
    private final TaskExecutor executor;

    private Stage stage;

    public void show(CheckResult result, Stage primaryStage, ConfigurableApplicationContext context) {
        // Создание/показ Stage обязан быть на FX-потоке; assert фиксирует контракт (05-audit-35).
        assert Platform.isFxApplicationThread() : "DiagnosticScreen.show() must be called on FX thread";
        if (stage == null) {
            stage = new Stage();
            stage.setTitle(i18n.get("diagnostic.title"));
        }
        render(result, primaryStage, context);
        if (!stage.isShowing()) {
            stage.show();
        }
    }

    private void render(CheckResult result, Stage primaryStage, ConfigurableApplicationContext context) {
        Label title = new Label(i18n.get("diagnostic.title"));
        title.setStyle("-fx-font-size: 16px; -fx-font-weight: bold;");

        VBox list = new VBox(8);
        for (CheckItem item : result.items()) {
            list.getChildren().add(renderItem(item));
        }

        Button retry = new Button(i18n.get("diagnostic.retry"));
        Button exit = new Button(i18n.get("diagnostic.exit"));
        retry.setOnAction(e -> retry(primaryStage, context));
        exit.setOnAction(e -> Platform.exit());

        VBox root = new VBox(16, new Label(i18n.get("diagnostic.message")), list, new HBox(10, retry, exit));
        root.setPadding(new Insets(20));

        if (stage.getScene() == null) {
            stage.setScene(new Scene(root, 620, 420));
        } else {
            stage.getScene().setRoot(root);
        }
    }

    /** Формирует строку проверки; доступен тесту шага 06-02. */
    VBox renderItem(CheckItem item) {
        String icon = switch (item.status()) {
            case OK -> "✓";
            case WARN -> "⚠";
            case FAIL -> "✗";
        };
        Label line = new Label(icon + "  " + i18n.get("diagnostic.check." + item.name()));
        VBox box = new VBox(2, line);

        if (item.status() != CheckStatus.OK) {
            Label detail = new Label("     " + item.message());
            detail.setStyle("-fx-text-fill: #666666;");
            box.getChildren().add(detail);
        }
        if (item.category() == CheckCategory.CRITICAL && item.status() == CheckStatus.FAIL) {
            // Инструкция живёт в CheckItem (шаг 06-01). Бандл error.<name> —
            // запасной вариант для проверок, которые не заполнили поле.
            String instruction = item.instruction() != null
                    ? item.instruction()
                    : i18n.get("error." + item.name());
            if (!instruction.startsWith("!")) {
                Label instr = new Label("     " + instruction);
                instr.setStyle("-fx-text-fill: #b00020;");
                box.getChildren().add(instr);
            }
        }
        return box;
    }

    private void retry(Stage primaryStage, ConfigurableApplicationContext context) {
        executor.execute(() -> {
            CheckResult result = startupChecker.check();
            Platform.runLater(() -> {
                if (result.ok()) {
                    stage.close();
                    context.publishEvent(new MainWindowReadyEvent(primaryStage, context));
                } else {
                    render(result, primaryStage, context);
                    stage.show();
                }
            });
        });
    }
}
