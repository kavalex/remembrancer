package kavalex.remembrancer.ui;

import javafx.application.Platform;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;
import kavalex.remembrancer.i18n.I18n;
import kavalex.remembrancer.services.LlmAvailabilityChanged;
import kavalex.remembrancer.services.PendingQueueChanged;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Статус-бар главного окна (шаг 01-05, NFR-U-05): состояние LLM и имя активной модели.
 *
 * <p>С шага 06-04/06-05 статус-бар показывает ещё два компонента:
 * <ul>
 *   <li>доступность LLM в реальном времени — по событию {@link LlmAvailabilityChanged}
 *       (фоновый монитор, шаг 06-04); раньше надпись «Ollama: OK» ставилась один раз
 *       после pre-flight и могла остаться зелёной после падения Ollama;</li>
 *   <li>счётчик очереди отложенных операций — по событию {@link PendingQueueChanged}
 *       (шаг 06-05).</li>
 * </ul>
 *
 * <p>JavaFX-контролы создаются лениво (паттерн {@link ChatView}): Spring создаёт бин до
 * инициализации JavaFX toolkit. Публичные методы должны вызываться из JavaFX Application
 * Thread (вызывающий код оборачивает в {@link javafx.application.Platform#runLater(Runnable)}).
 */
@Component
@RequiredArgsConstructor
public class StatusBar {

    private static final String OK_STYLE = "-fx-text-fill: #2e7d32;";
    private static final String ERROR_STYLE = "-fx-text-fill: #b00020;";
    private static final String UNKNOWN_STYLE = "-fx-text-fill: #666666;";

    private final I18n i18n;

    private boolean built;
    private Label llmLabel;
    private Label modelLabel;
    private Label queueLabel;
    private HBox root;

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

    /**
     * Счётчик очереди отложенных операций, напр. «Очередь: 2».
     *
     * <p>При нуле активных операций надпись скрывается: пустой счётчик в статус-баре —
     * шум, а не информация.
     */
    public void setQueueCount(int count) {
        ensureBuilt();
        if (count <= 0) {
            queueLabel.setText("");
            return;
        }
        queueLabel.setText(String.format(i18n.get("status.queue"), count));
    }

    /**
     * Состав очереди изменился — обновляем счётчик.
     *
     * <p>Событие приходит из фонового потока, надпись трогаем только на FX-потоке.
     */
    @EventListener
    public void onQueueChanged(PendingQueueChanged event) {
        onFx(() -> setQueueCount(event.activeCount()));
    }

    /**
     * Доступность LLM изменилась — обновляем индикатор.
     */
    @EventListener
    public void onLlmAvailabilityChanged(LlmAvailabilityChanged event) {
        onFx(() -> {
            if (event.available()) {
                setLlmOk();
            } else {
                setLlmError(i18n.get("status.llm.unreachable"));
            }
        });
    }

    /**
     * {@code Platform.runLater} на неинициализированном тулките бросает
     * {@code IllegalStateException}. В проде тулкит поднят до старта Spring
     * ({@code RemembrancerApplication.init()}), но Spring-тесты без UI получают
     * сервисные события до его создания — такие обновления просто не нужны.
     */
    private void onFx(Runnable action) {
        try {
            Platform.runLater(action);
        } catch (IllegalStateException toolkitNotStarted) {
            // нет окна — нечего обновлять
        }
    }

    private void ensureBuilt() {
        if (built) {
            return;
        }
        llmLabel = new Label(i18n.get("status.llm.unknown"));
        llmLabel.setStyle(UNKNOWN_STYLE);
        modelLabel = new Label();
        queueLabel = new Label();

        root = new HBox(12, llmLabel, modelLabel, queueLabel);
        root.setStyle("-fx-padding: 4 8 4 8;");

        built = true;
    }
}
