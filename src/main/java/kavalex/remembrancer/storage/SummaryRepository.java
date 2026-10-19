package kavalex.remembrancer.storage;

/**
 * Порт записи саммари (шаг 02-02, DATA_MODEL §3.3).
 *
 * <p>Интерфейс отделён от JDBC-реализации ({@link JdbcSummaryRepository}), чтобы
 * сервисы зависели от контракта, а не от драйвера (ENGINEERING §1, ports & adapters).
 */
public interface SummaryRepository {

    /**
     * Вставляет саммари в {@code summaries} (16 колонок).
     *
     * <p>FTS5-синхронизация ({@code summaries_fts}) выполняется триггерами (I-18).
     */
    void insert(SummaryRow summary);
}
