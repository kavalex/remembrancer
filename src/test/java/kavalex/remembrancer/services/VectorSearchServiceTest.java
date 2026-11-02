package kavalex.remembrancer.services;

import kavalex.remembrancer.storage.EmbeddingRepository;
import kavalex.remembrancer.storage.EmbeddingRepository.EmbeddingNeighbour;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class VectorSearchServiceTest {

    @Mock
    private EmbeddingService embeddingService;

    @Mock
    private EmbeddingRepository embeddingRepository;

    @InjectMocks
    private VectorSearchService service;

    @Test
    void nearestSummaries_convertsDistanceToScore() {
        float[] vector = new float[768];
        when(embeddingService.embed("запрос")).thenReturn(vector);
        when(embeddingRepository.findNearest("summary", vector, 5)).thenReturn(List.of(
                new EmbeddingNeighbour("sum-1", 0.1),
                new EmbeddingNeighbour("sum-2", 0.9)));

        List<VectorSearchService.ScoredEmbedding> result = service.nearestSummaries("запрос", 5);

        assertThat(result).hasSize(2);
        assertThat(result.get(0).entityId()).isEqualTo("sum-1");
        assertThat(result.get(0).score()).isEqualTo(0.9, org.assertj.core.data.Offset.offset(1e-9));
        assertThat(result.get(1).score()).isEqualTo(0.1, org.assertj.core.data.Offset.offset(1e-9));
    }

    @Test
    void nearestSummaries_capsLimitAboveMaximum() {
        when(embeddingService.embed(any())).thenReturn(new float[768]);
        when(embeddingRepository.findNearest(eq("summary"), any(), eq(VectorSearchService.MAX_LIMIT)))
                .thenReturn(List.of());

        service.nearestSummaries("q", 500);

        verify(embeddingRepository)
                .findNearest("summary", new float[768], VectorSearchService.MAX_LIMIT);
    }

    @Test
    void nearestSummaries_capsLimitBelowMinimum() {
        when(embeddingService.embed(any())).thenReturn(new float[768]);
        when(embeddingRepository.findNearest(eq("summary"), any(), eq(1))).thenReturn(List.of());

        service.nearestSummaries("q", 0);

        verify(embeddingRepository).findNearest(eq("summary"), any(), eq(1));
    }

    @Test
    void nearestSummaries_embeddingFailure_propagates() {
        when(embeddingService.embed(any())).thenThrow(new IllegalStateException("model down"));

        assertThat(catchThrowable(() -> service.nearestSummaries("q", 5)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("model down");
    }

    @Test
    void nearestSummaries_emptyIndex_returnsEmptyList() {
        when(embeddingService.embed(any())).thenReturn(new float[768]);
        when(embeddingRepository.findNearest(eq("summary"), any(), anyInt())).thenReturn(List.of());

        assertThat(service.nearestSummaries("q", 5)).isEmpty();
    }
}
