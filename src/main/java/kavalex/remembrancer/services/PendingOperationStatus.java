package kavalex.remembrancer.services;

/**
 * Статус операции в очереди {@code pending_operations} (шаг 06-03).
 *
 * <p>Значения совпадают с ограничением {@code CHECK (status IN (...))} в схеме таблицы.
 *
 * <p>Отдельного статуса «выполнено» нет: успешно выполненная операция удаляется из
 * очереди.
 */
public enum PendingOperationStatus {

    /** Ждёт своей попытки (или ждёт паузу backoff). */
    PENDING("pending"),

    /** Выполняется прямо сейчас. */
    RUNNING("running"),

    /** Исчерпала попытки (после четвёртой неудачи — I-4, I-26). */
    FAILED("failed"),

    /** Отменена пользователем ({@code /cancel}). */
    CANCELLED("cancelled");

    private final String dbValue;

    PendingOperationStatus(String dbValue) {
        this.dbValue = dbValue;
    }

    /** Значение, которое хранится в колонке {@code status}. */
    public String dbValue() {
        return dbValue;
    }

    /**
     * Статус по значению из базы.
     *
     * @throws IllegalArgumentException если значение неизвестно
     */
    public static PendingOperationStatus fromDb(String value) {
        for (PendingOperationStatus status : values()) {
            if (status.dbValue.equals(value)) {
                return status;
            }
        }
        throw new IllegalArgumentException("Неизвестный статус операции: " + value);
    }
}
