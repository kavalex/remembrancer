package kavalex.remembrancer.storage;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Порт доступа к очереди отложенных операций {@code pending_operations}
 * (шаг 06-03, DATA_MODEL §3.14, D-E8).
 *
 * <p>Отделён от реализации ({@link JdbcPendingOperationRepository}) — потребители
 * зависят от порта, а не от JDBC (ENGINEERING §1, ports & adapters).
 *
 * <p><b>Счётчик попыток живёт в сервисе.</b> Порт не решает, что делать после четвёртой
 * неудачи: {@code attempts} ограничен сверху ограничением {@code CHECK (attempts >= 1 AND
 * attempts <= 4)} (I-4), и решение «пометить failed» принимает
 * {@code PendingOperationsService}, а не SQL.
 */
public interface PendingOperationRepository {

    /**
     * Ставит операцию в очередь.
     */
    void insert(PendingOperationRow row);

    /**
     * Операция по идентификатору.
     */
    Optional<PendingOperationRow> findById(String id);

    /**
     * Все операции (для экрана очереди): сначала активные, затем по времени постановки.
     */
    List<PendingOperationRow> findAll();

    /**
     * Операции, готовые к попытке: {@code status = 'pending'} и {@code next_retry <= now}.
     *
     * <p>{@code status = 'running'} в выборку не входит: такая операция уже выполняется
     * (например, приложение было убито во время попытки) и должна быть возвращена
     * в исходное состояние при старте — этим занимается {@code PendingOperationsService}.
     */
    List<PendingOperationRow> findDue(Instant now);

    /**
     * Помечает операцию как выполняемую ({@code status = 'running'}) и фиксирует
     * момент попытки. Счётчик {@code attempts} не меняется: он увеличивается после
     * неудачи (I-25).
     *
     * @return число обновлённых строк (0 — операции нет)
     */
    int markRunning(String id, Instant now);

    /**
     * Возвращает операцию в очередь после неудачной попытки.
     *
     * @param attempts новое значение счётчика попыток (1..4, I-4)
     * @param error    текст ошибки
     * @param nextRetry момент следующей попытки (I-26)
     */
    int markRetry(String id, int attempts, String error, Instant nextRetry);

    /**
     * Помечает операцию как исчерпавшую попытки ({@code status = 'failed'},
     * {@code next_retry = NULL} — I-26).
     */
    int markFailed(String id, int attempts, String error);

    /**
     * Отменяет операцию по требованию пользователя ({@code status = 'cancelled'}).
     */
    int markCancelled(String id);

    /**
     * Возвращает операцию в очередь по ручной команде {@code /retry}: счётчик попыток
     * сбрасывается к 1 (I-25 — цикл начинается заново), {@code next_retry} — момент
     * запуска.
     */
    int scheduleManualRetry(String id, Instant nextRetry);

    /**
     * Возвращает в очереду операции, застрявшие в статусе {@code running}
     * (приложение было убито во время попытки): {@code status = 'pending'},
     * {@code next_retry = now} — попытка возобновляется сразу.
     *
     * @return число возвращённых операций
     */
    int releaseRunning(Instant now);

    /**
     * Удаляет выполненную операцию: в очереди её больше нет.
     *
     * <p>Отдельного статуса «выполнено» в схеме нет, поэтому успех означает удаление
     * строки, а не изменение {@code status}.
     */
    int delete(String id);

    /**
     * Число активных операций ({@code pending} + {@code running}) — счётчик для
     * статус-бара.
     */
    int countActive();
}
