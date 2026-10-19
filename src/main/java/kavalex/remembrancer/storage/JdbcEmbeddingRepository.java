package kavalex.remembrancer.storage;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.time.Instant;

/**
 * JDBC-реализация {@link EmbeddingRepository} поверх {@link JdbcTemplate}
 * (единственный писатель — {@code @Primary} writer-pool).
 *
 * <p>Upsert: {@code DELETE} + {@code INSERT} в одной транзакции
 * (D-VEC-UNIQUE-LOGICAL-KEY, I-13). FTS5 не используется — векторный поиск
 * через {@code vec0} (sqlite-vec).
 */
@Repository
@RequiredArgsConstructor
public class JdbcEmbeddingRepository implements EmbeddingRepository {

    private static final int VECTOR_SIZE = 768;
    private static final int FLOAT_BYTES = 4;

    private final JdbcTemplate jdbcTemplate;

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
}
