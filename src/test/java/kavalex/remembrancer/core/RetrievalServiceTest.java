package kavalex.remembrancer.core;

import kavalex.remembrancer.llm.DialogToolProvider;
import kavalex.remembrancer.services.ArtifactService;
import kavalex.remembrancer.services.ArtifactService.ArtifactDetail;
import kavalex.remembrancer.services.ArtifactService.ArtifactRef;
import kavalex.remembrancer.services.SearchService;
import kavalex.remembrancer.services.SearchService.SearchHit;
import kavalex.remembrancer.services.SummaryDetail;
import kavalex.remembrancer.services.SummaryRef;
import kavalex.remembrancer.services.SummaryService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Юнит-тесты {@link RetrievalService} (шаги 02-06, 04-05).
 *
 * <p>Проверяется корректная трансляция {@code @Tool}-параметров
 * (limit → {@link SummaryService#recentSummaries(int)}), read-only семантика
 * {@code readSummary} (отсутствующий id → {@code null}) и клампинг лимита
 * у {@code searchMemory}/{@code searchTopicMemory}.
 */
@ExtendWith(MockitoExtension.class)
class RetrievalServiceTest {

    @Mock
    private SummaryService summaryService;

    @Mock
    private SearchService searchService;

    @Mock
    private ArtifactService artifactService;

    private RetrievalService retrievalService;

    @BeforeEach
    void setUp() {
        retrievalService = new RetrievalService(summaryService, searchService, artifactService);
    }

    @Test
    void implementsDialogToolProvider() {
        assertInstanceOf(DialogToolProvider.class, retrievalService);
    }

    @Test
    void listSummaries_nullLimitUsesDefault() {
        when(summaryService.recentSummaries(10)).thenReturn(List.of());
        List<SummaryRef> refs = retrievalService.listSummaries(null);
        assertNotNull(refs);
        assertEquals(0, refs.size());
    }

    @Test
    void listSummaries_zeroLimitUsesDefault() {
        when(summaryService.recentSummaries(10)).thenReturn(List.of());
        List<SummaryRef> refs = retrievalService.listSummaries(0);
        assertEquals(0, refs.size());
    }

    @Test
    void listSummaries_negativeLimitUsesDefault() {
        when(summaryService.recentSummaries(10)).thenReturn(List.of());
        List<SummaryRef> refs = retrievalService.listSummaries(-5);
        assertEquals(0, refs.size());
    }

    @Test
    void listSummaries_excessiveLimitClampedToMax() {
        when(summaryService.recentSummaries(50)).thenReturn(List.of());
        List<SummaryRef> refs = retrievalService.listSummaries(100);
        assertEquals(0, refs.size());
    }

    @Test
    void listSummaries_validLimitPassesThrough() {
        SummaryRef ref = new SummaryRef("aaaa0001", Instant.parse("2025-01-01T00:00:00Z"), "snippet");
        when(summaryService.recentSummaries(7)).thenReturn(List.of(ref));
        List<SummaryRef> refs = retrievalService.listSummaries(7);
        assertEquals(1, refs.size());
        assertEquals("aaaa0001", refs.get(0).summaryId());
    }

    @Test
    void readSummary_existingIdReturnsDetail() {
        SummaryDetail detail = new SummaryDetail(
                "aaaa0001", Instant.parse("2025-01-01T00:00:00Z"),
                "L1", "saved", 1, "## Суть\n\nТекст");
        when(summaryService.findDetail(eq("aaaa0001"))).thenReturn(Optional.of(detail));

        SummaryDetail result = retrievalService.readSummary("aaaa0001");

        assertNotNull(result);
        assertEquals("aaaa0001", result.summaryId());
        assertEquals("L1", result.level());
        assertEquals("## Суть\n\nТекст", result.content());
    }

    @Test
    void readSummary_missingIdReturnsNull() {
        when(summaryService.findDetail(eq("missing"))).thenReturn(Optional.empty());

        SummaryDetail result = retrievalService.readSummary("missing");

        assertNull(result);
    }

    @Test
    void searchMemory_nullLimitUsesDefault() {
        when(searchService.search("командировка", 5)).thenReturn(List.of());

        assertNotNull(retrievalService.searchMemory("командировка", null));
        verify(searchService).search("командировка", 5);
    }

    @Test
    void searchMemory_excessiveLimitClampedTo20() {
        when(searchService.search("q", 20)).thenReturn(List.of());

        retrievalService.searchMemory("q", 500);

        verify(searchService).search("q", 20);
    }

    @Test
    void searchMemory_zeroLimitUsesDefault() {
        when(searchService.search("q", 5)).thenReturn(List.of());

        retrievalService.searchMemory("q", 0);

        verify(searchService).search("q", 5);
    }

    @Test
    void searchMemory_returnsHitsFromService() {
        SearchHit hit = new SearchHit("summary", "sum-1", "Заголовок", "сниппет",
                Instant.parse("2026-01-01T00:00:00Z"), 0.5);
        when(searchService.search(eq("q"), anyInt())).thenReturn(List.of(hit));

        List<SearchHit> hits = retrievalService.searchMemory("q", 3);

        assertEquals(1, hits.size());
        assertEquals("sum-1", hits.get(0).entityId());
    }

    @Test
    void searchTopicMemory_delegatesWithTopicIdAndClampedLimit() {
        when(searchService.searchInTopic("payments", "оплата", 20)).thenReturn(List.of());

        retrievalService.searchTopicMemory("payments", "оплата", 100);

        verify(searchService).searchInTopic("payments", "оплата", 20);
    }

    @Test
    void searchMemory_failurePropagates() {
        when(searchService.search(eq("q"), anyInt()))
                .thenThrow(new IllegalStateException("fts error"));

        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
                () -> retrievalService.searchMemory("q", 5));
    }

    // --- артефакты (шаг 05-01, FR-A-01..06) ---

    @Test
    void saveArtifact_returnsIdFromService() {
        when(artifactService.save("Заголовок", "текст", "note", "payments")).thenReturn("ar-abc");

        String artifactId = retrievalService.saveArtifact("Заголовок", "текст", "note", "payments");

        assertEquals("ar-abc", artifactId);
        verify(artifactService).save("Заголовок", "текст", "note", "payments");
    }

    @Test
    void saveArtifact_passesNullTypeThrough() {
        when(artifactService.save("T", "C", null, null)).thenReturn("ar-1");

        retrievalService.saveArtifact("T", "C", null, null);

        verify(artifactService).save("T", "C", null, null);
    }

    @Test
    void listArtifacts_nullTopicIdUsesRecentWithDefaultLimit() {
        ArtifactRef ref = new ArtifactRef("ar-1", "Заголовок", "note",
                Instant.parse("2026-01-01T00:00:00Z"));
        when(artifactService.recent(10)).thenReturn(List.of(ref));

        List<ArtifactRef> refs = retrievalService.listArtifacts(null, null);

        assertEquals(1, refs.size());
        assertEquals("ar-1", refs.get(0).artifactId());
        verify(artifactService).recent(10);
    }

    @Test
    void listArtifacts_topicIdUsesByTopic() {
        when(artifactService.byTopic("payments", 10)).thenReturn(List.of());

        retrievalService.listArtifacts(null, "payments");

        verify(artifactService).byTopic("payments", 10);
    }

    @Test
    void listArtifacts_blankTopicIdFallsBackToRecent() {
        when(artifactService.recent(10)).thenReturn(List.of());

        retrievalService.listArtifacts(null, "   ");

        verify(artifactService).recent(10);
    }

    @Test
    void listArtifacts_excessiveLimitClampedTo50() {
        when(artifactService.recent(50)).thenReturn(List.of());

        retrievalService.listArtifacts(1000, null);

        verify(artifactService).recent(50);
    }

    @Test
    void listArtifacts_zeroLimitUsesDefault() {
        when(artifactService.recent(10)).thenReturn(List.of());

        retrievalService.listArtifacts(0, null);

        verify(artifactService).recent(10);
    }

    @Test
    void readArtifact_existingIdReturnsDetail() {
        ArtifactDetail detail = new ArtifactDetail("ar-1", "payments", "note", "T", "C",
                Instant.parse("2026-01-01T00:00:00Z"), Instant.parse("2026-01-02T00:00:00Z"));
        when(artifactService.findDetail("ar-1")).thenReturn(Optional.of(detail));

        ArtifactDetail result = retrievalService.readArtifact("ar-1");

        assertNotNull(result);
        assertEquals("ar-1", result.artifactId());
        assertEquals("C", result.content());
    }

    @Test
    void readArtifact_missingIdReturnsNull() {
        when(artifactService.findDetail("ar-missing")).thenReturn(Optional.empty());

        assertNull(retrievalService.readArtifact("ar-missing"));
    }
}
