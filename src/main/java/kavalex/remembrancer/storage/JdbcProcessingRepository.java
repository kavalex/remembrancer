package kavalex.remembrancer.storage;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.Instant;

/**
 * JDBC-реализация {@link ProcessingRepository} поверх {@link JdbcTemplate}
 * (единственный писатель — {@code @Primary} writer-pool).
 *
 * <p>Таблица {@code processing} — однострочная (I-3); строка не заводится миграцией
 * ({@code step TEXT NOT NULL}), поэтому {@link #setActive(String, String)} создаёт её
 * при необходимости, а {@link #isActive()} / {@link #getStep()} безопасны при её
 * отсутствии. Очистка висящей записи при старте вызывается из
 * {@code StartupInitializer} (ApplicationRunner), а не из {@code @PostConstruct}.
 */
@Slf4j
@Repository
@RequiredArgsConstructor
public class JdbcProcessingRepository implements ProcessingRepository {

    private final JdbcTemplate jdbcTemplate;

    @Override
    public void setActive(String step, String sessionId) {
        String sql = "INSERT INTO processing(id, active, session_id, step, started_at, pid) "
                + "VALUES (1, 1, ?, ?, ?, ?) "
                + "ON CONFLICT(id) DO UPDATE SET "
                + "active = 1, session_id = excluded.session_id, step = excluded.step, "
                + "started_at = excluded.started_at, pid = excluded.pid";
        jdbcTemplate.update(sql, sessionId, step, now(), currentPid());
    }

    @Override
    public void clear() {
        // step тоже сбрасывается: 'cleanup' — допустимое значение CHECK-ограничения,
        // означающее «обработка не идёт». Иначе шаг последней операции остался бы в
        // строке навсегда.
        jdbcTemplate.update(
                "UPDATE processing SET active = 0, session_id = NULL, pid = NULL, "
                        + "step = 'cleanup' WHERE id = 1");
    }

    @Override
    public boolean isActive() {
        Integer active = jdbcTemplate.query(
                "SELECT active FROM processing WHERE id = 1",
                resultSet -> resultSet.next() ? resultSet.getInt(1) : null);
        return active != null && active == 1;
    }

    @Override
    public String getStep() {
        return jdbcTemplate.query(
                "SELECT step FROM processing WHERE id = 1",
                resultSet -> resultSet.next() ? resultSet.getString(1) : null);
    }

    @Override
    public String getActiveStep() {
        return jdbcTemplate.query(
                "SELECT step FROM processing WHERE id = 1 AND active = 1",
                resultSet -> resultSet.next() ? resultSet.getString(1) : null);
    }

    @Override
    public void clearStaleProcessing() {
        Integer active = jdbcTemplate.query(
                "SELECT active FROM processing WHERE id = 1",
                resultSet -> resultSet.next() ? resultSet.getInt(1) : null);
        if (active == null || active != 1) {
            return;
        }
        Long pid = jdbcTemplate.query(
                "SELECT pid FROM processing WHERE id = 1",
                resultSet -> resultSet.next() ? resultSet.getObject(1, Long.class) : null);
        if (pid == null || ProcessHandle.of(pid).isEmpty()) {
            log.warn("processing: висящая запись (pid={}) — очищаю", pid);
            clear();
        }
    }

    private long currentPid() {
        return ProcessHandle.current().pid();
    }

    private String now() {
        return Instant.now().toString();
    }
}
