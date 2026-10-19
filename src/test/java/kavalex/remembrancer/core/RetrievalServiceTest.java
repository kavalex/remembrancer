package kavalex.remembrancer.core;

import kavalex.remembrancer.llm.DialogToolProvider;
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
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

/**
 * Юнит-тесты {@link RetrievalService} (шаг 02-06).
 *
 * <p>Проверяется корректная трансляция {@code @Tool}-параметров
 * (limit → {@link SummaryService#recentSummaries(int)}), и read-only
 * семантика {@code readSummary} (отсутствующий id → {@code null}).
 */
@ExtendWith(MockitoExtension.class)
class RetrievalServiceTest {

    @Mock
    private SummaryService summaryService;

    private RetrievalService retrievalService;

    @BeforeEach
    void setUp() {
        retrievalService = new RetrievalService(summaryService);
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
}
