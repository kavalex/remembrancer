package kavalex.remembrancer.storage;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * JDBC-реализация {@link SummaryRepository} поверх {@link JdbcTemplate}
 * (единственный писатель — {@code @Primary} writer-pool).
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
}
