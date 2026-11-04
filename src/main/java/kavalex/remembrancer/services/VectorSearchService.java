package kavalex.remembrancer.services;

import kavalex.remembrancer.storage.EmbeddingRepository;
import kavalex.remembrancer.storage.EmbeddingRepository.EmbeddingNeighbour;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * Векторный поиск по памяти (шаги 04-04, 05-02, 05-08; FR-SR-05).
 *
 * <p>Модель хранит <b>расстояние</b> ({@code vec0 distance_metric=cosine}: {@code 0} — совпадают,
 * {@code 2} — противоположны), а слой хранения не знает семантики ранжирования. Приведение
 * к similarity {@code score = 1 - distance} выполняется здесь; диапазон {@code [-1, 1]}.
 *
 * <p>Ошибки эмбеддинга и {@code vec0} пробрасываются (D-FAIL-FAST), без fallback.
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class VectorSearchService {

    /** Верхняя граница выдачи — согласована с {@code JdbcEmbeddingRepository.MAX_LIMIT}. */
    static final int MAX_LIMIT = 100;

    private final EmbeddingService embeddingService;
    private final EmbeddingRepository embeddingRepository;

    /**
     * Ближайшие саммари к тексту запроса.
     *
     * @param query текст запроса
     * @param limit число результатов (приводится к {@code [1, 100]})
     * @return результаты по убыванию {@code score}
     */
    public List<ScoredEmbedding> nearestSummaries(String query, int limit) {
        return nearest(EmbeddingService.SUMMARY_SCOPE, query, limit);
    }

    /**
     * Ближайшие артефакты к тексту запроса (шаг 05-02).
     *
     * @param query текст запроса
     * @param limit число результатов (приводится к {@code [1, 100]})
     * @return результаты по убыванию {@code score}
     */
    public List<ScoredEmbedding> nearestArtifacts(String query, int limit) {
        return nearest(EmbeddingService.ARTIFACT_SCOPE, query, limit);
    }

    /**
     * Ближайшие знания к тексту запроса (шаг 05-08, FR-K-08).
     *
     * @param query текст запроса
     * @param limit число результатов (приводится к {@code [1, 100]})
     * @return результаты по убыванию {@code score}
     */
    public List<ScoredEmbedding> nearestKnowledge(String query, int limit) {
        return nearest(EmbeddingService.KNOWLEDGE_SCOPE, query, limit);
    }

    private List<ScoredEmbedding> nearest(String scope, String query, int limit) {
        int capped = Math.max(1, Math.min(limit, MAX_LIMIT));
        float[] vector = embeddingService.embed(query);
        List<EmbeddingNeighbour> neighbours =
                embeddingRepository.findNearest(scope, vector, capped);
        List<ScoredEmbedding> scored = neighbours.stream()
                .map(n -> new ScoredEmbedding(n.entityId(), 1.0 - n.distance()))
                .toList();
        log.debug("Векторный поиск ({}): {} результатов (limit={})", scope, scored.size(), capped);
        return scored;
    }

    /**
     * Результат векторного поиска с similarity-score.
     *
     * @param entityId идентификатор сущности (саммари, артефакт, знание)
     * @param score    косинусная близость {@code [-1, 1]}, больше — ближе
     */
    public record ScoredEmbedding(String entityId, double score) {
    }
}
