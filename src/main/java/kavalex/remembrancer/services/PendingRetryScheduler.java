package kavalex.remembrancer.services;

import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;

/**
 * Auto-retry очереди отложенных операций (шаг 06-04, ROADMAP §9).
 *
 * <p>Два пути повтора:
 * <ul>
 *   <li><b>плановый</b> — каждые 30 секунд выбираются операции, у которых подошла
 *       пауза backoff (I-26), и выполняются;</li>
 *   <li><b>по событию</b> — как только LLM снова доступна
 *       ({@link LlmAvailabilityChanged}), очередь обрабатывается немедленно, не дожидаясь
 *       планового тика: ждать до 30 секунд пользователю незачем.</li>
 * </ul>
 *
 * <p><b>Пока LLM недоступна, очередь не трогается.</b> Иначе каждая неудачная попытка
 * сжигала бы счётчик попыток (I-25) впустую: операция стала бы {@code failed} после
 * четырёх проверок, не получив ни одной реальной попытки.
 *
 * <p><b>Первая задача — с задержкой</b> (05-audit-58): бины создаются до применения
 * миграций Flyway, и ранний тик обращался бы к ещё не созданной таблице.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PendingRetryScheduler {

    /** Период плановой обработки очереди. */
    private static final Duration RETRY_PERIOD = Duration.ofSeconds(30);

    private final PendingOperationsService pendingOperationsService;
    private final ResourceMonitor resourceMonitor;

    @Qualifier("pendingScheduler")
    private final TaskScheduler scheduler;

    /**
     * Запускает плановый повтор очереди.
     */
    @PostConstruct
    void start() {
        scheduler.scheduleWithFixedDelay(
                this::processDue,
                Instant.now().plus(RETRY_PERIOD),
                RETRY_PERIOD);
    }

    /**
     * Retry по событию: LLM вернулась — повторяем отложенные операции сразу.
     *
     * <p>Задача ставится в отдельный планировщик {@code pendingScheduler}: обработка
     * очереди занимает время (суммаризация — HTTP-вызов к модели), и выполнять её в
     * потоке монитора нельзя, иначе монитор перестал бы проверять доступность.
     */
    @EventListener
    void onLlmAvailabilityChanged(LlmAvailabilityChanged event) {
        if (!event.available()) {
            return;
        }
        log.info("LLM снова доступна — повтор отложенных операций");
        scheduler.schedule(this::processDue, Instant.now());
    }

    /**
     * Обрабатывает операции, для которых подошла пауза backoff.
     */
    void processDue() {
        if (!resourceMonitor.isLlmAvailable()) {
            log.debug("LLM недоступна — очередь отложенных операций не обрабатывается");
            return;
        }
        try {
            int processed = pendingOperationsService.processDue();
            if (processed > 0) {
                log.info("Выполнено {} отложенных операций", processed);
            }
        } catch (RuntimeException e) {
            log.error("Ошибка обработки очереди отложенных операций: {}", e.getMessage(), e);
        }
    }
}
