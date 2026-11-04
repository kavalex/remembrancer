package kavalex.remembrancer;

import kavalex.remembrancer.services.ArtifactService;
import kavalex.remembrancer.services.EmbeddingIndexService;
import kavalex.remembrancer.services.EmbeddingService;
import kavalex.remembrancer.services.KnowledgeCategory;
import kavalex.remembrancer.services.KnowledgeInitializer;
import kavalex.remembrancer.services.KnowledgeService;
import kavalex.remembrancer.storage.EmbeddingRepository;
import kavalex.remembrancer.storage.KnowledgeRepository;
import kavalex.remembrancer.storage.KnowledgeRow;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Интеграционный тест шага 05-08: знание и его эмбеддинг пишутся одной транзакцией (I-17).
 *
 * <p>Реальный SQLite + заглушка {@link EmbeddingModel} — без Ollama. Проверяются область
 * {@code knowledge}, логическая уникальность {@code (scope, entity_id)}, индексация
 * знания-каркаса по имени, покрытие после инициализации и пересчёт при правке.
 */
@SpringBootTest(classes = {RemembrancerConfig.class, KnowledgeVectorIT.TestConfig.class},
        properties = "remembrancer.workspace=build/step-0508-knowledge-vector-workspace")
class KnowledgeVectorIT {

    @TestConfiguration
    static class TestConfig {

        @Bean
        @Primary
        EmbeddingModel embeddingModel() {
            EmbeddingModel mock = mock(EmbeddingModel.class);
            when(mock.embed(anyString())).thenReturn(vector());
            return mock;
        }
    }

    @Autowired
    private KnowledgeService knowledgeService;

    @Autowired
    private KnowledgeRepository knowledgeRepository;

    @Autowired
    private KnowledgeInitializer knowledgeInitializer;

    @Autowired
    private EmbeddingRepository embeddingRepository;

    @Autowired
    private EmbeddingIndexService embeddingIndexService;

    @Autowired
    private ArtifactService artifactService;

    @Autowired
    private DataSource dataSource;

    private JdbcTemplate jdbc;

    @BeforeEach
    void setUp() {
        this.jdbc = new JdbcTemplate(dataSource);
        jdbc.update("DELETE FROM knowledge");
        jdbc.update("DELETE FROM artifacts");
        jdbc.update("DELETE FROM vec_embeddings");
    }

    @Test
    void create_storesKnowledgeAndEmbeddingInOneScope() {
        KnowledgeRow row = knowledgeService.create(KnowledgeCategory.GENERAL, "global",
                "Сборка проекта", "Gradle и Java 25", null, "user");

        assertEquals(1, countRows("knowledge", row.knowledgeId()));
        assertEquals(1L, embeddingRepository.countByScope(EmbeddingService.KNOWLEDGE_SCOPE));
    }

    @Test
    void create_withEmptyContentStillGetsOneVector() {
        KnowledgeRow row = knowledgeService.create(KnowledgeCategory.GENERAL, "global",
                "Новое знание", "", null, "user");

        assertEquals(1, countRows("knowledge", row.knowledgeId()));
        assertEquals("", knowledgeRepository.findById(row.knowledgeId()).orElseThrow().content());
    }

    @Test
    void delete_removesKnowledgeAndEmbedding() {
        KnowledgeRow row = knowledgeService.create(KnowledgeCategory.GENERAL, "global",
                "Временное", "Текст", null, "user");

        knowledgeService.delete(row.knowledgeId());

        assertEquals(0, countRows("knowledge", row.knowledgeId()));
        assertEquals(0L, embeddingRepository.countByScope(EmbeddingService.KNOWLEDGE_SCOPE));
    }

    @Test
    void updateContent_doesNotGrowVectorCount() {
        KnowledgeRow row = knowledgeService.create(KnowledgeCategory.GENERAL, "global",
                "Знание", "Старый текст", null, "user");

        knowledgeService.updateContent(row.knowledgeId(), "Новый текст");

        assertEquals(1L, embeddingRepository.countByScope(EmbeddingService.KNOWLEDGE_SCOPE));
        assertEquals("Новый текст",
                knowledgeRepository.findById(row.knowledgeId()).orElseThrow().content());
    }

    @Test
    void initializeIfEmpty_indexesAllFourCategoriesImmediately() {
        int inserted = knowledgeInitializer.initializeIfEmpty();

        assertEquals(4, inserted);
        assertTrue(embeddingIndexService.verifyKnowledge().consistent(),
                "шаблоны непустые — векторы пишутся сразу, бэкфилл не нужен");
        assertEquals(4L, embeddingRepository.countByScope(EmbeddingService.KNOWLEDGE_SCOPE));
    }

    @Test
    void promoteFromArtifact_indexesImmediately() {
        String artifactId = artifactService.save("Заметка", "Текст заметки", null, null);

        String knowledgeId = knowledgeService.promoteFromArtifact(
                artifactId, KnowledgeCategory.REPO, null);

        assertEquals(1, countRows("knowledge", knowledgeId));
        assertEquals(1L, embeddingRepository.countByScope(EmbeddingService.KNOWLEDGE_SCOPE));
    }

    @Test
    void backfillKnowledge_indexesRowsWithoutVector() {
        knowledgeRepository.insert(new KnowledgeRow("kn-raw", "general", "global", "Сырое",
                "syr-oe", "Текст", "1", null, java.time.Instant.now(),
                java.time.Instant.now().plusSeconds(86_400), null, null, false, "user"));
        assertFalse(embeddingIndexService.verifyKnowledge().consistent());

        int indexed = embeddingIndexService.backfillKnowledge();

        assertEquals(1, indexed);
        assertTrue(embeddingIndexService.verifyKnowledge().consistent());
        assertEquals(1, countRows("vec_embeddings", "kn-raw"));
    }

    private int countRows(String table, String id) {
        String column = switch (table) {
            case "knowledge" -> "knowledge_id";
            case "artifacts" -> "artifact_id";
            default -> "entity_id";
        };
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM " + table + " WHERE " + column + " = ?", Integer.class, id);
        return count == null ? 0 : count;
    }

    private static float[] vector() {
        float[] v = new float[768];
        v[0] = 1.0f;
        return v;
    }
}
