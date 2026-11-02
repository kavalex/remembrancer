package kavalex.remembrancer.config;

import kavalex.remembrancer.services.EmbeddingIndexService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Юнит-тест шага 04-04: {@link EmbeddingBackfillRunner} — тонкий делегат без бизнес-логики.
 *
 * <p>С шага 04-audit-fixup/01 точка входа — {@code @EventListener(ApplicationReadyEvent)},
 * а не {@code ApplicationRunner}: порядок раннеров не гарантировал, что миграции уже применены.
 */
@ExtendWith(MockitoExtension.class)
class EmbeddingBackfillRunnerTest {

    @Mock
    private EmbeddingIndexService embeddingIndexService;

    @InjectMocks
    private EmbeddingBackfillRunner runner;

    @Test
    void run_consistentIndex_doesNotBackfill() {
        when(embeddingIndexService.verifyConsistency())
                .thenReturn(new EmbeddingIndexService.ConsistencyReport(3, 3, true));

        runner.onApplicationReady();

        verify(embeddingIndexService).verifyConsistency();
        verify(embeddingIndexService, org.mockito.Mockito.never()).backfill();
    }

    @Test
    void run_inconsistentIndex_backfillsAndRechecks() {
        when(embeddingIndexService.verifyConsistency())
                .thenReturn(new EmbeddingIndexService.ConsistencyReport(3, 2, false))
                .thenReturn(new EmbeddingIndexService.ConsistencyReport(3, 3, true));

        runner.onApplicationReady();

        verify(embeddingIndexService, org.mockito.Mockito.times(2)).verifyConsistency();
        verify(embeddingIndexService).backfill();
    }

    @Test
    void run_failureIsSwallowedSoStartupProceeds() {
        when(embeddingIndexService.verifyConsistency())
                .thenThrow(new IllegalStateException("db down"));

        runner.onApplicationReady();
    }
}
