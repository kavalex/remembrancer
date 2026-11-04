package kavalex.remembrancer.core;

import kavalex.remembrancer.llm.DialogToolProvider;
import kavalex.remembrancer.services.ArtifactService;
import kavalex.remembrancer.services.ArtifactService.ArtifactDetail;
import kavalex.remembrancer.services.ArtifactService.ArtifactRef;
import kavalex.remembrancer.services.KnowledgeCategory;
import kavalex.remembrancer.services.KnowledgeService;
import kavalex.remembrancer.services.KnowledgeService.KnowledgeDetail;
import kavalex.remembrancer.services.KnowledgeService.KnowledgeRef;
import kavalex.remembrancer.services.ProfileService;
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
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.dao.EmptyResultDataAccessException;

import java.lang.reflect.Method;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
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

    @Mock
    private KnowledgeService knowledgeService;

    @Mock
    private ProfileService profileService;

    private RetrievalService retrievalService;

    @BeforeEach
    void setUp() {
        retrievalService = new RetrievalService(
                summaryService, searchService, artifactService, knowledgeService, profileService);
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

    // --- знания и профиль (шаг 05-05) ---

    @Test
    void listKnowledge_nullCategoryUsesCatalogWithDefaultLimit() {
        when(knowledgeService.catalog(10)).thenReturn(List.of());

        retrievalService.listKnowledge(null, null);

        verify(knowledgeService).catalog(10);
    }

    @Test
    void listKnowledge_blankCategoryFallsBackToFullCatalog() {
        when(knowledgeService.catalog(10)).thenReturn(List.of());

        retrievalService.listKnowledge("   ", null);

        verify(knowledgeService).catalog(10);
    }

    @Test
    void listKnowledge_categoryFilterIsCaseInsensitive() {
        when(knowledgeService.catalog(KnowledgeCategory.SELF, 10)).thenReturn(List.of());

        retrievalService.listKnowledge("SELF", null);

        verify(knowledgeService).catalog(KnowledgeCategory.SELF, 10);
    }

    @Test
    void listKnowledge_unknownCategoryThrows() {
        assertThrows(IllegalArgumentException.class,
                () -> retrievalService.listKnowledge("unknown", 5));
    }

    @Test
    void listKnowledge_excessiveLimitClampedTo50() {
        when(knowledgeService.catalog(50)).thenReturn(List.of());

        retrievalService.listKnowledge(null, 1000);

        verify(knowledgeService).catalog(50);
    }

    @Test
    void listKnowledge_zeroLimitUsesDefault() {
        when(knowledgeService.catalog(10)).thenReturn(List.of());

        retrievalService.listKnowledge(null, 0);

        verify(knowledgeService).catalog(10);
    }

    @Test
    void listKnowledge_returnsServiceRefs() {
        KnowledgeRef ref = new KnowledgeRef("kn-1", KnowledgeCategory.SELF, "global", "Кто я",
                Instant.parse("2027-01-01T00:00:00Z"), true);
        when(knowledgeService.catalog(10)).thenReturn(List.of(ref));

        List<KnowledgeRef> refs = retrievalService.listKnowledge(null, null);

        assertEquals(1, refs.size());
        assertEquals("kn-1", refs.get(0).knowledgeId());
        assertEquals(KnowledgeCategory.SELF, refs.get(0).category());
    }

    @Test
    void readKnowledge_existingIdReturnsDetail() {
        KnowledgeDetail detail = new KnowledgeDetail("kn-1", KnowledgeCategory.REPO, "global",
                "Репозиторий", "текст", Instant.parse("2026-01-01T00:00:00Z"),
                Instant.parse("2027-01-01T00:00:00Z"), false);
        when(knowledgeService.findDetail("kn-1")).thenReturn(Optional.of(detail));

        KnowledgeDetail result = retrievalService.readKnowledge("kn-1");

        assertNotNull(result);
        assertEquals("текст", result.content());
        assertEquals(KnowledgeCategory.REPO, result.category());
    }

    @Test
    void readKnowledge_missingIdReturnsNull() {
        when(knowledgeService.findDetail("kn-missing")).thenReturn(Optional.empty());

        assertNull(retrievalService.readKnowledge("kn-missing"));
    }

    @Test
    void getProfile_returnsContent() {
        when(profileService.profileContent()).thenReturn(Optional.of("## Интересы"));

        assertEquals("## Интересы", retrievalService.getProfile());
    }

    @Test
    void getProfile_missingReturnsNull() {
        when(profileService.profileContent()).thenReturn(Optional.empty());

        assertNull(retrievalService.getProfile());
    }

    @Test
    void promoteToKnowledge_successReturnsKnowledgeId() {
        when(knowledgeService.promoteFromArtifact("ar-1", KnowledgeCategory.SELF, "Моя роль"))
                .thenReturn("kn-1");

        assertEquals("kn-1", retrievalService.promoteToKnowledge("ar-1", "self", "Моя роль"));
    }

    @Test
    void promoteToKnowledge_nullDisplayNamePassedThrough() {
        when(knowledgeService.promoteFromArtifact("ar-1", KnowledgeCategory.GENERAL, null))
                .thenReturn("kn-2");

        assertEquals("kn-2", retrievalService.promoteToKnowledge("ar-1", "general", null));
    }

    @Test
    void promoteToKnowledge_missingArtifactReturnsErrorString() {
        when(knowledgeService.promoteFromArtifact("ar-missing", KnowledgeCategory.GENERAL, null))
                .thenThrow(new EmptyResultDataAccessException(1));

        String result = retrievalService.promoteToKnowledge("ar-missing", "general", null);

        assertEquals("artifact not found: ar-missing", result);
    }

    @Test
    void promoteToKnowledge_unknownCategoryReturnsErrorString() {
        String result = retrievalService.promoteToKnowledge("ar-1", "nope", null);

        assertTrue(result.startsWith("unknown category: nope"));
        verify(knowledgeService, never()).promoteFromArtifact(anyString(), any(), any());
    }

    @Test
    void noToolMethodReturnsOptional() {
        List<Method> tools = Arrays.stream(RetrievalService.class.getDeclaredMethods())
                .filter(method -> method.isAnnotationPresent(Tool.class))
                .toList();

        assertEquals(11, tools.size(), "ожидалось 11 @Tool-методов");
        for (Method tool : tools) {
            assertTrue(!Optional.class.equals(tool.getReturnType()),
                    "@Tool-метод не должен возвращать Optional: " + tool.getName());
        }
    }
}
