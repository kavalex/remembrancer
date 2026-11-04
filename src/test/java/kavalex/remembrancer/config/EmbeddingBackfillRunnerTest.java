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
 * Юнит-тест шагов 04-04/05-02/05-08: {@link EmbeddingBackfillRunner} — тонкий делегат
 * без бизнес-логики (три вида индекса).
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
    void run_inconsistentKnowledge_backfillsKnowledge() {
        when(embeddingIndexService.verifyConsistency())
                .thenReturn(new EmbeddingIndexService.ConsistencyReport(0, 0, true));
        when(embeddingIndexService.verifyArtifacts())
                .thenReturn(new EmbeddingIndexService.ConsistencyReport(0, 0, true));
        when(embeddingIndexService.verifyKnowledge())
                .thenReturn(new EmbeddingIndexService.ConsistencyReport(4, 2, false))
                .thenReturn(new EmbeddingIndexService.ConsistencyReport(4, 4, true));

        runner.onApplicationReady();

        verify(embeddingIndexService).backfillKnowledge();
        verify(embeddingIndexService, org.mockito.Mockito.times(2)).verifyKnowledge();
    }

    @Test
    void run_failureIsSwallowedSoStartupProceeds() {
        when(embeddingIndexService.verifyConsistency())
                .thenThrow(new IllegalStateException("db down"));
        when(embeddingIndexService.verifyArtifacts())
                .thenThrow(new IllegalStateException("db down"));
        when(embeddingIndexService.verifyKnowledge())
                .thenThrow(new IllegalStateException("db down"));

        runner.onApplicationReady();
    }
}
