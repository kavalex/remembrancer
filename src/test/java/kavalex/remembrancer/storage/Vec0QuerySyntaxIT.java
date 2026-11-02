package kavalex.remembrancer.storage;

import com.zaxxer.hikari.HikariDataSource;
import kavalex.remembrancer.RemembrancerConfig;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Спайк-тест синтаксиса {@code vec0} (шаг 04-00, D-VEC-SCOPE-METADATA).
 *
 * <p>Эмпирически фиксирует поведение «сырого» sqlite-vec 0.1.9 на реальном соединении
 * ({@link SqliteVecDataSource} включает {@code load_extension} и загружает {@code vec0}),
 * потому что CLI {@code sqlite3} на машине разработчика собран без поддержки расширений:
 * <ul>
 *     <li>KNN с фильтром по <b>metadata</b>-колонке ({@code scope}) работает и фильтрует;</li>
 *     <li>предикат по <b>auxiliary</b>-колонке ({@code +model}) в KNN-{@code WHERE} — ошибка;</li>
 *     <li>{@code DELETE} по {@code (scope, entity_id)} точечный;</li>
 *     <li>{@code DROP TABLE} удаляет внутренние shadow-таблицы {@code vec_embeddings_*}.</li>
 * </ul>
 *
 * <p>Тест изолирован: пишет только в workspace {@code build/step-0400-workspace}
 * (ENGINEERING §6), реальную БД пользователя не трогает.
 */
@SpringBootTest(classes = RemembrancerConfig.class,
        properties = "remembrancer.workspace=build/step-0400-workspace")
class Vec0QuerySyntaxIT {

    private static final int DIM = 768;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private JdbcTemplate writerJdbcTemplate;

    @Autowired
    @Qualifier("readJdbcTemplate")
    private JdbcTemplate readJdbcTemplate;

    private JdbcTemplate jdbc;

    @BeforeEach
    void setUp() {
        this.jdbc = new JdbcTemplate(dataSource);
        jdbc.update("DELETE FROM vec_embeddings");
    }

    /**
     * Оба шаблона существуют и привязаны к разным пулам (D-READ-POOL-JDBCTEMPLATE).
     * Writer — {@code @Primary}, поэтому он и есть инжектированный без квалификатора.
     */
    @Test
    void twoJdbcTemplatesBoundToDifferentPools() {
        assertNotNull(writerJdbcTemplate);
        assertNotNull(readJdbcTemplate);

        assertEquals("WriterPool", poolNameOf(writerJdbcTemplate));
        assertEquals("ReadPool", poolNameOf(readJdbcTemplate));
    }

    /**
     * KNN с фильтром по metadata-колонке {@code scope} возвращает только запрошенный scope
     * и не больше {@code k} строк — именно этот запрос использует
     * {@code EmbeddingRepository.findNearest}.
     */
    @Test
    void knnFiltersByScopeMetadataColumn() {
        insert("summary", "s-1", vector(1.0f));
        insert("summary", "s-2", vector(0.9f));
        insert("knowledge", "k-1", vector(1.0f));

        List<Map<String, Object>> hits = jdbc.queryForList(
                "SELECT entity_id, distance FROM vec_embeddings "
                        + "WHERE vector MATCH ? AND k = ? AND scope = ?",
                blob(vector(1.0f)), 10, "summary");

        assertEquals(2, hits.size(), "вернулись только строки scope='summary'");
        assertEquals("s-1", hits.get(0).get("entity_id"), "ближайший — первым");
    }

    /**
     * {@code k} ограничивает выдачу.
     */
    @Test
    void knnRespectsK() {
        insert("summary", "s-1", vector(1.0f));
        insert("summary", "s-2", vector(0.9f));
        insert("summary", "s-3", vector(0.8f));

        List<Map<String, Object>> hits = jdbc.queryForList(
                "SELECT entity_id FROM vec_embeddings WHERE vector MATCH ? AND k = ? AND scope = ?",
                blob(vector(1.0f)), 2, "summary");

        assertEquals(2, hits.size());
    }

    /**
     * Auxiliary-колонка в {@code WHERE} KNN-запроса — ошибка sqlite-vec.
     * Фиксирует запрет: {@code +model}/{@code +updated_at} фильтровать нельзя.
     */
    @Test
    void auxiliaryColumnInKnnWhereFails() {
        insert("summary", "s-1", vector(1.0f));

        assertThrows(RuntimeException.class, () -> jdbc.queryForList(
                "SELECT entity_id FROM vec_embeddings WHERE vector MATCH ? AND k = ? AND model = ?",
                blob(vector(1.0f)), 10, "nomic-embed-text"));
    }

    /**
     * {@code DELETE} по логическому ключу {@code (scope, entity_id)} удаляет ровно одну строку
     * (D-VEC-UNIQUE-LOGICAL-KEY, I-13) — на этом построен {@code upsert}.
     */
    @Test
    void deleteByLogicalKeyRemovesSingleRow() {
        insert("summary", "s-1", vector(1.0f));
        insert("summary", "s-2", vector(0.5f));
        insert("knowledge", "s-1", vector(0.5f));

        int deleted = jdbc.update(
                "DELETE FROM vec_embeddings WHERE scope = ? AND entity_id = ?", "summary", "s-1");

        assertEquals(1, deleted);
        assertEquals(2, count());
    }

    /**
     * Повторная вставка того же логического ключа без {@code DELETE} даёт дубликат — поэтому
     * {@code upsert} обязан удалять перед вставкой (I-13 проверяется логикой, не схемой).
     */
    @Test
    void vec0DoesNotEnforceLogicalKey() {
        insert("summary", "dup", vector(1.0f));
        insert("summary", "dup", vector(0.5f));

        assertEquals(2, count(), "vec0 не поддерживает UNIQUE — правило держится на upsert");
    }

    /**
     * {@code DROP TABLE} виртуальной таблицы удаляет и внутренние shadow-таблицы
     * ({@code vec_embeddings_*}) — на этом основана миграция V2 (D-VEC0-ALTER-DESTRUCTIVE).
     */
    @Test
    void dropTableRemovesShadowTables() {
        jdbc.execute("CREATE VIRTUAL TABLE vec_embeddings_probe USING vec0("
                + "vector float[768] distance_metric=cosine, scope TEXT, entity_id TEXT, "
                + "+model TEXT, +updated_at TEXT)");

        Integer before = jdbc.queryForObject(
                "SELECT COUNT(*) FROM sqlite_master WHERE name LIKE 'vec_embeddings_probe%'",
                Integer.class);
        assertTrue(before != null && before > 1, "shadow-таблицы созданы");

        jdbc.execute("DROP TABLE vec_embeddings_probe");

        Integer after = jdbc.queryForObject(
                "SELECT COUNT(*) FROM sqlite_master WHERE name LIKE 'vec_embeddings_probe%'",
                Integer.class);
        assertEquals(0, after, "shadow-таблицы удалены вместе с виртуальной таблицей");
    }

    // ---------------------------------------------------------------- helpers

    private void insert(String scope, String entityId, float[] vector) {
        jdbc.update(
                "INSERT INTO vec_embeddings (vector, scope, entity_id, model, updated_at) "
                        + "VALUES (?, ?, ?, ?, ?)",
                blob(vector), scope, entityId, "nomic-embed-text", "2026-10-30T00:00:00Z");
    }

    private int count() {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM vec_embeddings", Integer.class);
        return count == null ? 0 : count;
    }

    private static byte[] blob(float[] vector) {
        return JdbcEmbeddingRepository.vecToBlob(vector);
    }

    /**
     * Единичный вектор нужного направления: {@code head} задаёт первую компоненту,
     * остальные — фиксированный хвост, чтобы косинусное расстояние различалось.
     */
    private static float[] vector(float head) {
        float[] v = new float[DIM];
        v[0] = head;
        v[1] = 1.0f - head;
        return v;
    }

    /**
     * Имя пула, из которого берёт соединения шаблон ({@code HikariDataSource.poolName}).
     */
    private static String poolNameOf(JdbcTemplate template) {
        return ((HikariDataSource) template.getDataSource()).getPoolName();
    }
}
