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
     * @param summaryId 16 hex
     * @return {@code Optional.empty()}, если запись отсутствует
     */
    Optional<SummaryRow> findById(String summaryId);

    /**
     * Возвращает саммари по списку идентификаторов одним запросом (05-audit-fixup/06).
     *
     * <p>Нужен каналу саммари в {@code SearchService}: вместо N+1 вызовов
     * {@link #findById(String)} результаты загружаются пакетно.
     *
     * @param summaryIds идентификаторы; пустой или {@code null} список → пустой результат
     * @return найденные строки в произвольном порядке; отсутствующие идентификаторы пропускаются
     */
    List<SummaryRow> findByIds(List<String> summaryIds);

    /**
     * Возвращает последние {@code limit} L1-саммари, упорядоченные по {@code created DESC}.
     *
     * <p>L2/L3 исключаются фильтром {@code WHERE level='L1'} (шаг 02-05).
     *
     * @param limit максимальное число записей (должно быть > 0)
     */
    List<SummaryRow> findRecent(int limit);

    /**
     * Обновляет содержимое, ревизию и хеш содержимого саммари (шаг 05-09, FR-EDIT-05;
     * слияние с {@code updateContent} — итерация 05-audit-fixup, шаг 02).
     *
     * <p>{@code content_hash} обязателен для всех уровней: {@code ArchiveProcessingService}
     * использует {@code findBySessionAndHash} для идемпотентности повторной обработки
     * сессии, и хеш, не совпадающий с текстом, приводит к дубликату L1-саммари.
     *
     * <p>Триггер {@code summaries_au} сам синхронизирует {@code summaries_fts} (I-18),
     * поэтому FTS5 отдельно не обновляется.
     *
     * @return число изменённых строк ({@code 0} — записи нет)
     */
    int updateContentAndRevision(String summaryId, String content, int revision, String contentHash);

    /**
     * Удаляет саммари по идентификатору (шаг 04-01, FR-M-05).
     *
     * <p>FTS5 чистится триггером {@code summaries_ad} (I-18). Эмбеддинг удаляется
     * отдельно — через {@code EmbeddingService}, в той же транзакции.
     *
     * @param summaryId идентификатор саммари
     * @return число удалённых строк
     */
    int deleteById(String summaryId);

    /**
     * Меняет привязку саммари к теме (шаг 04-01, FR-M-08).
     *
     * @param summaryId идентификатор саммари
     * @param topicId   новый {@code topic_id}; {@code null} — «без темы»
     * @return число изменённых строк ({@code 0} — записи нет)
     */
    int updateTopicId(String summaryId, String topicId);

    /**
     * Возвращает саммари темы, упорядоченные по {@code created DESC} (шаг 04-03).
     *
     * @param topicId идентификатор темы
     * @param limit   максимальное число записей (должно быть &gt; 0)
     */
    List<SummaryRow> findByTopic(String topicId, int limit);

    /**
     * Помечает саммари устаревшим, указывая на новую ревизию (шаг 04-02, FR-M-05).
     *
     * <p>{@code revision} не меняется (I-6) — проставляется только {@code superseded_by}.
     *
     * @param oldSummaryId идентификатор устаревшей ревизии
     * @param newSummaryId идентификатор новой ревизии
     * @return число изменённых строк
     */
    int markSuperseded(String oldSummaryId, String newSummaryId);

    /**
     * Саммари сессии, упорядоченные по {@code created, summary_id} (шаг 04-03, FR-M-06).
     */
    List<SummaryRow> findBySession(String sessionId);

    /**
     * Актуальное (не устаревшее) саммари сессии с указанным хешем содержимого
     * (шаг 04-audit-fixup/03, I-27, D-E11).
     *
     * <p>Служит ключом идемпотентности ручного создания саммари: повторный клик с тем же
     * содержимым возвращает существующую запись, а не создаёт дубликат. Устаревшие ревизии
     * ({@code superseded_by IS NOT NULL}) не учитываются — вернуть их идентификатор значило бы
     * сослаться на уже заменённую запись.
     *
     * @param sessionId   идентификатор сессии
     * @param contentHash SHA-256 от Markdown-представления
     */
    Optional<SummaryRow> findBySessionAndHash(String sessionId, String contentHash);

    /**
     * Последние актуальные L1-саммари темы, упорядоченные по {@code created DESC}
     * (шаг 04-audit-fixup/04, FR-M-06, ROADMAP §7).
     *
     * <p>Отличается от {@link #findByTopic(String, int)}: только {@code level='L1'} и только
     * не заменённые ревизии — это контракт списка для UI. {@code findByTopic} используется
     * поиском, где нужны все уровни.
     *
     * @param topicId идентификатор темы
     * @param limit   максимальное число записей (должно быть &gt; 0)
     */
    List<SummaryRow> findRecentByTopic(String topicId, int limit);

    /**
     * Число саммари указанных уровней (шаг 04-04, диагностика покрытия индекса, I-16).
     *
     * @param levels уровни, например {@code ["L1", "L2"]}
     */
    long countByLevels(List<String> levels);

    /**
     * L1/L2-саммари без строки в {@code vec_embeddings} (шаг 04-04, бэкфилл).
     *
     * <p>Определяется через {@code NOT EXISTS} по {@code vec_embeddings}
     * ({@code scope='summary'}, {@code entity_id = summary_id}).
     */
    List<SummaryRow> findWithoutEmbedding();

    /**
     * FTS5-поиск по содержимому саммари (шаг 04-05, FR-SR-01).
     *
     * <p>Запрос передаётся как значение параметра {@code MATCH ?} — конкатенации нет,
     * инъекция невозможна. Невалидное FTS-выражение даёт {@code SQLITE_ERROR};
     * он пробрасывается наружу (D-FAIL-FAST, без {@code LIKE}-фолбэка).
     *
     * @param query поисковое выражение FTS5
     * @param limit максимальное число id
     * @return идентификаторы саммари по убыванию релевантности ({@code bm25} по возрастанию)
     */
    List<String> searchIds(String query, int limit);

    /**
     * Пересобирает FTS5-индекс {@code summaries_fts} из таблицы {@code summaries}
     * (шаг 04-06, FR-IDX-02, I-18).
     *
     * <p>Для external-content таблиц единственный поддерживаемый способ — служебная
     * команда {@code 'rebuild'}; ручной {@code INSERT} несовместим с режимом внешнего
     * контента. Выполняется на writer-пуле.
     *
     * @return число строк {@code summaries} после пересборки
     */
    int rebuildSearchIndex();
}
