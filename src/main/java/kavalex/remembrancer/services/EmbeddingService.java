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
        embeddingRepository.upsert("summary", summaryId,
                ollamaEmbeddingProperties.getModel(), embed(content));
    }
}
