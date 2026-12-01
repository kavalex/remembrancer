package kavalex.remembrancer.services;

import kavalex.remembrancer.properties.RemembrancerProperties;
import kavalex.remembrancer.storage.EntityIds;
import kavalex.remembrancer.storage.PendingOperationRepository;
import kavalex.remembrancer.storage.PendingOperationRow;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Очередь отложенных операций (шаг 06-03, FR-S-08, D-E8, I-4, I-25, I-26).
 *
 * <p><b>Что делает.</b> Операцию, которая не удалась из-за временно недоступного ресурса
 * (типично — недоступная LLM), можно завершить позже. Такие операции попадают в
 * {@code pending_operations} и повторяются с растущей паузой.
 *
 * <p><b>Счётчик попыток.</b> Операция рождается с {@code attempts = 1} (I-25): первая
 * попытка уже запланирована. После неудачи счётчик увеличивается на 1; после четвёртой
 * неудачи операция помечается {@code failed}, счётчик остаётся в пределах
 * {@code CHECK (attempts BETWEEN 1 AND 4)} (I-4).
 *
 * <p><b>Пауза backoff.</b> Пауза перед попыткой №N равна {@code backoff-minutes[N-1]},
 * то есть первая попытка ждёт 1 минуту, вторая — 5, третья — 15, четвёртая — 60.
 * Отсчёт идёт от момента последней попытки: {@code next_retry = last_attempt + пауза}
 * (I-26). После четвёртой неудачи {@code next_retry = NULL}, а статус — {@code failed}.
 *
 * <p><b>Диалог в очередь не попадает</b> (I-22, D-DIALOG-NO-QUEUE): реплика пользователя
 * и так остаётся в {@code messages}, а ответ не откладывается.
 *
 * <p><b>Что делает сервис при ошибке обработчика.</b> Обычная ошибка (например, LLM
 * недоступна) — операция возвращается в очередь с паузой backoff. Неустранимая ошибка
 * ({@link PermanentOperationException}) — операция сразу помечается {@code failed}, без
 * расходования остальных попыток.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PendingOperationsService {

    private final PendingOperationRepository repository;
    private final RemembrancerProperties properties;
    private final List<PendingOperationHandler> handlers;
    private final ApplicationEventPublisher eventPublisher;
    private final Clock clock;

    /**
     * Возвращает в очередку операции, застрявшие в статусе {@code running}
     * (приложение было убито во время попытки).
     *
     * <p>Без этого операция осталась бы в {@code running} навсегда: её никто не
     * выберет (выборка идёт по {@code status = 'pending'}), и повторить её вручную
     * можно было бы только сбросом всего счётчика.
     */
    public void recoverInterruptedOperations() {
        int released = repository.releaseRunning(now());
        if (released > 0) {
            log.warn("Возвращено в очередь {} операций, прерванных при прошлом запуске", released);
        }
        // Счётчик в статус-баре и уведомление в чате (WF-11 §13.6): вызывается из
        // StartupInitializer, то есть после миграций Flyway, а не в @PostConstruct.
        publishQueueChanged();
    }

    /**
     * Ставит операцию в очередь.
     *
     * @param type      тип операции
     * @param sessionId сессия-владелец (может быть {@code null})
     * @param payload   полезная нагрузка (обычно JSON-строка)
     * @return идентификатор созданной операции
     */
    public String enqueue(PendingOperationType type, String sessionId, String payload) {
        Instant now = now();
        PendingOperationRow row = new PendingOperationRow(
                EntityIds.pendingOperation(),
                type.dbValue(),
                sessionId,
                payload,
                now,
                1,
                now,
                null,
                now.plusSeconds(minutesToSeconds(backoffMinutes(0))),
                PendingOperationStatus.PENDING.dbValue());
        repository.insert(row);
        log.info("Операция {} поставлена в очередь (тип={}, сессия={})", row.id(), type.dbValue(), sessionId);
        publishQueueChanged();
        eventPublisher.publishEvent(PendingOperationNotice.enqueued(row));
        return row.id();
    }

    /**
     * Выполняет все операции, для которых подошла пауза backoff.
     *
     * <p>Вызывается планировщиком auto-retry (шаг 06-04) и после события
     * восстановления ресурса.
     *
     * @return число выполненных попыток
     */
    public int processDue() {
        Instant now = now();
        List<PendingOperationRow> due = repository.findDue(now);
        int processed = 0;
        for (PendingOperationRow operation : due) {
            // markRunning возвращает 0, если операцию уже забрал другой поток:
            // переход pending → running защищает от двойной обработки.
            if (repository.markRunning(operation.id(), now) == 0) {
                continue;
            }
            processed++;
            execute(operation);
        }
        if (processed > 0) {
            publishQueueChanged();
        }
        return processed;
    }

    /**
     * Повторяет операцию по ручной команде {@code /retry <id>}: цикл попыток начинается
     * заново ({@code attempts = 1}, I-25), запуск — немедленно.
     *
     * @return {@code true}, если операция найдена и повтор запланирован
     */
    public boolean retry(String id) {
        Optional<PendingOperationRow> operation = repository.findById(id);
        if (operation.isEmpty()) {
            return false;
        }
        if (PendingOperationStatus.CANCELLED.dbValue().equals(operation.get().status())) {
            return false;
        }
        int updated = repository.scheduleManualRetry(id, now());
        if (updated > 0) {
            log.info("Операция {} повторена по команде пользователя", id);
            publishQueueChanged();
        }
        return updated > 0;
    }

    /**
     * Повторяет все неотменённые операции ({@code /retry all}).
     *
     * @return число перезапущенных операций
     */
    public int retryAll() {
        Instant now = now();
        int count = 0;
        for (PendingOperationRow operation : repository.findAll()) {
            if (PendingOperationStatus.CANCELLED.dbValue().equals(operation.status())) {
                continue;
            }
            if (repository.scheduleManualRetry(operation.id(), now) > 0) {
                count++;
            }
        }
        if (count > 0) {
            log.info("Повторено {} операций по команде пользователя", count);
            publishQueueChanged();
        }
        return count;
    }

    /**
     * Отменяет операцию ({@code /cancel <id>}). Отменённая операция не повторяется
     * автоматически.
     *
     * @return {@code true}, если операция найдена и отменена
     */
    public boolean cancel(String id) {
        int updated = repository.markCancelled(id);
        if (updated > 0) {
            log.info("Операция {} отменена", id);
            publishQueueChanged();
        }
        return updated > 0;
    }

    /**
     * Все операции очереди (для экрана и команд).
     */
    public List<PendingOperationRow> list() {
        return repository.findAll();
    }

    /**
     * Операция по идентификатору.
     */
    public Optional<PendingOperationRow> find(String id) {
        return repository.findById(id);
    }

    /**
     * Число активных операций ({@code pending} + {@code running}) — счётчик для
     * статус-бара.
     */
    public int activeCount() {
        return repository.countActive();
    }

    private void execute(PendingOperationRow operation) {
        PendingOperationHandler handler = handlerFor(operation.type());
        if (handler == null) {
            repository.markFailed(operation.id(), operation.attempts(),
                    "Обработчик для типа «" + operation.type() + "» не реализован");
            log.error("Операция {}: нет обработчика для типа {}", operation.id(), operation.type());
            eventPublisher.publishEvent(PendingOperationNotice.failed(operation));
            return;
        }
        try {
            handler.handle(operation);
            repository.delete(operation.id());
            log.info("Отложенная операция {} выполнена (тип={})", operation.id(), operation.type());
            eventPublisher.publishEvent(PendingOperationNotice.completed(operation));
        } catch (PermanentOperationException e) {
            repository.markFailed(operation.id(), operation.attempts(), e.getMessage());
            log.error("Отложенная операция {} не может быть выполнена: {}", operation.id(), e.getMessage());
            eventPublisher.publishEvent(PendingOperationNotice.failed(operation));
        } catch (RuntimeException e) {
            recordFailure(operation, e);
        }
    }

    /**
     * Неудачная попытка: увеличить счётчик и назначить следующую попытку (I-25, I-26).
     *
     * <p>Пауза перед следующей попыткой №N — {@code backoff-minutes[N-1]}: после первой
     * неудачи ждём 5 минут, после второй — 15, после третьей — 60. После четвёртой
     * неудачи попыток не осталось: {@code failed}, {@code next_retry = NULL}.
     */
    private void recordFailure(PendingOperationRow operation, RuntimeException error) {
        int maxAttempts = properties.pending().maxAttempts();
        int nextAttempt = operation.attempts() + 1;
        String message = error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage();
        if (nextAttempt > maxAttempts) {
            repository.markFailed(operation.id(), operation.attempts(), message);
            log.error("Отложенная операция {} исчерпала {} попыток: {}",
                    operation.id(), maxAttempts, message, error);
            eventPublisher.publishEvent(PendingOperationNotice.failed(operation));
            return;
        }
        Instant nextRetry = now().plusSeconds(minutesToSeconds(backoffMinutes(nextAttempt - 1)));
        repository.markRetry(operation.id(), nextAttempt, message, nextRetry);
        log.warn("Отложенная операция {} не удалась (попытка {}/{}), следующая попытка в {}: {}",
                operation.id(), nextAttempt, maxAttempts, nextRetry, message);
    }

    private Map<PendingOperationType, PendingOperationHandler> handlersByType() {
        Map<PendingOperationType, PendingOperationHandler> byType =
                new EnumMap<>(PendingOperationType.class);
        for (PendingOperationHandler handler : handlers) {
            byType.put(handler.type(), handler);
        }
        return byType;
    }

    private PendingOperationHandler handlerFor(String dbType) {
        PendingOperationType type;
        try {
            type = PendingOperationType.fromDb(dbType);
        } catch (IllegalArgumentException e) {
            return null;
        }
        return handlersByType().get(type);
    }

    /**
     * Пауза backoff по индексу (0-based) с клампом в границы списка.
     */
    private int backoffMinutes(int index) {
        List<Integer> backoff = properties.pending().backoffMinutes();
        if (backoff.isEmpty()) {
            return 0;
        }
        int clamped = Math.max(0, Math.min(index, backoff.size() - 1));
        return backoff.get(clamped);
    }

    private static long minutesToSeconds(int minutes) {
        return minutes * 60L;
    }

    private Instant now() {
        return Instant.now(clock);
    }

    private void publishQueueChanged() {
        eventPublisher.publishEvent(new PendingQueueChanged(activeCount()));
    }
}
