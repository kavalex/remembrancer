package kavalex.remembrancer.services;

import kavalex.remembrancer.properties.RemembrancerProperties;
import kavalex.remembrancer.storage.EntityIds;
import kavalex.remembrancer.storage.PendingOperationRepository;
import kavalex.remembrancer.storage.PendingOperationRow;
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
public class PendingOperationsService {

    /** Ручной повтор разрешён только из этих статусов (не cancelled, не running). */
    private static final List<String> RETRYABLE_STATUSES = List.of(
            PendingOperationStatus.PENDING.dbValue(), PendingOperationStatus.FAILED.dbValue());

    private final PendingOperationRepository repository;
    private final RemembrancerProperties properties;
    private final Map<PendingOperationType, PendingOperationHandler> handlersByType;
    private final ApplicationEventPublisher eventPublisher;
    private final Clock clock;

    public PendingOperationsService(PendingOperationRepository repository,
                                    RemembrancerProperties properties,
                                    List<PendingOperationHandler> handlers,
                                    ApplicationEventPublisher eventPublisher,
                                    Clock clock) {
        this.repository = repository;
        this.properties = properties;
        this.eventPublisher = eventPublisher;
        this.clock = clock;

        Map<PendingOperationType, PendingOperationHandler> byType =
                new EnumMap<>(PendingOperationType.class);
        for (PendingOperationHandler handler : handlers) {
            PendingOperationHandler previous = byType.putIfAbsent(handler.type(), handler);
            if (previous != null) {
                throw new IllegalStateException(
                        "Два обработчика для типа " + handler.type() + ": "
                                + previous.getClass().getSimpleName() + " и "
                                + handler.getClass().getSimpleName());
            }
        }
        // Не каждый тип имеет обработчик (сейчас реализован только summarize):
        // отсутствующий обработчик — не ошибка конфигурации, а ожидаемый сценарий,
        // операция с таким типом честно помечается failed во время выполнения.
        this.handlersByType = Map.copyOf(byType);
    }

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
        eventPublisher.publishEvent(PendingOperationNotice.enqueued(row, now()));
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
        if (operation.isEmpty() || !isManuallyRetryable(operation.get())) {
            return false;
        }
        int updated = repository.scheduleManualRetry(id, now(), RETRYABLE_STATUSES);
        if (updated > 0) {
            log.info("Операция {} повторена по команде пользователя", id);
            publishQueueChanged();
        }
        return updated > 0;
    }

    /**
     * Повторяет все операции в статусах {@code pending}/{@code failed}
     * ({@code /retry all}); отменённые и уже выполняющиеся не трогаются.
     *
     * @return число перезапущенных операций
     */
    public int retryAll() {
        Instant now = now();
        int count = 0;
        for (PendingOperationRow operation : repository.findAll()) {
            if (!isManuallyRetryable(operation)) {
                continue;
            }
            if (repository.scheduleManualRetry(operation.id(), now, RETRYABLE_STATUSES) > 0) {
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
        String running = PendingOperationStatus.RUNNING.dbValue();
        PendingOperationHandler handler = handlerFor(operation.type());
        if (handler == null) {
            int updated = repository.markFailed(operation.id(), operation.attempts(),
                    "Обработчик для типа «" + operation.type() + "» не реализован", running);
            if (updated > 0) {
                log.error("Операция {}: нет обработчика для типа {}", operation.id(), operation.type());
                eventPublisher.publishEvent(PendingOperationNotice.failed(operation, now()));
            } else {
                log.warn("Операция {} изменила статус, пока искался обработчик — провал не публикуем",
                        operation.id());
            }
            return;
        }
        try {
            handler.handle(operation);
            // Пока шел HTTP-вызов к модели, операцию могли отменить (или забрать другой
            // поток). Повторно читаем статус, чтобы не рапортовать об успехе отменённой.
            Optional<PendingOperationRow> current = repository.findById(operation.id());
            if (current.isEmpty() || !running.equals(current.get().status())) {
                log.warn("Операция {} больше не в статусе running — результат не публикуем",
                        operation.id());
                return;
            }
            int deleted = repository.delete(operation.id(), running);
            if (deleted == 0) {
                log.warn("Операция {} не удалена CAS-переходом — результат не публикуем",
                        operation.id());
                return;
            }
            log.info("Отложенная операция {} выполнена (тип={})", operation.id(), operation.type());
            eventPublisher.publishEvent(PendingOperationNotice.completed(operation, now()));
        } catch (PermanentOperationException e) {
            int updated = repository.markFailed(operation.id(), operation.attempts(),
                    e.getMessage(), running);
            if (updated > 0) {
                log.error("Отложенная операция {} не может быть выполнена: {}",
                        operation.id(), e.getMessage());
                eventPublisher.publishEvent(PendingOperationNotice.failed(operation, now()));
            }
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
        String running = PendingOperationStatus.RUNNING.dbValue();
        int maxAttempts = properties.pending().maxAttempts();
        int nextAttempt = operation.attempts() + 1;
        String message = error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage();
        if (nextAttempt > maxAttempts) {
            int updated = repository.markFailed(operation.id(), operation.attempts(), message, running);
            if (updated > 0) {
                log.error("Отложенная операция {} исчерпала {} попыток: {}",
                        operation.id(), maxAttempts, message, error);
                eventPublisher.publishEvent(PendingOperationNotice.failed(operation, now()));
            }
            return;
        }
        Instant nextRetry = now().plusSeconds(minutesToSeconds(backoffMinutes(nextAttempt - 1)));
        int updated = repository.markRetry(operation.id(), nextAttempt, message, nextRetry, running);
        if (updated > 0) {
            log.warn("Отложенная операция {} не удалась (попытка {}/{}), следующая попытка в {}: {}",
                    operation.id(), nextAttempt, maxAttempts, nextRetry, message);
        }
    }

    private PendingOperationHandler handlerFor(String dbType) {
        PendingOperationType type;
        try {
            type = PendingOperationType.fromDb(dbType);
        } catch (IllegalArgumentException e) {
            return null;
        }
        return handlersByType.get(type);
    }

    private boolean isManuallyRetryable(PendingOperationRow operation) {
        return RETRYABLE_STATUSES.contains(operation.status());
    }

    /**
     * Пауза backoff по индексу (0-based). Конфигурация проверена при старте: список
     * покрывает все попытки, поэтому кламп здесь больше не нужен — некорректная
     * конфигурация обязана падать на старте, а не молча менять расписание (FR-Q-08).
     */
    private int backoffMinutes(int index) {
        return properties.pending().backoffMinutes().get(index);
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
