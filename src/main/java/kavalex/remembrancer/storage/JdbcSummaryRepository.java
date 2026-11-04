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
 * JDBC-реализация {@link SummaryRepository} (шаг 04-00).
 *
 * <p>Запись — через {@code @Primary} writer-{@link JdbcTemplate} (единственный писатель,
 * D-CONCURRENCY). Самостоятельные чтения — через read-шаблон, чтобы список саммари не
 * вставал в очередь за записью (D-READ-POOL-JDBCTEMPLATE).
 *
 * <p>FTS5-синхронизация ({@code summaries_fts}) выполняется триггерами
 * {@code summaries_ai}/{@code summaries_ad}/{@code summaries_au} (I-18).
 */
@Repository
@RequiredArgsConstructor
public class JdbcSummaryRepository implements SummaryRepository {

    private static final String COLUMNS =
            "summary_id, session_id, topic_id, level, status, revision, content_hash, "
            + "created, model, content, contradicts, supersedes, superseded_by, "
            + "source_archives, source_summaries, tags";

    private static final String SELECT_PREFIX = "SELECT " + COLUMNS + " FROM summaries";

    private final JdbcTemplate jdbcTemplate;
    @Qualifier("readJdbcTemplate")
    private final JdbcTemplate readJdbcTemplate;

    @Override
    public void insert(SummaryRow summary) {
        jdbcTemplate.update(
                "INSERT INTO summaries(" + COLUMNS + ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                summary.summaryId(),
                summary.sessionId(),
                summary.topicId(),
                summary.level(),
                summary.status(),
                summary.revision(),
                summary.contentHash(),
                summary.created().toString(),
                summary.model(),
                summary.content(),
                summary.contradicts(),
                summary.supersedes(),
                summary.supersededBy(),
                summary.sourceArchives(),
                summary.sourceSummaries(),
                summary.tags());
    }

    @Override
    public Optional<SummaryRow> findById(String summaryId) {
        List<SummaryRow> rows = readJdbcTemplate.query(
                SELECT_PREFIX + " WHERE summary_id = ?",
                SUMMARY_ROW_MAPPER,
                summaryId);
        return rows.stream().findFirst();
    }

    @Override
    public List<SummaryRow> findByIds(List<String> summaryIds) {
        if (summaryIds == null || summaryIds.isEmpty()) {
            return List.of();
        }
        String placeholders = String.join(", ", Collections.nCopies(summaryIds.size(), "?"));
        return readJdbcTemplate.query(
                SELECT_PREFIX + " WHERE summary_id IN (" + placeholders + ")",
                SUMMARY_ROW_MAPPER,
                summaryIds.toArray());
    }

    @Override
    public List<SummaryRow> findRecent(int limit) {
        return readJdbcTemplate.query(
                SELECT_PREFIX + " WHERE level = 'L1' ORDER BY created DESC, summary_id LIMIT ?",
                SUMMARY_ROW_MAPPER,
                limit);
    }

    @Override
    public int deleteById(String summaryId) {
        return jdbcTemplate.update("DELETE FROM summaries WHERE summary_id = ?", summaryId);
    }

    @Override
    public int updateContentAndRevision(String summaryId, String content, int revision, String contentHash) {
        return jdbcTemplate.update(
                "UPDATE summaries SET content = ?, revision = ?, content_hash = ? WHERE summary_id = ?",
                content, revision, contentHash, summaryId);
    }

    @Override
    public int updateTopicId(String summaryId, String topicId) {
        return jdbcTemplate.update(
                "UPDATE summaries SET topic_id = ? WHERE summary_id = ?",
                topicId, summaryId);
    }

    @Override
    public List<SummaryRow> findByTopic(String topicId, int limit) {
        return readJdbcTemplate.query(
                SELECT_PREFIX + " WHERE topic_id = ? ORDER BY created DESC, summary_id LIMIT ?",
                SUMMARY_ROW_MAPPER,
                topicId, limit);
    }

    @Override
    public int markSuperseded(String oldSummaryId, String newSummaryId) {
        return jdbcTemplate.update(
                "UPDATE summaries SET superseded_by = ? WHERE summary_id = ?",
                newSummaryId, oldSummaryId);
    }

    @Override
    public List<SummaryRow> findBySession(String sessionId) {
        return readJdbcTemplate.query(
                SELECT_PREFIX + " WHERE session_id = ? ORDER BY created, summary_id",
                SUMMARY_ROW_MAPPER,
                sessionId);
    }

    @Override
    public Optional<SummaryRow> findBySessionAndHash(String sessionId, String contentHash) {
        List<SummaryRow> rows = readJdbcTemplate.query(
                SELECT_PREFIX
                        + " WHERE session_id = ? AND content_hash = ? AND superseded_by IS NULL"
                        + " ORDER BY created DESC, summary_id LIMIT 1",
                SUMMARY_ROW_MAPPER,
                sessionId,
                contentHash);
        return rows.stream().findFirst();
    }

    @Override
    public List<SummaryRow> findRecentByTopic(String topicId, int limit) {
        return readJdbcTemplate.query(
                SELECT_PREFIX
                        + " WHERE topic_id = ? AND level = 'L1' AND superseded_by IS NULL"
                        + " ORDER BY created DESC, summary_id LIMIT ?",
                SUMMARY_ROW_MAPPER,
                topicId,
                limit);
    }

    @Override
    public long countByLevels(List<String> levels) {
        if (levels == null || levels.isEmpty()) {
            return 0L;
        }
        String placeholders = String.join(", ", java.util.Collections.nCopies(levels.size(), "?"));
        Long count = readJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM summaries WHERE level IN (" + placeholders + ")",
                Long.class,
                levels.toArray());
        return count == null ? 0L : count;
    }

    @Override
    public List<SummaryRow> findWithoutEmbedding() {
        return readJdbcTemplate.query(
                SELECT_PREFIX + " WHERE level IN ('L1','L2') AND NOT EXISTS ("
                        + "SELECT 1 FROM vec_embeddings v "
                        + "WHERE v.scope = 'summary' AND v.entity_id = summaries.summary_id) "
                        + "ORDER BY created, summary_id",
                SUMMARY_ROW_MAPPER);
    }

    @Override
    public List<String> searchIds(String query, int limit) {
        return readJdbcTemplate.queryForList(
                "SELECT summary_id FROM summaries_fts WHERE summaries_fts MATCH ? "
                        + "ORDER BY bm25(summaries_fts), summary_id LIMIT ?",
                String.class,
                query, limit);
    }

    @Override
    public int rebuildSearchIndex() {
        jdbcTemplate.update("INSERT INTO summaries_fts(summaries_fts) VALUES('rebuild')");
        Long count = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM summaries", Long.class);
        return count == null ? 0 : count.intValue();
    }

    /**
     * Единый {@link RowMapper} для {@link SummaryRow} (16 колонок,
     * {@code created} парсится из ISO-8601 строки в {@link Instant}).
     *
     * <p>JSON-колонки ({@code contradicts}, {@code supersedes},
     * {@code source_archives}, {@code source_summaries}, {@code tags}) остаются строками —
     * их чтение происходит в {@code services}-слое (Phase 4/5).
     */
    private static final RowMapper<SummaryRow> SUMMARY_ROW_MAPPER = (ResultSet rs, int rowNum) -> new SummaryRow(
            rs.getString("summary_id"),
            rs.getString("session_id"),
            rs.getString("topic_id"),
            rs.getString("level"),
            rs.getString("status"),
            rs.getInt("revision"),
            rs.getString("content_hash"),
            Instant.parse(rs.getString("created")),
            rs.getString("model"),
            rs.getString("content"),
            rs.getString("contradicts"),
            rs.getString("supersedes"),
            rs.getString("superseded_by"),
            rs.getString("source_archives"),
            rs.getString("source_summaries"),
            rs.getString("tags")
    );
}
