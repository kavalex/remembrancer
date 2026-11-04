package kavalex.remembrancer.services;

import kavalex.remembrancer.storage.EmbeddingRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.model.ollama.autoconfigure.OllamaEmbeddingProperties;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Сервис эмбеддингов (шаг 02-03, FR-S-04, FR-IDX-01, FR-IDX-02).
 *
 * <p>Использует локальную модель {@code nomic-embed-text} (768, D-EMBEDDINGS-LOCAL-ONLY, I-14)
 * через Spring AI {@link EmbeddingModel}.
 *
 * <p>Запись эмбеддинга саммари — в {@code vec_embeddings} ({@code scope='summary'}) в той же
 * транзакции, что и {@code INSERT} в {@code summaries} (I-16). Upsert — через {@code DELETE} +
 * {@code INSERT} по {@code (scope, entity_id)} (D-VEC-UNIQUE-LOGICAL-KEY, I-13).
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

    // Имя модели берётся из биндинга Spring AI Ollama starter'а
    // (spring.ai.ollama.embedding.model, application.yml — единственный источник),
    // без @Value и без дубля дефолта «класс/yml» (ENGINEERING §3.3, §8; FX-05).
    private final OllamaEmbeddingProperties ollamaEmbeddingProperties;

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
     * Индексирует саммари: записывает эмбеддинг в {@code vec_embeddings} ({@code scope='summary'}).
     *
     * <p>Вызывается из {@code SummaryService.persistSessionSummary} в той же транзакции.
     *
     * @param summaryId идентификатор саммари
     * @param content   текст саммари (Markdown)
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void indexSummary(String summaryId, String content) {
        embeddingRepository.upsert(SUMMARY_SCOPE, summaryId,
                ollamaEmbeddingProperties.getModel(), embed(content));
    }

    /**
     * Удаляет эмбеддинг саммари из {@code vec_embeddings} (шаг 04-01, FR-M-05, I-13).
     *
     * <p>Единственная точка удаления: `services` не обращается к
     * {@link EmbeddingRepository} напрямую.
     *
     * @param summaryId идентификатор саммари
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void deleteSummaryEmbedding(String summaryId) {
        embeddingRepository.delete(SUMMARY_SCOPE, summaryId);
    }

    /**
     * Записывает готовый вектор саммари в {@code vec_embeddings} (шаг 04-04, бэкфилл).
     *
     * <p>Отдельный метод от {@link #indexSummary(String, String)}, чтобы вызов модели
     * (дорогой, внешний) не выполнялся внутри транзакции и под {@code ConcurrencyGuard}:
     * бэкфилл сначала считает вектор, затем открывает короткую транзакцию записи.
     *
     * @param summaryId идентификатор саммари
     * @param vector    вектор размерности 768
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void storeSummaryEmbedding(String summaryId, float[] vector) {
        embeddingRepository.upsert(SUMMARY_SCOPE, summaryId,
                ollamaEmbeddingProperties.getModel(), vector);
    }

    /**
     * Индексирует артефакт: записывает эмбеддинг в {@code vec_embeddings}
     * ({@code scope='artifact'}) в той же транзакции, что и {@code INSERT}/{@code UPDATE}
     * артефакта (шаг 05-02, I-17).
     *
     * @param artifactId идентификатор артефакта
     * @param content    текст для эмбеддинга (заголовок + тело)
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void indexArtifact(String artifactId, String content) {
        embeddingRepository.upsert(ARTIFACT_SCOPE, artifactId,
                ollamaEmbeddingProperties.getModel(), embed(content));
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
     * Записывает готовый вектор артефакта (шаг 05-02, бэкфилл и пересчёт при редактировании).
     *
     * <p>Отдельный метод от {@link #indexArtifact(String, String)} по той же причине, что и
     * {@link #storeSummaryEmbedding}: вызов модели не должен выполняться под блокировкой
     * writer'а (D-CONCURRENCY).
     *
     * @param artifactId идентификатор артефакта
     * @param vector     вектор размерности 768
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void storeArtifactEmbedding(String artifactId, float[] vector) {
        embeddingRepository.upsert(ARTIFACT_SCOPE, artifactId,
                ollamaEmbeddingProperties.getModel(), vector);
    }

    /**
     * Индексирует знание: записывает эмбеддинг в {@code vec_embeddings}
     * ({@code scope='knowledge'}) в той же транзакции, что и запись знания
     * (шаг 05-08, I-17, FR-K-08).
     *
     * @param knowledgeId идентификатор знания
     * @param content     текст для эмбеддинга (имя + содержимое, см.
     *                    {@code KnowledgeService.indexText})
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void indexKnowledge(String knowledgeId, String content) {
        embeddingRepository.upsert(KNOWLEDGE_SCOPE, knowledgeId,
                ollamaEmbeddingProperties.getModel(), embed(content));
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
     * <p>Отдельный метод от {@link #indexKnowledge(String, String)}: вызов модели не должен
     * выполняться под блокировкой writer'а (D-CONCURRENCY), поэтому сервис знания считает
     * вектор заранее и в транзакции вызывает только этот метод.
     *
     * @param knowledgeId идентификатор знания
     * @param vector      вектор размерности 768
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void storeKnowledgeEmbedding(String knowledgeId, float[] vector) {
        embeddingRepository.upsert(KNOWLEDGE_SCOPE, knowledgeId,
                ollamaEmbeddingProperties.getModel(), vector);
    }
}
