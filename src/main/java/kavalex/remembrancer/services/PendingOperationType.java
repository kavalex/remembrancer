package kavalex.remembrancer.services;

/**
 * Тип отложенной операции в очереди {@code pending_operations} (шаг 06-03, DATA_MODEL §3.14).
 *
 * <p>Значения совпадают с ограничением {@code CHECK (type IN (...))} в схеме таблицы.
 *
 * <p><b>Типа {@code dialog} здесь нет и не будет</b> (I-22, D-DIALOG-NO-QUEUE): при сбое
 * LLM посреди диалога ответ не откладывается — реплика пользователя остаётся в
 * {@code messages}, а ошибка показывается в чате. В очередь попадают только операции,
 * которые можно завершить позже без участия пользователя.
 */
public enum PendingOperationType {

    /** Дозапуск суммаризации сессии, завершившейся сбоем LLM. */
    SUMMARIZE("summarize"),

    /** Рефлексия (фаза 7). */
    REFLECT("reflect"),

    /** L3-обзор темы (фаза 8). */
    L3("l3"),

    /** Восстановление данных (например, повторная индексация). */
    RESTORE("restore"),

    /** Напоминание (календарь — вне фазы 6). */
    REMINDER("reminder"),

    /** Перегенерация саммари. */
    REGENERATE("regenerate");

    private final String dbValue;

    PendingOperationType(String dbValue) {
        this.dbValue = dbValue;
    }

    /** Значение, которое хранится в колонке {@code type}. */
    public String dbValue() {
        return dbValue;
    }

    /**
     * Тип по значению из базы.
     *
     * @throws IllegalArgumentException если значение неизвестно — повреждённая строка
     *         очереди не должна молча превращаться в другую операцию
     */
    public static PendingOperationType fromDb(String value) {
        for (PendingOperationType type : values()) {
            if (type.dbValue.equals(value)) {
                return type;
            }
        }
        throw new IllegalArgumentException("Неизвестный тип операции: " + value);
    }
}
