package kavalex.remembrancer.storage;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Порт чтения/записи курируемой базы знаний (шаг 05-03, DATA_MODEL §3.6).
 *
 * <p>Интерфейс отделён от JDBC-реализации ({@link JdbcKnowledgeRepository}), чтобы сервисы
 * зависели от контракта, а не от драйвера (ENGINEERING §1, ports & adapters).
 *
 * <p>Записи идут через writer-{@code JdbcTemplate}, самостоятельные чтения — через
 * read-шаблон (D-READ-POOL-JDBCTEMPLATE). {@link #countAll()} остаётся на writer, потому что
 * вызывается из транзакции инициализации (`05-04`).
 */
public interface KnowledgeRepository {

    /**
     * Вставляет знание.
     */
    void insert(KnowledgeRow row);

    /**
     * Возвращает знание по идентификатору.
     */
    Optional<KnowledgeRow> findById(String knowledgeId);

    /**
     * Ищет знание по {@code scope} + {@code slug} — проверка уникальности слага (FR-K-01).
     */
    Optional<KnowledgeRow> findBySlug(String scope, String slug);

    /**
     * Все знания без фильтров, упорядоченные по {@code display_name, knowledge_id}.
     */
    List<KnowledgeRow> findAll();

    /**
     * Знания категории (строка БД: {@code self|tool|repo|general}).
     */
    List<KnowledgeRow> findByCategory(String category);

    /**
     * Знания указанного происхождения (например, {@code template} для
     * {@code /knowledge refresh all}, шаг 05-06).
     */
    List<KnowledgeRow> findBySource(String source);

    /**
     * Знания области {@code scope}, не более {@code limit}, по {@code display_name}.
     */
    List<KnowledgeRow> findByScope(String scope, int limit);

    /**
     * Знания по набору идентификаторов — пакетная загрузка канала знаний в поиске
     * (шаг 05-08).
     *
     * @return пустой список, если {@code knowledgeIds} пуст или {@code null}
     */
    List<KnowledgeRow> findByIds(List<String> knowledgeIds);

    /**
     * Знания без строки в {@code vec_embeddings} (шаг 05-08, FR-IDX-04, I-17).
     *
     * <p>Единственное место, где порт знаний знает про {@code vec_embeddings}: это предикат
     * отбора для бэкфилла, а не чтение векторов — как у
     * {@code SummaryRepository.findWithoutEmbedding} (шаг 04-04).
     */
    List<KnowledgeRow> findWithoutEmbedding();

    /**
     * Знания, требующие ревью: истёкший {@code review_after} или {@code needs_review = 1}
     * (FR-K-10).
     *
     * @param now   текущий момент
     * @param limit максимальное число записей
     */
    List<KnowledgeRow> findStale(Instant now, int limit);

    /**
     * Обновляет содержимое, теги и отметку времени (FR-K-16).
     *
     * @return число изменённых строк ({@code 0} — записи нет)
     */
    int updateContent(String knowledgeId, String content, String tags, Instant updated);

    /**
     * Обновляет дату следующего ревью и флаг «требует ревью» (FR-K-11, FR-K-14).
     *
     * @return число изменённых строк
     */
    int updateReview(String knowledgeId, Instant reviewAfter, boolean needsReview);

    /**
     * Обновляет git-коммит (только для категории {@code self}, I-8).
     *
     * @return число изменённых строк
     */
    int updateCommitHash(String knowledgeId, String commitHash);

    /**
     * Удаляет знание по идентификатору (шаг 05-08, I-17).
     *
     * <p>Эмбеддинг удаляется вызывающим сервисом в той же транзакции —
     * {@code EmbeddingService.deleteKnowledgeEmbedding}.
     *
     * @return число удалённых строк ({@code 0} — записи нет)
     */
    int deleteById(String knowledgeId);

    /**
     * Число знаний (диагностика покрытия индекса, шаг 05-08).
     *
     * <p>На writer-шаблоне: вызывается внутри транзакции инициализации
     * (D-READ-POOL-JDBCTEMPLATE).
     */
    long countAll();
}
