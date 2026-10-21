package kavalex.remembrancer.storage;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * JDBC-реализация {@link SessionRepository} поверх {@link JdbcTemplate}
 * (единственный писатель — {@code @Primary} writer-pool).
 *
 * <p>Согласованность {@code ended_at}/{@code end_reason} (I-1, I-2) обеспечивается
 * {@code CHECK}-констрейнтом схемы: репозиторий не может записать рассогласованную пару.
 */
@Repository
@RequiredArgsConstructor
public class JdbcSessionRepository implements SessionRepository {

    private static final String COLUMNS =
            "session_id, started_at, ended_at, topic_id, model, message_count, end_reason, archive_path, processed";

    private static final RowMapper<SessionRow> MAPPER = (rs, rowNum) -> new SessionRow(
            rs.getString("session_id"),
            instant(rs.getString("started_at")),
            instant(rs.getString("ended_at")),
            rs.getString("topic_id"),
            rs.getString("model"),
            rs.getInt("message_count"),
            rs.getString("end_reason"),
            rs.getString("archive_path"),
            rs.getInt("processed") == 1);

    private final JdbcTemplate jdbcTemplate;

    @Override
    public void insert(SessionRow session) {
        jdbcTemplate.update(
                "INSERT INTO sessions(" + COLUMNS + ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                session.sessionId(),
                toText(session.startedAt()),
                toText(session.endedAt()),
                session.topicId(),
                session.model(),
                session.messageCount(),
                session.endReason(),
                session.archivePath(),
                session.processed() ? 1 : 0);
    }

    @Override
    public Optional<SessionRow> findActive() {
        return queryOne("SELECT " + COLUMNS + " FROM sessions "
                + "WHERE ended_at IS NULL ORDER BY started_at DESC LIMIT 1");
    }

    @Override
    public Optional<SessionRow> findById(String sessionId) {
        return queryOne("SELECT " + COLUMNS + " FROM sessions WHERE session_id = ?", sessionId);
    }

    @Override
    public void incrementMessageCount(String sessionId) {
        jdbcTemplate.update(
                "UPDATE sessions SET message_count = message_count + 1 WHERE session_id = ?",
                sessionId);
    }

    @Override
    public void closeSession(String sessionId, Instant endedAt, String endReason,
                             String archivePath, int messageCount) {
        jdbcTemplate.update(
                "UPDATE sessions SET ended_at = ?, end_reason = ?, archive_path = ?, message_count = ? "
                        + "WHERE session_id = ? AND ended_at IS NULL",
                toText(endedAt), endReason, archivePath, messageCount, sessionId);
    }

    @Override
    public void assignTopic(String sessionId, String topicId) {
        // «Без темы» хранится как NULL — это и есть отсутствие привязки.
        jdbcTemplate.update(
                "UPDATE sessions SET topic_id = ? WHERE session_id = ? AND ended_at IS NULL",
                topicId, sessionId);
    }

    private Optional<SessionRow> queryOne(String sql, Object... args) {
        List<SessionRow> rows = jdbcTemplate.query(sql, MAPPER, args);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    private static String toText(Instant instant) {
        return instant == null ? null : instant.toString();
    }

    private static Instant instant(String value) {
        return value == null ? null : Instant.parse(value);
    }
}
