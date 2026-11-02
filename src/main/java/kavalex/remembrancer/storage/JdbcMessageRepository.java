package kavalex.remembrancer.storage;

import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;

/**
 * JDBC-реализация {@link MessageRepository} (шаг 04-00).
 *
 * <p>{@code append} — через {@code @Primary} writer-{@link JdbcTemplate};
 * {@code findBySessionId} — через read-шаблон (D-READ-POOL-JDBCTEMPLATE).
 */
@Repository
@RequiredArgsConstructor
public class JdbcMessageRepository implements MessageRepository {

    private final JdbcTemplate jdbcTemplate;
    @Qualifier("readJdbcTemplate")
    private final JdbcTemplate readJdbcTemplate;

    @Override
    public void append(String sessionId, String role, String content, Instant ts) {
        jdbcTemplate.update(
                "INSERT INTO messages(session_id, role, content, ts) VALUES (?, ?, ?, ?)",
                sessionId, role, content, ts.toString());
    }

    @Override
    public List<MessageRow> findBySessionId(String sessionId) {
        return readJdbcTemplate.query(
                "SELECT id, session_id, role, content, ts FROM messages "
                        + "WHERE session_id = ? ORDER BY ts, id",
                (rs, rowNum) -> new MessageRow(
                        rs.getLong("id"),
                        rs.getString("session_id"),
                        rs.getString("role"),
                        rs.getString("content"),
                        Instant.parse(rs.getString("ts"))),
                sessionId);
    }
}
