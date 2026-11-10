package kavalex.remembrancer.storage;

import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * JDBC-реализация {@link TopicRepository} (шаг 04-00).
 *
 * <p>Запись — через {@code @Primary} writer-{@link JdbcTemplate}. Чтения
 * ({@code findActive}, {@code findById}, {@code findEmbedding}) — через read-шаблон;
 * {@code countAll} остаётся на writer, потому что вызывается внутри транзакции
 * {@code TopicSeedService} (D-READ-POOL-JDBCTEMPLATE).
 *
 * <p>Колонка {@code embedding} (BLOB) не входит в {@link #COLUMNS}: это кэш, а не доменное
 * поле темы, поэтому читается и пишется отдельными запросами.
 */
@Repository
@RequiredArgsConstructor
public class JdbcTopicRepository implements TopicRepository {

    private static final String COLUMNS = "topic_id, display_name, description, created, status";

    private final JdbcTemplate jdbcTemplate;
    @Qualifier("readJdbcTemplate")
    private final JdbcTemplate readJdbcTemplate;

    @Override
    public List<TopicRow> findActive() {
        return readJdbcTemplate.query(
                "SELECT " + COLUMNS + " FROM topics WHERE status = ? ORDER BY display_name",
                TOPIC_ROW_MAPPER,
                TopicRow.STATUS_ACTIVE);
    }

    @Override
    public Optional<TopicRow> findById(String topicId) {
        List<TopicRow> rows = readJdbcTemplate.query(
                "SELECT " + COLUMNS + " FROM topics WHERE topic_id = ?",
                TOPIC_ROW_MAPPER,
                topicId);
        return rows.stream().findFirst();
    }

    @Override
    public void insert(TopicRow row) {
        jdbcTemplate.update(
                "INSERT INTO topics(" + COLUMNS + ") VALUES (?, ?, ?, ?, ?)",
                row.topicId(),
                row.displayName(),
                row.description(),
                row.created().toString(),
                row.status());
    }

    @Override
    public void updateStatus(String topicId, String status) {
        int updated = jdbcTemplate.update(
                "UPDATE topics SET status = ? WHERE topic_id = ?",
                status,
                topicId);
        if (updated == 0) {
            throw new EmptyResultDataAccessException(
                    "Тема не найдена: " + topicId, 1);
        }
    }

    @Override
    public void updateEmbedding(String topicId, byte[] embedding) {
        int updated = jdbcTemplate.update(
                "UPDATE topics SET embedding = ? WHERE topic_id = ?",
                embedding,
                topicId);
        if (updated == 0) {
            throw new EmptyResultDataAccessException(
                    "Тема не найдена: " + topicId, 1);
        }
    }

    @Override
    public Optional<byte[]> findEmbedding(String topicId) {
        List<byte[]> rows = readJdbcTemplate.query(
                "SELECT embedding FROM topics WHERE topic_id = ?",
                (rs, rowNum) -> rs.getBytes("embedding"),
                topicId);
        // SQL NULL (эмбеддинг ещё не вычислен) — это «нет значения», а не пустой массив.
        // Отдельная проверка обязательна: Stream.findFirst() бросает NPE на null-элементе.
        if (rows.isEmpty() || rows.get(0) == null) {
            return Optional.empty();
        }
        return Optional.of(rows.get(0));
    }

    @Override
    public int countAll() {
        Integer count = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM topics", Integer.class);
        return count == null ? 0 : count;
    }

    /** Единый {@link RowMapper} (создан парсится из ISO-8601 строки в {@link Instant}). */
    private static final RowMapper<TopicRow> TOPIC_ROW_MAPPER = (ResultSet rs, int rowNum) -> new TopicRow(
            rs.getString("topic_id"),
            rs.getString("display_name"),
            rs.getString("description"),
            Instant.parse(rs.getString("created")),
            rs.getString("status")
    );
}