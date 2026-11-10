package kavalex.remembrancer.storage;

import java.util.List;

/**
 * Порт записи и чтения векторов в {@code vec_embeddings} (шаги 02-03, 04-01, 04-04;
 * DATA_MODEL §3.18).
 *
 * <p>Upsert реализуется через {@code DELETE} + {@code INSERT} в одной транзакции
 * (D-VEC-UNIQUE-LOGICAL-KEY, I-13). Чтения идут через read-пул
 * (D-READ-POOL-JDBCTEMPLATE).
 *
 * <p>Порт отдаёт <b>сырое</b> косинусное расстояние, без преобразования в score:
 * семантика ранжирования остаётся в {@code services} (ENGINEERING §1).
 */
public interface EmbeddingRepository {

    /**
     * Записывает эмбеддинг в {@code vec_embeddings}.
     *
     * <p>Если запись с таким {@code (scope, entityId)} уже существует — удаляется
     * старая и вставляется новая (D-VEC-UNIQUE-LOGICAL-KEY).
     *
     * @param scope    область ({@code summary}, {@code knowledge}, {@code artifact})
     * @param entityId идентификатор сущности (например, {@code summary_id})
     * @param model    идентификатор embedding-модели (например, {@code nomic-embed-text})
     * @param vector   вектор размерности 768 (I-14)
     */
    void upsert(String scope, String entityId, String model, float[] vector);

    /**
     * Удаляет эмбеддинг по логическому ключу (шаг 04-01, FR-M-05).
     *
     * @return число удалённых строк ({@code 0} — записи не было)
     */
    int delete(String scope, String entityId);

    /**
     * KNN-поиск ближайших векторов внутри одной области (шаг 04-04).
     *
     * <p>Фильтр по {@code scope} передаётся прямо в запрос {@code vec0}: колонка объявлена
     * metadata-колонкой, а не auxiliary (D-VEC-SCOPE-METADATA) — иначе {@code vec0}
     * не позволил бы её в {@code WHERE} KNN-запроса.
     *
     * @param scope область
     * @param query вектор запроса (768)
     * @param limit желаемое число ближайших соседей; должно быть &gt; 0
     *              (иначе {@link IllegalArgumentException}), сверху ограничивается
     *              реализацией
     * @return соседи по возрастанию косинусного расстояния
     */
    List<EmbeddingNeighbour> findNearest(String scope, float[] query, int limit);

    /**
     * Число векторов в области (шаг 04-04, диагностика покрытия индекса).
     */
    long countByScope(String scope);

    /**
     * Сосед в KNN-выдаче.
     *
     * @param entityId идентификатор сущности
     * @param distance косинусное расстояние ({@code 0} — идентичные, {@code 2} — противоположные)
     */
    record EmbeddingNeighbour(String entityId, double distance) {
    }
}
