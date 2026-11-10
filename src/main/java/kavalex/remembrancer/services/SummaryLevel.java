package kavalex.remembrancer.services;

/**
 * Уровень саммари ({@code summaries.level}, DATA_MODEL §3.9; 05-audit-31).
 *
 * <p>Зеркало {@link KnowledgeCategory}: строковое значение для БД живёт в одном месте,
 * а не в литералах по коду. Слой {@code storage} продолжает работать со строкой
 * ({@code SummaryRow.level()}) — конверсия на границе сервисов.
 */
public enum SummaryLevel {

    /** Саммари одной сессии. */
    L1("L1"),

    /** Сводка по теме. */
    L2("L2"),

    /** Сводка по темам — единственный уровень, у которого правка повышает ревизию. */
    L3("L3");

    private final String dbValue;

    SummaryLevel(String dbValue) {
        this.dbValue = dbValue;
    }

    /** Значение для колонки {@code level}. */
    public String dbValue() {
        return dbValue;
    }

    /**
     * Разбирает значение из БД.
     *
     * @throws IllegalArgumentException если уровень неизвестен
     */
    public static SummaryLevel fromDb(String value) {
        for (SummaryLevel level : values()) {
            if (level.dbValue.equals(value)) {
                return level;
            }
        }
        throw new IllegalArgumentException("Неизвестный уровень саммари: " + value);
    }
}
