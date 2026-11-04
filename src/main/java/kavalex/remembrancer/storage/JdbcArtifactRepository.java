package kavalex.remembrancer.storage;

import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * JDBC-реализация {@link ArtifactRepository} (шаг 05-01).
 *
 * <p>Запись — через {@code @Primary} writer-{@link JdbcTemplate} (единственный писатель,
 * D-CONCURRENCY). Чтения — через read-шаблон (D-READ-POOL-JDBCTEMPLATE): список артефактов
 * не должен вставать в очередь за обработкой сессии.
 */
@Repository
@RequiredArgsConstructor
public class JdbcArtifactRepository implements ArtifactRepository {

    private static final String COLUMNS =
            "artifact_id, topic_id, type, title, content, source, tags, created, updated";

    private static final String SELECT_PREFIX = "SELECT " + COLUMNS + " FROM artifacts";

    private final JdbcTemplate jdbcTemplate;
    @Qualifier("readJdbcTemplate")
    private final JdbcTemplate readJdbcTemplate;

    @Override
    public void insert(ArtifactRow artifact) {
        jdbcTemplate.update(
                "INSERT INTO artifacts(" + COLUMNS + ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                artifact.artifactId(),
                artifact.topicId(),
                artifact.type(),
                artifact.title(),
                artifact.content(),
                artifact.source(),
                artifact.tags(),
                artifact.created().toString(),
                artifact.updated().toString());
    }

    @Override
    public Optional<ArtifactRow> findById(String artifactId) {
        List<ArtifactRow> rows = readJdbcTemplate.query(
                SELECT_PREFIX + " WHERE artifact_id = ?",
                ARTIFACT_ROW_MAPPER,
                artifactId);
        return rows.stream().findFirst();
    }

    @Override
    public List<ArtifactRow> findByTopic(String topicId, int limit) {
        return readJdbcTemplate.query(
                SELECT_PREFIX + " WHERE topic_id = ? ORDER BY created DESC, artifact_id LIMIT ?",
                ARTIFACT_ROW_MAPPER,
                topicId, limit);
    }

    @Override
    public List<ArtifactRow> findRecent(int limit) {
        return readJdbcTemplate.query(
                SELECT_PREFIX + " ORDER BY created DESC, artifact_id LIMIT ?",
                ARTIFACT_ROW_MAPPER,
                limit);
    }

    @Override
    public int deleteById(String artifactId) {
        return jdbcTemplate.update("DELETE FROM artifacts WHERE artifact_id = ?", artifactId);
    }

    @Override
    public int updateContent(String artifactId, String content, Instant updated) {
        return jdbcTemplate.update(
                "UPDATE artifacts SET content = ?, updated = ? WHERE artifact_id = ?",
                content, updated.toString(), artifactId);
    }

    @Override
    public int updateTopicId(String artifactId, String topicId) {
        return jdbcTemplate.update(
                "UPDATE artifacts SET topic_id = ? WHERE artifact_id = ?",
                topicId, artifactId);
    }

    @Override
    public long countAll() {
        Long count = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM artifacts", Long.class);
        return count == null ? 0L : count;
    }

    @Override
    public List<ArtifactRow> findWithoutEmbedding() {
        return readJdbcTemplate.query(
                SELECT_PREFIX + " WHERE NOT EXISTS ("
                        + "SELECT 1 FROM vec_embeddings v "
                        + "WHERE v.scope = 'artifact' AND v.entity_id = artifacts.artifact_id) "
                        + "ORDER BY created, artifact_id",
                ARTIFACT_ROW_MAPPER);
    }

    @Override
    public List<ArtifactRow> findByIds(List<String> ids) {
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        String placeholders = String.join(", ", java.util.Collections.nCopies(ids.size(), "?"));
        return readJdbcTemplate.query(
                SELECT_PREFIX + " WHERE artifact_id IN (" + placeholders + ")",
                ARTIFACT_ROW_MAPPER,
                ids.toArray());
    }

    /**
     * Единый {@link RowMapper} для {@link ArtifactRow} (9 колонок,
     * {@code created}/{@code updated} парсятся из ISO-8601 в {@link Instant}).
     */
    private static final RowMapper<ArtifactRow> ARTIFACT_ROW_MAPPER = (ResultSet rs, int rowNum) -> new ArtifactRow(
            rs.getString("artifact_id"),
            rs.getString("topic_id"),
            rs.getString("type"),
            rs.getString("title"),
            rs.getString("content"),
            rs.getString("source"),
            rs.getString("tags"),
            Instant.parse(rs.getString("created")),
            Instant.parse(rs.getString("updated"))
    );
}
