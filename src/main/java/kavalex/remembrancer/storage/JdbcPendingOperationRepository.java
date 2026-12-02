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
 * JDBC-реализация {@link PendingOperationRepository} (шаг 06-03, DATA_MODEL §3.14).
 *
 * <p>Запись — через {@code @Primary} writer-{@link JdbcTemplate} (единственный писатель,
 * D-CONCURRENCY). Самостоятельные чтения (список очереди, выборка просроченных) — через
 * read-шаблон, чтобы показ очереди не вставал в очередь за записью
 * (D-READ-POOL-JDBCTEMPLATE).
 *
 * <p>Время хранится текстом в формате ISO-8601 (UTC) — как в остальных таблицах
 * проекта ({@code sessions.updated}, {@code knowledge.updated}).
 */
@Repository
@RequiredArgsConstructor
public class JdbcPendingOperationRepository implements PendingOperationRepository {

    private static final String COLUMNS =
            "id, type, session_id, payload, created_at, attempts, last_attempt, last_error, "
            + "next_retry, status";

    private static final String SELECT_PREFIX = "SELECT " + COLUMNS + " FROM pending_operations";

    /**
     * Порядок показа в очереди: сначала активные, затем исчерпавшие попытки и отменённые.
     */
    private static final String ORDER_BY_STATUS =
            " ORDER BY CASE status WHEN 'pending' THEN 0 WHEN 'running' THEN 1 "
            + "WHEN 'failed' THEN 2 ELSE 3 END, created_at, id";

    private final JdbcTemplate jdbcTemplate;
    @Qualifier("readJdbcTemplate")
    private final JdbcTemplate readJdbcTemplate;

    @Override
    public void insert(PendingOperationRow row) {
        jdbcTemplate.update(
                "INSERT INTO pending_operations(" + COLUMNS + ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                row.id(),
                row.type(),
                row.sessionId(),
                row.payload(),
                row.createdAt().toString(),
                row.attempts(),
                row.lastAttempt() == null ? null : row.lastAttempt().toString(),
                row.lastError(),
                row.nextRetry() == null ? null : row.nextRetry().toString(),
                row.status());
    }

    @Override
    public Optional<PendingOperationRow> findById(String id) {
        List<PendingOperationRow> rows = readJdbcTemplate.query(
                SELECT_PREFIX + " WHERE id = ?",
                PENDING_OPERATION_ROW_MAPPER,
                id);
        return rows.stream().findFirst();
    }

    @Override
    public List<PendingOperationRow> findAll() {
        return readJdbcTemplate.query(SELECT_PREFIX + ORDER_BY_STATUS, PENDING_OPERATION_ROW_MAPPER);
    }

    @Override
    public List<PendingOperationRow> findDue(Instant now) {
        return readJdbcTemplate.query(
                SELECT_PREFIX + " WHERE status = 'pending' "
                        + "AND (next_retry IS NULL OR next_retry <= ?) ORDER BY next_retry, id",
                PENDING_OPERATION_ROW_MAPPER,
                now.toString());
    }

    @Override
    public int markRunning(String id, Instant now) {
        return jdbcTemplate.update(
                "UPDATE pending_operations SET status = 'running', last_attempt = ? "
                        + "WHERE id = ? AND status = 'pending'",
                now.toString(), id);
    }

    @Override
    public int markRetry(String id, int attempts, String error, Instant nextRetry, String expectedStatus) {
        return jdbcTemplate.update(
                "UPDATE pending_operations SET status = 'pending', attempts = ?, last_error = ?, "
                        + "next_retry = ? WHERE id = ? AND status = ?",
                attempts, error, nextRetry.toString(), id, expectedStatus);
    }

    @Override
    public int markFailed(String id, int attempts, String error, String expectedStatus) {
        return jdbcTemplate.update(
                "UPDATE pending_operations SET status = 'failed', attempts = ?, last_error = ?, "
                        + "next_retry = NULL WHERE id = ? AND status = ?",
                attempts, error, id, expectedStatus);
    }

    @Override
    public int markCancelled(String id) {
        return jdbcTemplate.update(
                "UPDATE pending_operations SET status = 'cancelled' "
                        + "WHERE id = ? AND status != 'cancelled'", id);
    }

    @Override
    public int scheduleManualRetry(String id, Instant nextRetry, List<String> expectedStatuses) {
        if (expectedStatuses.isEmpty()) {
            return 0;
        }
        String placeholders = String.join(", ", expectedStatuses.stream().map(s -> "?").toList());
        Object[] args = new Object[expectedStatuses.size() + 2];
        args[0] = nextRetry.toString();
        args[1] = id;
        for (int i = 0; i < expectedStatuses.size(); i++) {
            args[i + 2] = expectedStatuses.get(i);
        }
        return jdbcTemplate.update(
                "UPDATE pending_operations SET status = 'pending', attempts = 1, last_error = NULL, "
                        + "next_retry = ? WHERE id = ? AND status IN (" + placeholders + ")",
                args);
    }

    @Override
    public int releaseRunning(Instant now) {
        return jdbcTemplate.update(
                "UPDATE pending_operations SET status = 'pending', next_retry = ? "
                        + "WHERE status = 'running'",
                now.toString());
    }

    @Override
    public int delete(String id, String expectedStatus) {
        return jdbcTemplate.update(
                "DELETE FROM pending_operations WHERE id = ? AND status = ?", id, expectedStatus);
    }

    @Override
    public int countActive() {
        Integer count = readJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM pending_operations WHERE status IN ('pending', 'running')",
                Integer.class);
        return count == null ? 0 : count;
    }

    private static final RowMapper<PendingOperationRow> PENDING_OPERATION_ROW_MAPPER =
            (ResultSet rs, int rowNum) -> {
                String lastAttempt = rs.getString("last_attempt");
                String nextRetry = rs.getString("next_retry");
                return new PendingOperationRow(
                        rs.getString("id"),
                        rs.getString("type"),
                        rs.getString("session_id"),
                        rs.getString("payload"),
                        Instant.parse(rs.getString("created_at")),
                        rs.getInt("attempts"),
                        lastAttempt == null ? null : Instant.parse(lastAttempt),
                        rs.getString("last_error"),
                        nextRetry == null ? null : Instant.parse(nextRetry),
                        rs.getString("status"));
            };
}
