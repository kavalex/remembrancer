package kavalex.remembrancer.storage;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * JDBC-реализация {@link SummaryRepository} поверх {@link JdbcTemplate}
 * (единственный писатель — {@code @Primary} writer-pool; чтение — через read-pool).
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
        List<SummaryRow> rows = jdbcTemplate.query(
                SELECT_PREFIX + " WHERE summary_id = ?",
                SUMMARY_ROW_MAPPER,
                summaryId);
        return rows.stream().findFirst();
    }

    @Override
    public List<SummaryRow> findBySessionId(String sessionId) {
        return jdbcTemplate.query(
                SELECT_PREFIX + " WHERE session_id = ? ORDER BY created DESC, summary_id",
                SUMMARY_ROW_MAPPER,
                sessionId);
    }

    @Override
    public List<SummaryRow> findRecent(int limit) {
        return jdbcTemplate.query(
                SELECT_PREFIX + " WHERE level = 'L1' ORDER BY created DESC, summary_id LIMIT ?",
                SUMMARY_ROW_MAPPER,
                limit);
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
