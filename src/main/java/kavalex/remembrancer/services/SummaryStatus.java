package kavalex.remembrancer.services;

/**
 * Статус саммари ({@code summaries.status}, DATA_MODEL §3.9; 05-audit-31).
 *
 * <p>Зеркало {@link KnowledgeCategory}: литералы статусов собраны здесь, а не разбросаны
 * по коду. Слой {@code storage} работает со строкой — конверсия на границе сервисов.
 */
public enum SummaryStatus {

    /** Сохранено, ревью пройдено. */
    SAVED("saved"),

    /** Требует уточнения: саммари создано, но ещё не подтверждено. */
    ON_CLARIFICATION("on_clarification");

    private final String dbValue;

    SummaryStatus(String dbValue) {
        this.dbValue = dbValue;
    }

    /** Значение для колонки {@code status}. */
    public String dbValue() {
        return dbValue;
    }

    /**
     * Разбирает значение из БД.
     *
     * @throws IllegalArgumentException если статус неизвестен
     */
    public static SummaryStatus fromDb(String value) {
        for (SummaryStatus status : values()) {
            if (status.dbValue.equals(value)) {
                return status;
            }
        }
        throw new IllegalArgumentException("Неизвестный статус саммари: " + value);
    }
}
