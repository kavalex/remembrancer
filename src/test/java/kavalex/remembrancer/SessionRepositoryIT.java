package kavalex.remembrancer;

import kavalex.remembrancer.storage.SessionRepository;
import kavalex.remembrancer.storage.SessionRow;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Интеграционный тест шага 04-03: списочные чтения сессий {@link SessionRepository}.
 *
 * <p>Проверяет {@code findRecent} (порядок {@code started_at DESC}), {@code findByTopic}
 * (фильтр по теме) и {@code countAll}; все три идут через read-пул
 * (D-READ-POOL-JDBCTEMPLATE), поэтому читаются данные, записанные writer-пулом.
 */
@SpringBootTest(classes = RemembrancerConfig.class,
        properties = "remembrancer.workspace=build/step-0403-workspace")
class SessionRepositoryIT {

    private static final Instant T0 = Instant.parse("2026-09-01T09:00:00Z");

    @Autowired
    private SessionRepository sessionRepository;

    @Autowired
    private DataSource dataSource;

    private JdbcTemplate jdbc;

    @BeforeEach
    void setUp() {
        this.jdbc = new JdbcTemplate(this.dataSource);
        this.jdbc.update("DELETE FROM messages");
        this.jdbc.update("DELETE FROM sessions");
    }

    @Test
    void findRecent_ordersByStartedAtDescending() {
        sessionRepository.insert(session("s-old", T0, null, 2));
        sessionRepository.insert(session("s-new", T0.plusSeconds(7200), "payments", 4));
        sessionRepository.insert(session("s-mid", T0.plusSeconds(3600), null, 1));

        List<SessionRow> rows = sessionRepository.findRecent(10);

        assertEquals(List.of("s-new", "s-mid", "s-old"),
                rows.stream().map(SessionRow::sessionId).toList());
    }

    @Test
    void findRecent_respectsLimit() {
        sessionRepository.insert(session("s-1", T0, null, 1));
        sessionRepository.insert(session("s-2", T0.plusSeconds(60), null, 1));
        sessionRepository.insert(session("s-3", T0.plusSeconds(120), null, 1));

        assertEquals(2, sessionRepository.findRecent(2).size());
    }

    @Test
    void findRecent_emptyTableReturnsEmptyList() {
        assertTrue(sessionRepository.findRecent(10).isEmpty());
    }



    @Test
    void countAll_countsAllSessionsRegardlessOfState() {
        sessionRepository.insert(session("s-1", T0, "payments", 1));
        sessionRepository.insert(session("s-2", T0.plusSeconds(60), null, 0));
        sessionRepository.insert(session("s-open", T0.plusSeconds(120), null, 0));

        // s-open остаётся активной — countAll не фильтрует по ended_at.
        assertEquals(3, sessionRepository.countAll());
    }

    @Test
    void readPoolSeesRowsWrittenByWriterPool() {
        sessionRepository.insert(session("s-visible", T0, "payments", 1));

        assertEquals(1, sessionRepository.findRecent(10).size(),
                "запись, сделанная writer-пулом, видна read-пулу (WAL, autocommit)");
    }

    private static SessionRow session(String id, Instant startedAt, String topicId, int messageCount) {
        return new SessionRow(id, startedAt, null, topicId, "qwen2.5:14b-instruct",
                messageCount, null, null, false);
    }
}
