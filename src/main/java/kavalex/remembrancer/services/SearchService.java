package kavalex.remembrancer.services;

import kavalex.remembrancer.storage.ArtifactRepository;
import kavalex.remembrancer.storage.ArtifactRow;
import kavalex.remembrancer.storage.KnowledgeRepository;
import kavalex.remembrancer.storage.KnowledgeRow;
import kavalex.remembrancer.storage.SummaryRepository;
import kavalex.remembrancer.storage.SummaryRow;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Гибридный поиск по памяти: FTS5 + вектор через Reciprocal Rank Fusion
 * (шаги 04-05, 05-02 и 05-08; FR-SR-01..06, WF-9, I-19).
 *
 * <p>RRF не требует нормировки скоров каналов: bm25 неограничен сверху, cosine — в
 * {@code [-1, 1]}. Итоговый score — сумма {@code 1 / (k + rank)} по каналам, где
 * {@code k = 60} (Cormack et al.).
 *
 * <p><b>Score всегда RRF.</b> Косинусная близость артефакта используется только для порядка
 * внутри векторного канала и <em>не</em> попадает в итоговый score: RRF-вклад лежит в
 * {@code [0.016, 0.033]}, cosine — в {@code [0.5, 0.9]}, поэтому прямая сумма сделала бы
 * артефакты всегда выше саммари и сделала бы I-19 недостижимым (D-D5, шаг 05-02 §5).
 *
 * <p>Каналы вызываются независимо; ошибка любого из них пробрасывается
 * (D-FAIL-FAST, без тихого {@code LIKE}-фолбэка).
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class SearchService {

    /** Постоянная сглаживания RRF (Cormack et al.). */
    static final int RRF_K = 60;

    /** Глубина каждого канала: сколько кандидатов берём до слияния. */
    static final int RRF_DEPTH = 50;

    /** Вид сущности «саммари». */
    static final String KIND_SUMMARY = "summary";

    /** Вид сущности «артефакт» (шаг 05-02). */
    static final String KIND_ARTIFACT = "artifact";

    /** Вид сущности «знание» (шаг 05-08). */
    static final String KIND_KNOWLEDGE = "knowledge";

    /** Приоритет видов при равном score (I-19). */
    private static final List<String> KIND_PRIORITY = List.of("knowledge", "summary", "artifact");

    /** Длина заголовка результата. */
    private static final int TITLE_LENGTH = 80;

    private final SummaryRepository summaryRepository;
    private final ArtifactRepository artifactRepository;
    private final KnowledgeRepository knowledgeRepository;
    private final VectorSearchService vectorSearchService;

    /**
     * Поиск по всей памяти.
     *
     * @param query текст запроса
     * @param limit число результатов
     */
    public List<SearchHit> search(String query, int limit) {
        return rank(query, null, null, limit);
    }

    /**
     * Поиск в рамках одной темы (FR-SR-02: scope «в теме»).
     *
     * @param topicId идентификатор темы
     * @param query   текст запроса
     * @param limit   число результатов
     */
    public List<SearchHit> searchInTopic(String topicId, String query, int limit) {
        Set<String> summaryIds = new LinkedHashSet<>();
        summaryRepository.findByTopic(topicId, RRF_DEPTH)
                .forEach(row -> summaryIds.add(row.summaryId()));
        return rank(query, summaryIds, topicId, limit);
    }

    private List<SearchHit> rank(String query, Set<String> allowedSummaryIds,
                                 String topicFilter, int limit) {
        List<String> ftsIds = summaryRepository.searchIds(query, RRF_DEPTH);
        List<VectorSearchService.ScoredEmbedding> vectorHits =
                vectorSearchService.nearestSummaries(query, RRF_DEPTH);
        List<VectorSearchService.ScoredEmbedding> artifactHits =
                vectorSearchService.nearestArtifacts(query, RRF_DEPTH);
        List<VectorSearchService.ScoredEmbedding> knowledgeHits =
                vectorSearchService.nearestKnowledge(query, RRF_DEPTH);

        Map<String, Double> summaryScores = new HashMap<>();
        for (int i = 0; i < ftsIds.size(); i++) {
            summaryScores.merge(ftsIds.get(i), rrfContribution(i), Double::sum);
        }
        for (int i = 0; i < vectorHits.size(); i++) {
            summaryScores.merge(vectorHits.get(i).entityId(), rrfContribution(i), Double::sum);
        }

        // Фильтр по разрешённым саммари применяется здесь один раз: ниже цикл по тем же
        // ключам уже не проверяет принадлежность повторно (05-audit-30).
        List<String> summaryIds = allowedSummaryIds == null
                ? List.copyOf(summaryScores.keySet())
                : summaryScores.keySet().stream().filter(allowedSummaryIds::contains).toList();
        Map<String, SummaryRow> summaryRows = new HashMap<>();
        summaryRepository.findByIds(summaryIds)
                .forEach(row -> summaryRows.put(row.summaryId(), row));

        List<SearchHit> hits = new ArrayList<>();
        for (Map.Entry<String, Double> entry : summaryScores.entrySet()) {
            String summaryId = entry.getKey();
            SummaryRow row = summaryRows.get(summaryId);
            if (row == null || row.supersededBy() != null) {
                continue;
            }
            hits.add(new SearchHit(
                    KIND_SUMMARY,
                    summaryId,
                    title(row),
                    SummarySnippets.snippet(row.content()),
                    row.created(),
                    entry.getValue()));
        }

        hits.addAll(artifactHits(artifactHits, topicFilter));
        hits.addAll(knowledgeHits(knowledgeHits, topicFilter));

        hits.sort(Comparator
                .comparingDouble(SearchHit::score).reversed()
                .thenComparingInt(hit -> KIND_PRIORITY.indexOf(hit.kind()))
                .thenComparing(SearchHit::entityId));

        if (hits.size() > limit) {
            hits = new ArrayList<>(hits.subList(0, limit));
        }
        log.debug("Поиск: fts={}, vector={}, artifacts={}, knowledge={}, выдано {}",
                ftsIds.size(), vectorHits.size(), artifactHits.size(), knowledgeHits.size(), hits.size());
        return hits;
    }

    /**
     * Строит попадания артефактов: порядок задаёт векторный канал, вклад в score — RRF.
     *
     * <p>Строки загружаются пакетно ({@link ArtifactRepository#findByIds}), без N+1.
     * Отсутствующие идентификаторы (артефакт удалён между запросами) просто выпадают.
     */
    private List<SearchHit> artifactHits(List<VectorSearchService.ScoredEmbedding> artifactHits,
                                         String topicFilter) {
        if (artifactHits.isEmpty()) {
            return List.of();
        }
        List<String> ids = artifactHits.stream()
                .map(VectorSearchService.ScoredEmbedding::entityId)
                .toList();
        Map<String, ArtifactRow> rows = new HashMap<>();
        artifactRepository.findByIds(ids).forEach(row -> rows.put(row.artifactId(), row));

        List<SearchHit> hits = new ArrayList<>();
        for (int i = 0; i < artifactHits.size(); i++) {
            ArtifactRow row = rows.get(artifactHits.get(i).entityId());
            if (row == null) {
                continue;
            }
            if (topicFilter != null && !topicFilter.equals(row.topicId())) {
                continue;
            }
            hits.add(new SearchHit(
                    KIND_ARTIFACT,
                    row.artifactId(),
                    truncate(row.title()),
                    SummarySnippets.snippet(row.content()),
                    row.created(),
                    rrfContribution(i)));
        }
        return hits;
    }

    /**
     * Строит попадания знаний: порядок задаёт векторный канал, вклад в score — RRF.
     *
     * <p>Заголовок — {@code displayName} (у знания есть имя, в отличие от саммари).
     * Сниппет — первая непустая строка содержимого; у знания-каркаса (пустой
     * {@code content}) он подменяется именем, иначе строка результата кончалась бы тире
     * без текста.
     *
     * <p>Строки загружаются пакетно ({@link KnowledgeRepository#findByIds}), без N+1;
     * отсутствующие идентификаторы (знание удалено между запросами) выпадают.
     */
    private List<SearchHit> knowledgeHits(List<VectorSearchService.ScoredEmbedding> knowledgeHits,
                                          String topicFilter) {
        if (knowledgeHits.isEmpty()) {
            return List.of();
        }
        List<String> ids = knowledgeHits.stream()
                .map(VectorSearchService.ScoredEmbedding::entityId)
                .toList();
        Map<String, KnowledgeRow> rows = new HashMap<>();
        knowledgeRepository.findByIds(ids).forEach(row -> rows.put(row.knowledgeId(), row));

        List<SearchHit> hits = new ArrayList<>();
        for (int i = 0; i < knowledgeHits.size(); i++) {
            KnowledgeRow row = rows.get(knowledgeHits.get(i).entityId());
            if (row == null) {
                continue;
            }
            if (topicFilter != null && !topicFilter.equals(row.scope())) {
                continue;
            }
            String snippet = SummarySnippets.snippet(row.content());
            if (snippet.isEmpty()) {
                snippet = row.displayName();
            }
            hits.add(new SearchHit(
                    KIND_KNOWLEDGE,
                    row.knowledgeId(),
                    truncate(row.displayName()),
                    snippet,
                    row.updated(),
                    rrfContribution(i)));
        }
        return hits;
    }

    private static double rrfContribution(int rank) {
        return 1.0 / (RRF_K + rank + 1);
    }

    private static String title(SummaryRow row) {
        String content = row.content() == null ? "" : row.content().strip();
        if (content.isEmpty()) {
            return row.created().toString();
        }
        return truncate(content);
    }

    private static String truncate(String text) {
        int end = Math.min(text.length(), TITLE_LENGTH);
        return text.substring(0, end).replace('\n', ' ');
    }

    /**
     * Результат поиска.
     *
     * @param kind     вид сущности: {@code knowledge}, {@code summary}, {@code artifact}
     * @param entityId идентификатор сущности
     * @param title    короткий заголовок
     * @param snippet  фрагмент содержимого
     * @param created  момент создания сущности (для форматирования строки результата)
     * @param score    RRF-score (больше — релевантнее)
     */
    public record SearchHit(
            String kind,
            String entityId,
            String title,
            String snippet,
            Instant created,
            double score
    ) {

        /**
         * Маркер вида для UI и LLM (WF-9): 📚 knowledge, 📄 artifact, 📝 summary.
         */
        public String marker() {
            return switch (kind) {
                case "knowledge" -> "📚";
                case "artifact" -> "📄";
                default -> "📝";
            };
        }
    }
}
