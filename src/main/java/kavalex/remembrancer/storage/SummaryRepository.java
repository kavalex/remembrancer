package kavalex.remembrancer.storage;

import java.util.List;
import java.util.Optional;

/**
 * Порт записи/чтения саммари (шаги 02-02 insert, 02-05 read).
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

    /**
     * Возвращает саммари по идентификатору (шаг 02-05, FR-M-03).
     *
     * @param summaryId 8 hex
     * @return {@code Optional.empty()}, если запись отсутствует
     */
    Optional<SummaryRow> findById(String summaryId);

    /**
     * Возвращает все саммари, привязанные к сессии (любой {@code level}).
     *
     * @param sessionId идентификатор сессии
     */
    List<SummaryRow> findBySessionId(String sessionId);

    /**
     * Возвращает последние {@code limit} L1-саммари, упорядоченные по {@code created DESC}.
     *
     * <p>L2/L3 исключаются фильтром {@code WHERE level='L1'} (шаг 02-05).
     *
     * @param limit максимальное число записей (должно быть > 0)
     */
    List<SummaryRow> findRecent(int limit);
}
