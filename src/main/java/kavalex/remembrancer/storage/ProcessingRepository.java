package kavalex.remembrancer.storage;

import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.DependsOn;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.time.Instant;

/**
 * Управление singleton-записью {@code processing} (шаг 00-05).
 *
 * <p>Таблица {@code processing} — однострочная (I-3); строка не заводится миграцией
 * ({@code step TEXT NOT NULL}), поэтому {@link #setActive(String, String)} создаёт её
 * при необходимости, а {@link #isActive()} / {@link #getStep()} безопасны при её
 * отсутствии.
 *
 * <p>При старте вызывается {@link #clearStaleProcessing()}: если {@code active=1},
 * а процесса с записанным PID нет — запись висящая, WARN + очистка. UI-блокировка
 * и интеграция с writer-lock — Phase 1+.
 */
@Component
@DependsOn("flywayRunner")
public class ProcessingRepository {

    private static final Logger log = LoggerFactory.getLogger(ProcessingRepository.class);

    private final JdbcTemplate jdbcTemplate;

    public ProcessingRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @PostConstruct
    void clearStaleOnStartup() {
        clearStaleProcessing();
    }

    /** Устанавливает активную обработку; создаёт singleton-строку при отсутствии. */
    public void setActive(String step, String sessionId) {
        String sql = "INSERT INTO processing(id, active, session_id, step, started_at, pid) "
                + "VALUES (1, 1, ?, ?, ?, ?) "
                + "ON CONFLICT(id) DO UPDATE SET "
                + "active = 1, session_id = excluded.session_id, step = excluded.step, "
                + "started_at = excluded.started_at, pid = excluded.pid";
        jdbcTemplate.update(sql, sessionId, step, now(), currentPid());
    }

    /**
     * Снимает признак активной обработки. Поле {@code step} не обнуляется: оно
     * {@code TEXT NOT NULL} (DATA_MODEL §3.15).
     */
    public void clear() {
        jdbcTemplate.update(
                "UPDATE processing SET active = 0, session_id = NULL, pid = NULL WHERE id = 1");
    }

    /** {@code true}, если идёт активная обработка (нет строки → {@code false}). */
    public boolean isActive() {
        Integer active = jdbcTemplate.query(
                "SELECT active FROM processing WHERE id = 1",
                resultSet -> resultSet.next() ? resultSet.getInt(1) : null);
        return active != null && active == 1;
    }

    /** Текущий шаг обработки или {@code null}, если строки нет. */
    public String getStep() {
        return jdbcTemplate.query(
                "SELECT step FROM processing WHERE id = 1",
                resultSet -> resultSet.next() ? resultSet.getString(1) : null);
    }

    /**
     * Проверка при старте (шаг 00-05, §7): если {@code active=1}, а процесса с
     * записанным PID нет — запись висящая; WARN и {@link #clear()}.
     */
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
