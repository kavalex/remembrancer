package kavalex.remembrancer.storage;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;

/**
 * JDBC-реализация {@link MessageRepository} поверх {@link JdbcTemplate}
 * (единственный писатель — {@code @Primary} writer-pool).
 */
@Repository
@RequiredArgsConstructor
public class JdbcMessageRepository implements MessageRepository {

    private final JdbcTemplate jdbcTemplate;

    @Override
    public void append(String sessionId, String role, String content, Instant ts) {
        jdbcTemplate.update(
                "INSERT INTO messages(session_id, role, content, ts) VALUES (?, ?, ?, ?)",
                sessionId, role, content, ts.toString());
    }

    @Override
    public List<MessageRow> findBySessionId(String sessionId) {
        return jdbcTemplate.query(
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
