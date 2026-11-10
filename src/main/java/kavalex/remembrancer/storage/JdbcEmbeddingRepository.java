package kavalex.remembrancer.storage;

import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.time.Instant;
import java.util.List;

/**
 * JDBC-реализация {@link EmbeddingRepository} поверх {@link JdbcTemplate}
 * (единственный писатель — {@code @Primary} writer-pool).
 *
 * <p>Upsert: {@code DELETE} + {@code INSERT} в одной транзакции
 * (D-VEC-UNIQUE-LOGICAL-KEY, I-13). FTS5 не используется — векторный поиск
 * через {@code vec0} (sqlite-vec).
 *
 * <p>Чтения ({@code findNearest}, {@code countByScope})
 * идут через read-пул: поиск не входит в транзакцию записи
 * (D-READ-POOL-JDBCTEMPLATE).
 */
@Repository
@RequiredArgsConstructor
public class JdbcEmbeddingRepository implements EmbeddingRepository {

    private static final int VECTOR_SIZE = 768;
    private static final int FLOAT_BYTES = 4;

    /** Верхняя граница {@code k}: защита от выдачи всей таблицы одним запросом. */
    private static final int MAX_LIMIT = 100;

    private final JdbcTemplate jdbcTemplate;
    @Qualifier("readJdbcTemplate")
    private final JdbcTemplate readJdbcTemplate;

    /**
     * Конвертирует {@code float[768]} в BLOB (little-endian) для записи в {@code vec_embeddings}.
     *
     * @param v вектор размерности 768
     * @return BLOB (3072 байта)
     * @throws IllegalArgumentException если вектор {@code null} или длина ≠ 768
     */
    static byte[] vecToBlob(float[] v) {
        if (v == null || v.length != VECTOR_SIZE) {
            throw new IllegalArgumentException(
                    "Вектор должен быть длины " + VECTOR_SIZE + ", получено: " + (v == null ? "null" : v.length));
        }
        ByteBuffer buf = ByteBuffer.allocate(FLOAT_BYTES * VECTOR_SIZE).order(ByteOrder.LITTLE_ENDIAN);
        for (float f : v) {
            buf.putFloat(f);
        }
        return buf.array();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void upsert(String scope, String entityId, String model, float[] vector) {
        jdbcTemplate.update(
                "DELETE FROM vec_embeddings WHERE scope = ? AND entity_id = ?",
                scope, entityId);
        jdbcTemplate.update(
                "INSERT INTO vec_embeddings (vector, scope, entity_id, model, updated_at) VALUES (?, ?, ?, ?, ?)",
                vecToBlob(vector), scope, entityId, model, Instant.now().toString());
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public int delete(String scope, String entityId) {
        return jdbcTemplate.update(
                "DELETE FROM vec_embeddings WHERE scope = ? AND entity_id = ?",
                scope, entityId);
    }

    /**
     * {@inheritDoc}
     *
     * <p>{@code scope} — metadata-колонка, поэтому фильтруется внутри KNN-запроса
     * (auxiliary {@code +model}/{@code +updated_at} в {@code WHERE} запрещены —
     * см. {@code Vec0QuerySyntaxIT}).
     */
    @Override
    public List<EmbeddingNeighbour> findNearest(String scope, float[] query, int limit) {
        if (limit <= 0) {
            // Ошибку вызывающего не маскируем: молчаливый возврат одного соседа при limit=0
            // скрывал бы баг в ранжировании (05-audit-38).
            throw new IllegalArgumentException("limit должен быть > 0, получено: " + limit);
        }
        int k = Math.min(limit, MAX_LIMIT);
        return readJdbcTemplate.query(
                "SELECT entity_id, distance FROM vec_embeddings "
                        + "WHERE vector MATCH ? AND k = ? AND scope = ?",
                (rs, rowNum) -> new EmbeddingNeighbour(
                        rs.getString("entity_id"),
                        rs.getDouble("distance")),
                vecToBlob(query), k, scope);
    }

    @Override
    public long countByScope(String scope) {
        Long count = readJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM vec_embeddings WHERE scope = ?",
                Long.class, scope);
        return count == null ? 0L : count;
    }

}
