package kavalex.remembrancer.services;

import kavalex.remembrancer.llm.LlmRuntimeInfo;
import kavalex.remembrancer.storage.EmbeddingRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Сервис эмбеддингов (шаг 02-03, FR-S-04, FR-IDX-01, FR-IDX-02).
 *
 * <p>Использует локальную модель {@code nomic-embed-text} (768, D-EMBEDDINGS-LOCAL-ONLY, I-14)
 * через Spring AI {@link EmbeddingModel}.
 *
 * <p>Запись эмбеддинга — в {@code vec_embeddings} ({@code scope='summary'|'artifact'|'knowledge'})
 * в той же транзакции, что и запись самой сущности (I-16, I-17). Upsert — через {@code DELETE} +
 * {@code INSERT} по {@code (scope, entity_id)} (D-VEC-UNIQUE-LOGICAL-KEY, I-13).
 *
 * <p><strong>Разделение «вычислить» и «записать» (D-CONCURRENCY).</strong> Здесь нет методов
 * «индексировать сущность целиком»: {@link #embed(String)} — внешний HTTP-вызов модели, а
 * {@code store*Embedding} — короткая транзакционная запись. Writer-pool ограничен одним
 * соединением, поэтому вызывающий сервис обязан считать вектор <em>до</em> входа под
 * {@code ConcurrencyGuard.withWriteLock}, а в транзакции вызывать только {@code store*}.
 * Так I-17 («сущность и вектор атомарны») выполняется без удержания writer-лока на время
 * сетевого вызова.
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class EmbeddingService {

    private static final int EXPECTED_VECTOR_SIZE = 768;

    /** Единственная точка объявления scope эмбеддингов саммари (D-VEC-EMBEDDINGS-ONE-TABLE). */
    public static final String SUMMARY_SCOPE = "summary";

    /** Область эмбеддингов артефактов (шаг 05-02, I-17). */
    public static final String ARTIFACT_SCOPE = "artifact";

    /** Область эмбеддингов знаний (объявлена здесь, используется в шаге 05-08). */
    public static final String KNOWLEDGE_SCOPE = "knowledge";

    // Имя модели берётся через LlmRuntimeInfo — единственную точку соприкосновения
    // с autoconfigure-классами Spring AI (spring.ai.ollama.embedding.model в application.yml —
    // единственный источник значения, без дубля дефолта «класс/yml», ENGINEERING §3.3, §8; FX-05).
    private final LlmRuntimeInfo llmRuntimeInfo;

    private final EmbeddingModel model;
    private final EmbeddingRepository embeddingRepository;

    /**
     * Создаёт эмбеддинг текста.
     *
     * @param text текст для эмбеддинга
     * @return вектор размерности 768
     * @throws IllegalArgumentException если текст {@code null} или пуст
     * @throws IllegalStateException    если размерность ≠ 768
     * @throws RuntimeException           при ошибке LLM (D-FAIL-FAST)
     */
    public float[] embed(String text) {
        if (text == null || text.isBlank()) {
            throw new IllegalArgumentException("Текст для эмбеддинга не может быть пустым");
        }

        float[] vector = model.embed(text);
        if (vector == null || vector.length != EXPECTED_VECTOR_SIZE) {
            throw new IllegalStateException(
                    "Ожидалась размерность " + EXPECTED_VECTOR_SIZE + ", получено: "
                            + (vector == null ? "null" : vector.length));
        }
        return vector;
    }

    /**
     * Удаляет эмбеддинг саммари из {@code vec_embeddings} (шаг 04-01, FR-M-05, I-13).
     *
     * <p>Единственная точка <b>записи</b> и удаления: {@code services} не пишет в
     * {@link EmbeddingRepository} напрямую. Прямые <b>чтения</b> ({@code countByScope},
     * KNN-поиск) допустимы — их делают {@code EmbeddingIndexService} и
     * {@code VectorSearchService} через read-пул (05-audit-40).
     *
     * @param summaryId идентификатор саммари
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void deleteSummaryEmbedding(String summaryId) {
        embeddingRepository.delete(SUMMARY_SCOPE, summaryId);
    }

    /**
     * Записывает готовый вектор саммари в {@code vec_embeddings} (шаги 04-04, 05-02).
     *
     * <p>Вызывается внутри транзакции записи саммари: вектор считается заранее
     * ({@link #embed(String)}) вне writer-лока (D-CONCURRENCY).
     *
     * @param summaryId идентификатор саммари
     * @param vector    вектор размерности 768
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void storeSummaryEmbedding(String summaryId, float[] vector) {
        embeddingRepository.upsert(SUMMARY_SCOPE, summaryId,
                llmRuntimeInfo.embeddingModel(), vector);
    }

    /**
     * Удаляет эмбеддинг артефакта из {@code vec_embeddings} (шаг 05-02, I-13).
     *
     * @param artifactId идентификатор артефакта
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void deleteArtifactEmbedding(String artifactId) {
        embeddingRepository.delete(ARTIFACT_SCOPE, artifactId);
    }

    /**
     * Записывает готовый вектор артефакта (шаги 05-02, 05-09).
     *
     * <p>Вызывается внутри транзакции записи артефакта: вектор считается заранее
     * ({@link #embed(String)}) вне writer-лока (D-CONCURRENCY).
     *
     * @param artifactId идентификатор артефакта
     * @param vector     вектор размерности 768
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void storeArtifactEmbedding(String artifactId, float[] vector) {
        embeddingRepository.upsert(ARTIFACT_SCOPE, artifactId,
                llmRuntimeInfo.embeddingModel(), vector);
    }

    /**
     * Удаляет эмбеддинг знания из {@code vec_embeddings} (шаг 05-08, I-13, I-17).
     *
     * @param knowledgeId идентификатор знания
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void deleteKnowledgeEmbedding(String knowledgeId) {
        embeddingRepository.delete(KNOWLEDGE_SCOPE, knowledgeId);
    }

    /**
     * Записывает готовый вектор знания (шаг 05-08).
     *
     * <p>Вектор считается заранее ({@link #embed(String)}) вне writer-лока
     * (D-CONCURRENCY), в транзакции выполняется только запись.
     *
     * @param knowledgeId идентификатор знания
     * @param vector      вектор размерности 768
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void storeKnowledgeEmbedding(String knowledgeId, float[] vector) {
        embeddingRepository.upsert(KNOWLEDGE_SCOPE, knowledgeId,
                llmRuntimeInfo.embeddingModel(), vector);
    }
}
