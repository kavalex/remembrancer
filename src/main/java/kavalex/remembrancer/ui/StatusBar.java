package kavalex.remembrancer.ui;

import javafx.scene.control.Label;
import javafx.scene.layout.HBox;
import kavalex.remembrancer.i18n.I18n;
import org.springframework.stereotype.Component;

/**
 * Статус-бар главного окна (шаг 01-05, NFR-U-05): состояние LLM и имя активной модели.
 *
 * <p>На этом шаге показываются только первые два компонента NFR-U-05 (состояние LLM и
 * модель); счётчик очереди и шаг текущей операции — Phase 6 (`06-04`…`06-06`).
 *
 * <p>JavaFX-контролы создаются лениво (паттерн {@link ChatView}): Spring создаёт бин до
 * инициализации JavaFX toolkit. Публичные методы должны вызываться из JavaFX Application
 * Thread (вызывающий код оборачивает в {@link javafx.application.Platform#runLater(Runnable)}).
 */
@Component
public class StatusBar {

    private static final String OK_STYLE = "-fx-text-fill: #2e7d32;";
    private static final String ERROR_STYLE = "-fx-text-fill: #b00020;";
    private static final String UNKNOWN_STYLE = "-fx-text-fill: #666666;";

    private final I18n i18n;

    private boolean built;
    private Label llmLabel;
    private Label modelLabel;
    private HBox root;

    public StatusBar(I18n i18n) {
        this.i18n = i18n;
    }

    /**
     * Панель для {@code root.setBottom(...)}.
     */
    public HBox getRoot() {
        ensureBuilt();
        return root;
    }

    /**
     * «Ollama: OK» — LLM доступна (успешный ответ либо пройденный pre-flight).
     */
    public void setLlmOk() {
        ensureBuilt();
        llmLabel.setStyle(OK_STYLE);
        llmLabel.setText(i18n.get("status.llm.ok"));
    }

    /**
     * «Ollama: ERROR: <detail>» — сбой вызова LLM (D-FAIL-FAST, WF-1 §3.3).
     */
    public void setLlmError(String detail) {
        ensureBuilt();
        llmLabel.setStyle(ERROR_STYLE);
        String text = i18n.get("status.llm.error");
        llmLabel.setText(detail == null || detail.isBlank() ? text : text + ": " + detail);
    }

    /**
     * Имя активной модели, напр. «Модель: qwen2.5:14b».
     */
    public void setModel(String model) {
        ensureBuilt();
        modelLabel.setText(String.format(i18n.get("status.model"), model));
    }

    private void ensureBuilt() {
        if (built) {
            return;
        }
        llmLabel = new Label(i18n.get("status.llm.unknown"));
        llmLabel.setStyle(UNKNOWN_STYLE);
        modelLabel = new Label();

        root = new HBox(12, llmLabel, modelLabel);
        root.setStyle("-fx-padding: 4 8 4 8;");

        built = true;
    }
}
