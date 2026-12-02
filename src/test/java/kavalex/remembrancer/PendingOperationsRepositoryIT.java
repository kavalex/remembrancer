package kavalex.remembrancer;

import javafx.application.Platform;
import kavalex.remembrancer.services.BackgroundJobsStarter;
import kavalex.remembrancer.services.PendingOperationType;
import kavalex.remembrancer.services.RawPersistService;
import kavalex.remembrancer.services.PendingOperationsService;
import kavalex.remembrancer.services.SessionService;
import kavalex.remembrancer.services.SummarizationService;
import kavalex.remembrancer.services.SummaryContent;
import kavalex.remembrancer.storage.PendingOperationRepository;
import kavalex.remembrancer.storage.PendingOperationRow;
import kavalex.remembrancer.storage.SessionRow;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import org.mockito.Mockito;

/**
 * Интеграционные тесты очереди отложенных операций на реальной SQLite-схеме
 * (аудит фазы 06): CAS-переходы, отмена во время выполнения и ограничения схемы.
 */
@SpringBootTest(classes = {RemembrancerConfig.class, PendingOperationsRepositoryIT.TestConfig.class},
        properties = "remembrancer.workspace=build/pending-ops-workspace")
class PendingOperationsRepositoryIT {

    private static final Instant NOW = Instant.parse("2026-12-01T10:00:00Z");
    private static final MutableClock TEST_CLOCK = new MutableClock(NOW);

    /** Управляемые часы: backoff 1 мин можно «прокрутить» без реального ожидания. */
    private static final class MutableClock extends Clock {
        private Instant instant;

        private MutableClock(Instant instant) {
            this.instant = instant;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return instant;
        }
    }

    @TestConfiguration
    static class TestConfig {

        @Bean
        @Primary
        BackgroundJobsStarter backgroundJobsStarter() {
            return mock(BackgroundJobsStarter.class);
        }

        @Bean
        @Primary
        Clock testClock() {
            return TEST_CLOCK;
        }

        @Bean
        @Primary
        SummarizationService summarizationService() {
            return mock(SummarizationService.class);
        }

        @Bean
        @Primary
        EmbeddingModel embeddingModel() {
            EmbeddingModel model = mock(EmbeddingModel.class);
            when(model.embed(anyString())).thenReturn(new float[768]);
            return model;
        }
    }

    /**
     * StartupInitializer публикует {@code PendingQueueChanged}, а слушатель StatusBar
     * уходит в FX-поток. В проде он уже поднят в {@code RemembrancerApplication.init()},
     * в тесте его нужно поднять явно.
     */
    @BeforeAll
    static void startJavaFxToolkit() throws InterruptedException {
        CountDownLatch ready = new CountDownLatch(1);
        try {
            Platform.startup(ready::countDown);
            assertTrue(ready.await(5, TimeUnit.SECONDS), "FX-тулкит не стартовал");
        } catch (IllegalStateException alreadyStarted) {
            // тулкит уже поднят другим UI-тестом в той же JVM
        }
    }

    @Autowired
    private PendingOperationRepository repository;

    @Autowired
    private PendingOperationsService pendingOperationsService;

    @Autowired
    private SessionService sessionService;

    @Autowired
    private RawPersistService rawPersistService;

    @Autowired
    private SummarizationService summarizationService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void cleanQueue() {
        jdbcTemplate.update("DELETE FROM pending_operations");
        jdbcTemplate.update("DELETE FROM summaries");
        jdbcTemplate.update("DELETE FROM messages");
        jdbcTemplate.update("DELETE FROM sessions");
        TEST_CLOCK.instant = NOW;
        Mockito.reset(summarizationService);
    }

    @Test
    void insertAndFindDue() {
        repository.insert(row("po-due", "pending", NOW.minusSeconds(60)));
        repository.insert(row("po-later", "pending", NOW.plusSeconds(60)));

        List<PendingOperationRow> due = repository.findDue(NOW);

        assertEquals(List.of("po-due"), due.stream().map(PendingOperationRow::id).toList());
        assertEquals("sess-1", due.getFirst().sessionId());
        assertEquals("summarize", due.getFirst().type());
        assertEquals(1, due.getFirst().attempts());
    }

    @Test
    void markRunningIsCompareAndSet() {
        repository.insert(row("po-1", "pending", NOW));

        assertEquals(1, repository.markRunning("po-1", NOW));
        assertEquals(0, repository.markRunning("po-1", NOW.plusSeconds(1)));

        PendingOperationRow row = repository.findById("po-1").orElseThrow();
        assertEquals("running", row.status());
        assertEquals(NOW, row.lastAttempt());
    }

    @Test
    void transitionsRequireExpectedStatus() {
        repository.insert(row("po-1", "running", NOW));

        assertEquals(0, repository.markRetry("po-1", 2, "ошибка", NOW, "pending"));
        assertEquals(1, repository.markRetry("po-1", 2, "ошибка", NOW, "running"));
        assertEquals("pending", repository.findById("po-1").orElseThrow().status());

        assertEquals(0, repository.markFailed("po-1", 3, "ошибка", "failed"));
        assertEquals(1, repository.markRunning("po-1", NOW));
        assertEquals(1, repository.markFailed("po-1", 3, "ошибка", "running"));
        PendingOperationRow failed = repository.findById("po-1").orElseThrow();
        assertEquals("failed", failed.status());
        assertEquals(3, failed.attempts());
        assertEquals(null, failed.nextRetry());

        assertEquals(0, repository.delete("po-1", "failed-wrong"));
        assertEquals(1, repository.delete("po-1", "failed"));
        assertTrue(repository.findById("po-1").isEmpty());
    }

    @Test
    void cancelDuringRunningWins() {
        repository.insert(row("po-1", "running", NOW));

        assertEquals(1, repository.markCancelled("po-1"));
        assertEquals(0, repository.markCancelled("po-1"));
        assertEquals(0, repository.delete("po-1", "running"));

        Optional<PendingOperationRow> row = repository.findById("po-1");
        assertTrue(row.isPresent());
        assertEquals("cancelled", row.orElseThrow().status());
    }

    @Test
    void manualRetryAllowedOnlyFromPendingOrFailed() {
        repository.insert(row("po-failed", "failed", NOW));
        repository.insert(row("po-running", "running", NOW));
        List<String> expected = List.of("pending", "failed");

        assertEquals(1, repository.scheduleManualRetry("po-failed", NOW, expected));
        assertEquals(0, repository.scheduleManualRetry("po-running", NOW, expected));
        assertEquals(0, repository.scheduleManualRetry("po-failed", NOW, List.of()));

        PendingOperationRow retried = repository.findById("po-failed").orElseThrow();
        assertEquals("pending", retried.status());
        assertEquals(1, retried.attempts());
        assertEquals(null, retried.lastError());
        assertEquals(NOW, retried.nextRetry());
    }

    @Test
    void releaseRunningMakesOperationsDueAgain() {
        repository.insert(row("po-1", "running", NOW));
        repository.insert(row("po-2", "pending", NOW));

        assertEquals(2, repository.countActive());
        assertEquals(1, repository.releaseRunning(NOW));

        assertEquals(2, repository.findDue(NOW).size());
        assertEquals("pending", repository.findById("po-1").orElseThrow().status());
    }

    @Test
    void schemaRejectsOutOfRangeAttemptsAndUnknownStatus() {
        assertThrows(Exception.class,
                () -> repository.insert(new PendingOperationRow("po-bad-attempts", "summarize",
                        "sess-1", "sess-1", NOW, 5, null, null, null, "pending")));
        assertThrows(Exception.class,
                () -> repository.insert(new PendingOperationRow("po-bad-status", "summarize",
                        "sess-1", "sess-1", NOW, 1, null, null, null, "unknown")));
        assertFalse(repository.findById("po-bad-attempts").isPresent());
    }

    @Test
    void failedSummaryIsRetriedAndCreatesExactlyOneSummary() {
        SessionRow session = sessionService.getOrCreateActive();
        rawPersistService.persistUser(session.sessionId(), "привет", NOW);
        when(summarizationService.summarize(any()))
                .thenThrow(new IllegalStateException("LLM недоступна"))
                .thenReturn(new SummaryContent("Саммари", List.of("Факт"), List.of(), List.of()));

        String id = pendingOperationsService.enqueue(
                PendingOperationType.SUMMARIZE, session.sessionId(), session.sessionId());

        TEST_CLOCK.instant = NOW.plusSeconds(60);
        assertEquals(1, pendingOperationsService.processDue());
        PendingOperationRow waiting = repository.findById(id).orElseThrow();
        assertEquals("pending", waiting.status());
        assertEquals(2, waiting.attempts());
        assertEquals(NOW.plusSeconds(360), waiting.nextRetry());
        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM summaries WHERE session_id = ?", Integer.class,
                session.sessionId()));

        TEST_CLOCK.instant = NOW.plusSeconds(400);
        assertEquals(1, pendingOperationsService.processDue());

        assertTrue(repository.findById(id).isEmpty(), "успешная операция удаляется из очереди");
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM summaries WHERE session_id = ?", Integer.class,
                session.sessionId()), "идемпотентность: саммари ровно одно");
        verify(summarizationService, times(2)).summarize(any());
    }

    private static PendingOperationRow row(String id, String status, Instant nextRetry) {
        return new PendingOperationRow(id, "summarize", "sess-1", "sess-1", NOW, 1,
                null, null, nextRetry, status);
    }
}
