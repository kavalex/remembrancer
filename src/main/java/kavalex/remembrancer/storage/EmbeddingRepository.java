package kavalex.remembrancer.storage;

/**
 * Порт записи эмбеддингов в {@code vec_embeddings} (шаг 02-03, DATA_MODEL §3.18).
 *
 * <p>Upsert реализуется через {@code DELETE} + {@code INSERT} в одной транзакции
 * (D-VEC-UNIQUE-LOGICAL-KEY, I-13).
 */
public interface EmbeddingRepository {

    /**
     * Записывает эмбеддинг в {@code vec_embeddings}.
     *
     * <p>Если запись с таким {@code (scope, entityId)} уже существует — удаляется
     * старая и вставляется новая (D-VEC-UNIQUE-LOGICAL-KEY).
     *
     * @param scope    область (например, {@code "summary"}, {@code "knowledge"}, {@code "artifact"})
     * @param entityId идентификатор сущности (например, {@code summary_id})
     * @param model    идентификатор embedding-модели (например, {@code "nomic-embed-text"})
     * @param vector   вектор размерности 768 (I-14)
     */
    void upsert(String scope, String entityId, String model, float[] vector);
}
