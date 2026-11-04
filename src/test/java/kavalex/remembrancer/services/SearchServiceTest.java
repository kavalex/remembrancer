package kavalex.remembrancer.services;

import kavalex.remembrancer.storage.ArtifactRepository;
import kavalex.remembrancer.storage.ArtifactRow;
import kavalex.remembrancer.storage.KnowledgeRepository;
import kavalex.remembrancer.storage.KnowledgeRow;
import kavalex.remembrancer.storage.SummaryRepository;
import kavalex.remembrancer.storage.SummaryRow;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SearchServiceTest {

    private static final Instant NOW = Instant.parse("2026-10-06T12:00:00Z");

    @Mock
    private SummaryRepository summaryRepository;

    @Mock
    private ArtifactRepository artifactRepository;

    @Mock
    private KnowledgeRepository knowledgeRepository;

    @Mock
    private VectorSearchService vectorSearchService;

    @InjectMocks
    private SearchService service;

    @Test
    void search_documentInBothChannels_getsSummedRrfScore() {
        when(summaryRepository.searchIds("q", SearchService.RRF_DEPTH))
                .thenReturn(List.of("sum-1"));
        when(vectorSearchService.nearestSummaries("q", SearchService.RRF_DEPTH))
                .thenReturn(List.of(new VectorSearchService.ScoredEmbedding("sum-1", 0.9)));
        when(vectorSearchService.nearestArtifacts("q", SearchService.RRF_DEPTH))
                .thenReturn(List.of());
        when(vectorSearchService.nearestKnowledge("q", SearchService.RRF_DEPTH))
                .thenReturn(List.of());
        stubSummaryRows(row("sum-1", null));

        List<SearchService.SearchHit> hits = service.search("q", 10);

        assertThat(hits).hasSize(1);
        assertThat(hits.get(0).score())
                .isEqualTo(2.0 / (SearchService.RRF_K + 1), org.assertj.core.data.Offset.offset(1e-12));
    }

    @Test
    void search_ftsOnlyHitIsPresent() {
        when(summaryRepository.searchIds("q", SearchService.RRF_DEPTH))
                .thenReturn(List.of("sum-fts"));
        when(vectorSearchService.nearestSummaries("q", SearchService.RRF_DEPTH))
                .thenReturn(List.of());
        when(vectorSearchService.nearestArtifacts("q", SearchService.RRF_DEPTH))
                .thenReturn(List.of());
        when(vectorSearchService.nearestKnowledge("q", SearchService.RRF_DEPTH))
                .thenReturn(List.of());
        stubSummaryRows(row("sum-fts", null));

        List<SearchService.SearchHit> hits = service.search("q", 10);

        assertThat(hits).extracting(SearchService.SearchHit::entityId).containsExactly("sum-fts");
        assertThat(hits.get(0).score())
                .isEqualTo(1.0 / (SearchService.RRF_K + 1), org.assertj.core.data.Offset.offset(1e-12));
    }

    @Test
    void search_vectorOnlyHitIsPresent() {
        when(summaryRepository.searchIds("q", SearchService.RRF_DEPTH)).thenReturn(List.of());
        when(vectorSearchService.nearestSummaries("q", SearchService.RRF_DEPTH))
                .thenReturn(List.of(new VectorSearchService.ScoredEmbedding("sum-vec", 0.5)));
        when(vectorSearchService.nearestArtifacts("q", SearchService.RRF_DEPTH))
                .thenReturn(List.of());
        when(vectorSearchService.nearestKnowledge("q", SearchService.RRF_DEPTH))
                .thenReturn(List.of());
        stubSummaryRows(row("sum-vec", null));

        assertThat(service.search("q", 10))
                .extracting(SearchService.SearchHit::entityId).containsExactly("sum-vec");
    }

    @Test
    void search_supersededRevisionIsExcluded() {
        when(summaryRepository.searchIds("q", SearchService.RRF_DEPTH))
                .thenReturn(List.of("sum-old", "sum-new"));
        when(vectorSearchService.nearestSummaries("q", SearchService.RRF_DEPTH)).thenReturn(List.of());
        when(vectorSearchService.nearestArtifacts("q", SearchService.RRF_DEPTH)).thenReturn(List.of());
        when(vectorSearchService.nearestKnowledge("q", SearchService.RRF_DEPTH)).thenReturn(List.of());
        stubSummaryRows(row("sum-old", "sum-new"), row("sum-new", null));

        assertThat(service.search("q", 10))
                .extracting(SearchService.SearchHit::entityId).containsExactly("sum-new");
    }

    @Test
    void search_respectsLimit() {
        when(summaryRepository.searchIds("q", SearchService.RRF_DEPTH))
                .thenReturn(List.of("a", "b", "c"));
        when(vectorSearchService.nearestSummaries("q", SearchService.RRF_DEPTH)).thenReturn(List.of());
        when(vectorSearchService.nearestArtifacts("q", SearchService.RRF_DEPTH)).thenReturn(List.of());
        when(vectorSearchService.nearestKnowledge("q", SearchService.RRF_DEPTH)).thenReturn(List.of());
        when(summaryRepository.findByIds(anyList())).thenAnswer(inv -> {
            List<String> ids = inv.getArgument(0);
            return ids.stream().map(id -> row(id, null)).toList();
        });

        assertThat(service.search("q", 2)).hasSize(2);
    }

    @Test
    void search_emptyChannels_returnsEmptyList() {
        when(summaryRepository.searchIds("q", SearchService.RRF_DEPTH)).thenReturn(List.of());
        when(vectorSearchService.nearestSummaries("q", SearchService.RRF_DEPTH)).thenReturn(List.of());
        when(vectorSearchService.nearestArtifacts("q", SearchService.RRF_DEPTH)).thenReturn(List.of());
        when(vectorSearchService.nearestKnowledge("q", SearchService.RRF_DEPTH)).thenReturn(List.of());

        assertThat(service.search("q", 10)).isEmpty();
    }

    @Test
    void search_ftsFailure_propagates() {
        when(summaryRepository.searchIds(anyString(), anyInt()))
                .thenThrow(new IllegalStateException("fts syntax error"));

        assertThat(catchThrowable(() -> service.search("q", 10)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("fts syntax error");
    }

    @Test
    void searchInTopic_excludesOtherTopics() {
        when(summaryRepository.findByTopic("payments", SearchService.RRF_DEPTH))
                .thenReturn(List.of(row("sum-in", null)));
        when(summaryRepository.searchIds("q", SearchService.RRF_DEPTH))
                .thenReturn(List.of("sum-in", "sum-out"));
        when(vectorSearchService.nearestSummaries("q", SearchService.RRF_DEPTH)).thenReturn(List.of());
        when(vectorSearchService.nearestArtifacts("q", SearchService.RRF_DEPTH)).thenReturn(List.of());
        when(vectorSearchService.nearestKnowledge("q", SearchService.RRF_DEPTH)).thenReturn(List.of());
        lenient().when(summaryRepository.findByIds(anyList())).thenReturn(List.of(row("sum-in", null)));

        List<SearchService.SearchHit> hits = service.searchInTopic("payments", "q", 10);

        assertThat(hits).extracting(SearchService.SearchHit::entityId).containsExactly("sum-in");
        verify(summaryRepository).findByIds(List.of("sum-in"));
    }

    @Test
    void searchInTopic_noTopicRows_returnsEmpty() {
        when(summaryRepository.findByTopic("empty", SearchService.RRF_DEPTH)).thenReturn(List.of());
        when(summaryRepository.searchIds("q", SearchService.RRF_DEPTH))
                .thenReturn(List.of("sum-1"));
        when(vectorSearchService.nearestSummaries("q", SearchService.RRF_DEPTH)).thenReturn(List.of());
        when(vectorSearchService.nearestArtifacts("q", SearchService.RRF_DEPTH)).thenReturn(List.of());
        when(vectorSearchService.nearestKnowledge("q", SearchService.RRF_DEPTH)).thenReturn(List.of());

        assertThat(service.searchInTopic("empty", "q", 10)).isEmpty();
    }

    @Test
    void search_hitCarriesSummaryMetadataAndMarker() {
        when(summaryRepository.searchIds("q", SearchService.RRF_DEPTH))
                .thenReturn(List.of("sum-1"));
        when(vectorSearchService.nearestSummaries(eq("q"), anyInt())).thenReturn(List.of());
        when(vectorSearchService.nearestArtifacts(eq("q"), anyInt())).thenReturn(List.of());
        when(vectorSearchService.nearestKnowledge(eq("q"), anyInt())).thenReturn(List.of());
        stubSummaryRows(row("sum-1", null));

        SearchService.SearchHit hit = service.search("q", 10).get(0);

        assertThat(hit.kind()).isEqualTo("summary");
        assertThat(hit.created()).isEqualTo(NOW);
        assertThat(hit.marker()).isEqualTo("📝");
        assertThat(hit.snippet()).isNotBlank();
        assertThat(hit.title()).isNotBlank();
    }


    @Test
    void search_artifactOnlyHitHasArtifactMarkerAndRrfScore() {
        when(summaryRepository.searchIds("q", SearchService.RRF_DEPTH)).thenReturn(List.of());
        when(vectorSearchService.nearestSummaries("q", SearchService.RRF_DEPTH)).thenReturn(List.of());
        when(vectorSearchService.nearestArtifacts("q", SearchService.RRF_DEPTH))
                .thenReturn(List.of(new VectorSearchService.ScoredEmbedding("ar-1", 0.87)));
        when(vectorSearchService.nearestKnowledge("q", SearchService.RRF_DEPTH))
                .thenReturn(List.of());
        when(artifactRepository.findByIds(List.of("ar-1")))
                .thenReturn(List.of(artifact("ar-1", null)));

        List<SearchService.SearchHit> hits = service.search("q", 10);

        assertThat(hits).hasSize(1);
        SearchService.SearchHit hit = hits.get(0);
        assertThat(hit.kind()).isEqualTo(SearchService.KIND_ARTIFACT);
        assertThat(hit.marker()).isEqualTo("📄");
        assertThat(hit.entityId()).isEqualTo("ar-1");
        assertThat(hit.created()).isEqualTo(NOW);
        assertThat(hit.snippet()).isNotBlank();
        assertThat(hit.score())
                .isEqualTo(1.0 / (SearchService.RRF_K + 1), org.assertj.core.data.Offset.offset(1e-12));
    }

    @Test
    void search_artifactScoreIgnoresCosineMagnitude() {
        when(summaryRepository.searchIds("q", SearchService.RRF_DEPTH)).thenReturn(List.of());
        when(vectorSearchService.nearestSummaries("q", SearchService.RRF_DEPTH)).thenReturn(List.of());
        when(vectorSearchService.nearestArtifacts("q", SearchService.RRF_DEPTH))
                .thenReturn(List.of(
                        new VectorSearchService.ScoredEmbedding("ar-hi", 0.99),
                        new VectorSearchService.ScoredEmbedding("ar-lo", 0.51)));
        when(vectorSearchService.nearestKnowledge("q", SearchService.RRF_DEPTH))
                .thenReturn(List.of());
        when(artifactRepository.findByIds(List.of("ar-hi", "ar-lo")))
                .thenReturn(List.of(artifact("ar-hi", null), artifact("ar-lo", null)));

        List<SearchService.SearchHit> hits = service.search("q", 10);

        assertThat(hits).extracting(SearchService.SearchHit::entityId)
                .containsExactly("ar-hi", "ar-lo");
        assertThat(hits.get(0).score())
                .isEqualTo(1.0 / (SearchService.RRF_K + 1), org.assertj.core.data.Offset.offset(1e-12));
        assertThat(hits.get(1).score())
                .isEqualTo(1.0 / (SearchService.RRF_K + 2), org.assertj.core.data.Offset.offset(1e-12));
    }

    @Test
    void search_equalScore_artifactLosesToSummary() {
        when(summaryRepository.searchIds("q", SearchService.RRF_DEPTH)).thenReturn(List.of());
        when(vectorSearchService.nearestSummaries("q", SearchService.RRF_DEPTH))
                .thenReturn(List.of(new VectorSearchService.ScoredEmbedding("sum-1", 0.8)));
        when(vectorSearchService.nearestArtifacts("q", SearchService.RRF_DEPTH))
                .thenReturn(List.of(new VectorSearchService.ScoredEmbedding("ar-1", 0.8)));
        when(vectorSearchService.nearestKnowledge("q", SearchService.RRF_DEPTH))
                .thenReturn(List.of());
        stubSummaryRows(row("sum-1", null));
        when(artifactRepository.findByIds(List.of("ar-1")))
                .thenReturn(List.of(artifact("ar-1", null)));

        List<SearchService.SearchHit> hits = service.search("q", 10);

        assertThat(hits).extracting(SearchService.SearchHit::kind)
                .containsExactly(SearchService.KIND_SUMMARY, SearchService.KIND_ARTIFACT);
    }

    @Test
    void search_deletedArtifactIsNotReturned() {
        when(summaryRepository.searchIds("q", SearchService.RRF_DEPTH)).thenReturn(List.of());
        when(vectorSearchService.nearestSummaries("q", SearchService.RRF_DEPTH)).thenReturn(List.of());
        when(vectorSearchService.nearestArtifacts("q", SearchService.RRF_DEPTH))
                .thenReturn(List.of(new VectorSearchService.ScoredEmbedding("ar-gone", 0.9)));
        when(vectorSearchService.nearestKnowledge("q", SearchService.RRF_DEPTH))
                .thenReturn(List.of());
        when(artifactRepository.findByIds(List.of("ar-gone"))).thenReturn(List.of());

        assertThat(service.search("q", 10)).isEmpty();
    }

    @Test
    void searchInTopic_filtersArtifactsByTopic() {
        when(summaryRepository.findByTopic("payments", SearchService.RRF_DEPTH)).thenReturn(List.of());
        when(summaryRepository.searchIds("q", SearchService.RRF_DEPTH)).thenReturn(List.of());
        when(vectorSearchService.nearestSummaries("q", SearchService.RRF_DEPTH)).thenReturn(List.of());
        when(vectorSearchService.nearestArtifacts("q", SearchService.RRF_DEPTH))
                .thenReturn(List.of(
                        new VectorSearchService.ScoredEmbedding("ar-in", 0.9),
                        new VectorSearchService.ScoredEmbedding("ar-out", 0.8)));
        when(vectorSearchService.nearestKnowledge("q", SearchService.RRF_DEPTH))
                .thenReturn(List.of());
        when(artifactRepository.findByIds(List.of("ar-in", "ar-out")))
                .thenReturn(List.of(artifact("ar-in", "payments"), artifact("ar-out", "home")));

        assertThat(service.searchInTopic("payments", "q", 10))
                .extracting(SearchService.SearchHit::entityId)
                .containsExactly("ar-in");
    }

    @Test
    void search_knowledgeOnlyHitHasKnowledgeMarkerAndRrfScore() {
        when(summaryRepository.searchIds("q", SearchService.RRF_DEPTH)).thenReturn(List.of());
        when(vectorSearchService.nearestSummaries("q", SearchService.RRF_DEPTH)).thenReturn(List.of());
        when(vectorSearchService.nearestArtifacts("q", SearchService.RRF_DEPTH)).thenReturn(List.of());
        when(vectorSearchService.nearestKnowledge("q", SearchService.RRF_DEPTH))
                .thenReturn(List.of(new VectorSearchService.ScoredEmbedding("kn-1", 0.93)));
        when(knowledgeRepository.findByIds(List.of("kn-1")))
                .thenReturn(List.of(knowledge("kn-1", "Глобально", "Проект собирается через Gradle")));

        List<SearchService.SearchHit> hits = service.search("q", 10);

        assertThat(hits).hasSize(1);
        SearchService.SearchHit hit = hits.get(0);
        assertThat(hit.kind()).isEqualTo(SearchService.KIND_KNOWLEDGE);
        assertThat(hit.marker()).isEqualTo("📚");
        assertThat(hit.entityId()).isEqualTo("kn-1");
        assertThat(hit.title()).isEqualTo("Глобально");
        assertThat(hit.snippet()).isEqualTo("Проект собирается через Gradle");
        assertThat(hit.score())
                .isEqualTo(1.0 / (SearchService.RRF_K + 1), org.assertj.core.data.Offset.offset(1e-12));
    }

    @Test
    void search_knowledgeScoreIgnoresCosineMagnitude() {
        when(summaryRepository.searchIds("q", SearchService.RRF_DEPTH)).thenReturn(List.of());
        when(vectorSearchService.nearestSummaries("q", SearchService.RRF_DEPTH)).thenReturn(List.of());
        when(vectorSearchService.nearestArtifacts("q", SearchService.RRF_DEPTH)).thenReturn(List.of());
        when(vectorSearchService.nearestKnowledge("q", SearchService.RRF_DEPTH))
                .thenReturn(List.of(
                        new VectorSearchService.ScoredEmbedding("kn-hi", 0.99),
                        new VectorSearchService.ScoredEmbedding("kn-lo", 0.55)));
        when(knowledgeRepository.findByIds(List.of("kn-hi", "kn-lo")))
                .thenReturn(List.of(knowledge("kn-hi", "Первое", "текст"), knowledge("kn-lo", "Второе", "текст")));

        List<SearchService.SearchHit> hits = service.search("q", 10);

        assertThat(hits.get(0).score())
                .isEqualTo(1.0 / (SearchService.RRF_K + 1), org.assertj.core.data.Offset.offset(1e-12));
        assertThat(hits.get(1).score())
                .isEqualTo(1.0 / (SearchService.RRF_K + 2), org.assertj.core.data.Offset.offset(1e-12));
    }

    @Test
    void search_equalScore_knowledgeBeatsSummaryAndArtifact() {
        when(summaryRepository.searchIds("q", SearchService.RRF_DEPTH)).thenReturn(List.of());
        when(vectorSearchService.nearestSummaries("q", SearchService.RRF_DEPTH))
                .thenReturn(List.of(new VectorSearchService.ScoredEmbedding("sum-1", 0.7)));
        when(vectorSearchService.nearestArtifacts("q", SearchService.RRF_DEPTH))
                .thenReturn(List.of(new VectorSearchService.ScoredEmbedding("ar-1", 0.7)));
        when(vectorSearchService.nearestKnowledge("q", SearchService.RRF_DEPTH))
                .thenReturn(List.of(new VectorSearchService.ScoredEmbedding("kn-1", 0.7)));
        stubSummaryRows(row("sum-1", null));
        when(artifactRepository.findByIds(List.of("ar-1")))
                .thenReturn(List.of(artifact("ar-1", null)));
        when(knowledgeRepository.findByIds(List.of("kn-1")))
                .thenReturn(List.of(knowledge("kn-1", "Знание", "текст")));

        List<SearchService.SearchHit> hits = service.search("q", 10);

        assertThat(hits).extracting(SearchService.SearchHit::kind)
                .containsExactly(SearchService.KIND_KNOWLEDGE, SearchService.KIND_SUMMARY,
                        SearchService.KIND_ARTIFACT);
    }

    @Test
    void search_skeletonKnowledgeSnippetFallsBackToDisplayName() {
        when(summaryRepository.searchIds("q", SearchService.RRF_DEPTH)).thenReturn(List.of());
        when(vectorSearchService.nearestSummaries("q", SearchService.RRF_DEPTH)).thenReturn(List.of());
        when(vectorSearchService.nearestArtifacts("q", SearchService.RRF_DEPTH)).thenReturn(List.of());
        when(vectorSearchService.nearestKnowledge("q", SearchService.RRF_DEPTH))
                .thenReturn(List.of(new VectorSearchService.ScoredEmbedding("kn-skeleton", 0.8)));
        when(knowledgeRepository.findByIds(List.of("kn-skeleton")))
                .thenReturn(List.of(knowledge("kn-skeleton", "Новое знание", "")));

        List<SearchService.SearchHit> hits = service.search("q", 10);

        assertThat(hits).hasSize(1);
        assertThat(hits.get(0).snippet()).isEqualTo("Новое знание");
    }

    @Test
    void search_deletedKnowledgeIsNotReturned() {
        when(summaryRepository.searchIds("q", SearchService.RRF_DEPTH)).thenReturn(List.of());
        when(vectorSearchService.nearestSummaries("q", SearchService.RRF_DEPTH)).thenReturn(List.of());
        when(vectorSearchService.nearestArtifacts("q", SearchService.RRF_DEPTH)).thenReturn(List.of());
        when(vectorSearchService.nearestKnowledge("q", SearchService.RRF_DEPTH))
                .thenReturn(List.of(new VectorSearchService.ScoredEmbedding("kn-gone", 0.9)));
        when(knowledgeRepository.findByIds(List.of("kn-gone"))).thenReturn(List.of());

        assertThat(service.search("q", 10)).isEmpty();
    }

    @Test
    void searchInTopic_filtersKnowledgeByScope() {
        when(summaryRepository.findByTopic("payments", SearchService.RRF_DEPTH)).thenReturn(List.of());
        when(summaryRepository.searchIds("q", SearchService.RRF_DEPTH)).thenReturn(List.of());
        when(vectorSearchService.nearestSummaries("q", SearchService.RRF_DEPTH)).thenReturn(List.of());
        when(vectorSearchService.nearestArtifacts("q", SearchService.RRF_DEPTH)).thenReturn(List.of());
        when(vectorSearchService.nearestKnowledge("q", SearchService.RRF_DEPTH))
                .thenReturn(List.of(
                        new VectorSearchService.ScoredEmbedding("kn-in", 0.9),
                        new VectorSearchService.ScoredEmbedding("kn-out", 0.8)));
        when(knowledgeRepository.findByIds(List.of("kn-in", "kn-out")))
                .thenReturn(List.of(knowledge("kn-in", "В теме", "текст", "payments"),
                        knowledge("kn-out", "Глобально", "текст", "global")));

        assertThat(service.searchInTopic("payments", "q", 10))
                .extracting(SearchService.SearchHit::entityId)
                .containsExactly("kn-in");
    }

    private static KnowledgeRow knowledge(String knowledgeId, String displayName, String content) {
        return knowledge(knowledgeId, displayName, content, KnowledgeRow.SCOPE_GLOBAL);
    }

    private static KnowledgeRow knowledge(String knowledgeId, String displayName, String content,
                                          String scope) {
        return new KnowledgeRow(knowledgeId, "general", scope, displayName, "slug-" + knowledgeId,
                content, "1", null, NOW, NOW.plusSeconds(86_400), null, null, false, "user");
    }

    private static ArtifactRow artifact(String artifactId, String topicId) {
        return new ArtifactRow(artifactId, topicId, ArtifactRow.TYPE_NOTE,
                "Заголовок " + artifactId, "Содержимое артефакта " + artifactId,
                ArtifactRow.SOURCE_DIALOG, null, NOW, NOW);
    }

    @Test
    void search_summariesAreLoadedInOneBatchQuery() {
        when(summaryRepository.searchIds("q", SearchService.RRF_DEPTH))
                .thenReturn(List.of("sum-a", "sum-b"));
        when(vectorSearchService.nearestSummaries("q", SearchService.RRF_DEPTH)).thenReturn(List.of());
        when(vectorSearchService.nearestArtifacts("q", SearchService.RRF_DEPTH)).thenReturn(List.of());
        when(vectorSearchService.nearestKnowledge("q", SearchService.RRF_DEPTH)).thenReturn(List.of());
        stubSummaryRows(row("sum-a", null), row("sum-b", null));

        service.search("q", 10);

        verify(summaryRepository, times(1)).findByIds(anyList());
        verify(summaryRepository, never()).findById(anyString());
    }

    @Test
    void search_missingSummaryRow_isSkipped() {
        when(summaryRepository.searchIds("q", SearchService.RRF_DEPTH))
                .thenReturn(List.of("sum-gone"));
        when(vectorSearchService.nearestSummaries("q", SearchService.RRF_DEPTH)).thenReturn(List.of());
        when(vectorSearchService.nearestArtifacts("q", SearchService.RRF_DEPTH)).thenReturn(List.of());
        when(vectorSearchService.nearestKnowledge("q", SearchService.RRF_DEPTH)).thenReturn(List.of());
        when(summaryRepository.findByIds(anyList())).thenReturn(List.of());

        assertThat(service.search("q", 10)).isEmpty();
    }

    private void stubSummaryRows(SummaryRow... rows) {
        when(summaryRepository.findByIds(anyList())).thenReturn(List.of(rows));
    }

    private static SummaryRow row(String summaryId, String supersededBy) {
        return new SummaryRow(summaryId, "s-1", null, "L1", "saved", 1,
                "hash-" + summaryId, NOW, "qwen2.5:7b-instruct",
                "Очень длинное содержимое саммари " + summaryId,
                null, null, supersededBy, null, null, null);
    }
}
