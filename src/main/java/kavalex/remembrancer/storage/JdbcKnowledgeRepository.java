package kavalex.remembrancer.storage;

import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

/**
 * JDBC-реализация {@link KnowledgeRepository} (шаг 05-03, DATA_MODEL §3.6).
 *
 * <p>Запись — через {@code @Primary} writer-{@link JdbcTemplate} (единственный писатель,
 * D-CONCURRENCY). Самостоятельные чтения — через read-шаблон, чтобы оглавление знаний не
 * вставало в очередь за записью (D-READ-POOL-JDBCTEMPLATE). {@link #countAll()} остаётся на
 * writer, потому что вызывается из транзакции инициализации (`05-04`).
 *
 * <p>{@code needs_review} хранится как {@code INTEGER} ({@code 0}/{@code 1}); в домене —
 * {@code boolean}. {@code review_after} и {@code commit_hash} nullable — читаются как
 * {@code null}.
 */
@Repository
@RequiredArgsConstructor
public class JdbcKnowledgeRepository implements KnowledgeRepository {

    private static final String COLUMNS =
            "knowledge_id, category, scope, display_name, slug, content, version, sources, "
            + "updated, review_after, commit_hash, tags, needs_review, source";

    private static final String SELECT_PREFIX = "SELECT " + COLUMNS + " FROM knowledge";

    private final JdbcTemplate jdbcTemplate;
    @Qualifier("readJdbcTemplate")
    private final JdbcTemplate readJdbcTemplate;

    @Override
    public void insert(KnowledgeRow row) {
        jdbcTemplate.update(
                "INSERT INTO knowledge(" + COLUMNS + ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                row.knowledgeId(),
                row.category(),
                row.scope(),
                row.displayName(),
                row.slug(),
                row.content(),
                row.version(),
                row.sources(),
                row.updated().toString(),
                row.reviewAfter() == null ? null : row.reviewAfter().toString(),
                row.commitHash(),
                row.tags(),
                row.needsReview() ? 1 : 0,
                row.source());
    }

    @Override
    public Optional<KnowledgeRow> findById(String knowledgeId) {
        List<KnowledgeRow> rows = readJdbcTemplate.query(
                SELECT_PREFIX + " WHERE knowledge_id = ?",
                KNOWLEDGE_ROW_MAPPER,
                knowledgeId);
        return rows.stream().findFirst();
    }

    @Override
    public Optional<KnowledgeRow> findBySlug(String scope, String slug) {
        List<KnowledgeRow> rows = readJdbcTemplate.query(
                SELECT_PREFIX + " WHERE scope = ? AND slug = ?",
                KNOWLEDGE_ROW_MAPPER,
                scope, slug);
        return rows.stream().findFirst();
    }

    @Override
    public List<KnowledgeRow> findAll() {
        return readJdbcTemplate.query(
                SELECT_PREFIX + " ORDER BY display_name, knowledge_id",
                KNOWLEDGE_ROW_MAPPER);
    }

    @Override
    public List<KnowledgeRow> findByCategory(String category) {
        return readJdbcTemplate.query(
                SELECT_PREFIX + " WHERE category = ? ORDER BY display_name, knowledge_id",
                KNOWLEDGE_ROW_MAPPER,
                category);
    }

    @Override
    public List<KnowledgeRow> findBySource(String source) {
        return readJdbcTemplate.query(
                SELECT_PREFIX + " WHERE source = ? ORDER BY display_name, knowledge_id",
                KNOWLEDGE_ROW_MAPPER,
                source);
    }

    @Override
    public List<KnowledgeRow> findByScope(String scope, int limit) {
        return readJdbcTemplate.query(
                SELECT_PREFIX + " WHERE scope = ? ORDER BY display_name, knowledge_id LIMIT ?",
                KNOWLEDGE_ROW_MAPPER,
                scope, limit);
    }

    @Override
    public List<KnowledgeRow> findByIds(List<String> knowledgeIds) {
        if (knowledgeIds == null || knowledgeIds.isEmpty()) {
            return List.of();
        }
        String placeholders = String.join(", ", Collections.nCopies(knowledgeIds.size(), "?"));
        return readJdbcTemplate.query(
                SELECT_PREFIX + " WHERE knowledge_id IN (" + placeholders + ")",
                KNOWLEDGE_ROW_MAPPER,
                knowledgeIds.toArray());
    }

    @Override
    public List<KnowledgeRow> findWithoutEmbedding() {
        return readJdbcTemplate.query(
                SELECT_PREFIX + " k WHERE NOT EXISTS (SELECT 1 FROM vec_embeddings v"
                        + " WHERE v.scope = 'knowledge' AND v.entity_id = k.knowledge_id)"
                        + " ORDER BY k.updated, k.knowledge_id",
                KNOWLEDGE_ROW_MAPPER);
    }

    @Override
    public List<KnowledgeRow> findStale(Instant now, int limit) {
        return readJdbcTemplate.query(
                SELECT_PREFIX
                        + " WHERE (review_after IS NOT NULL AND review_after <= ?) OR needs_review = 1"
                        + " ORDER BY COALESCE(review_after, ''), knowledge_id LIMIT ?",
                KNOWLEDGE_ROW_MAPPER,
                now.toString(), limit);
    }

    @Override
    public int updateContent(String knowledgeId, String content, String tags, Instant updated) {
        return jdbcTemplate.update(
                "UPDATE knowledge SET content = ?, tags = ?, updated = ? WHERE knowledge_id = ?",
                content, tags, updated.toString(), knowledgeId);
    }

    @Override
    public int updateReview(String knowledgeId, Instant reviewAfter, boolean needsReview) {
        return jdbcTemplate.update(
                "UPDATE knowledge SET review_after = ?, needs_review = ? WHERE knowledge_id = ?",
                reviewAfter == null ? null : reviewAfter.toString(),
                needsReview ? 1 : 0,
                knowledgeId);
    }

    @Override
    public int updateCommitHash(String knowledgeId, String commitHash) {
        return jdbcTemplate.update(
                "UPDATE knowledge SET commit_hash = ? WHERE knowledge_id = ?",
                commitHash, knowledgeId);
    }

    @Override
    public int deleteById(String knowledgeId) {
        return jdbcTemplate.update("DELETE FROM knowledge WHERE knowledge_id = ?", knowledgeId);
    }

    @Override
    public long countAll() {
        Long count = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM knowledge", Long.class);
        return count == null ? 0L : count;
    }

    private static final RowMapper<KnowledgeRow> KNOWLEDGE_ROW_MAPPER = (ResultSet rs, int rowNum) -> {
        String reviewAfter = rs.getString("review_after");
        return new KnowledgeRow(
                rs.getString("knowledge_id"),
                rs.getString("category"),
                rs.getString("scope"),
                rs.getString("display_name"),
                rs.getString("slug"),
                rs.getString("content"),
                rs.getString("version"),
                rs.getString("sources"),
                Instant.parse(rs.getString("updated")),
                reviewAfter == null ? null : Instant.parse(reviewAfter),
                rs.getString("commit_hash"),
                rs.getString("tags"),
                rs.getInt("needs_review") != 0,
                rs.getString("source"));
    };
}
