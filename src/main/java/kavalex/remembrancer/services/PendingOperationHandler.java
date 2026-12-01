package kavalex.remembrancer.services;

import kavalex.remembrancer.storage.PendingOperationRow;

/**
 * Обработчик одного типа отложенной операции (шаг 06-03, порт в {@code services}).
 *
 * <p>Контракт: обработчик либо выполняет операцию (тогда {@link PendingOperationsService}
 * удаляет её из очереди), либо бросает исключение — тогда операция возвращается в очередь
 * с паузой backoff, а после четвёртой неудачи помечается {@code failed}.
 *
 * <p>Неустранимая ошибка (например, у сессии нет реплик, из-за которых строится саммари)
 * обозначается {@link PermanentOperationException}: такая операция не будет повторяться.
 */
public interface PendingOperationHandler {

    /** Тип операций, которые обрабатывает этот обработчик. */
    PendingOperationType type();

    /**
     * Выполняет операцию.
     *
     * @param operation строка очереди (payload — входные данные операции)
     * @throws PermanentOperationException если повтор не имеет смысла
     * @throws RuntimeException если операцию нужно повторить позже
     */
    void handle(PendingOperationRow operation);
}
