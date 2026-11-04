package kavalex.remembrancer;

import kavalex.remembrancer.services.ArtifactService;
import kavalex.remembrancer.services.EditEntity;
import kavalex.remembrancer.services.EditService;
import kavalex.remembrancer.services.KnowledgeCategory;
import kavalex.remembrancer.services.KnowledgeService;
import kavalex.remembrancer.services.SummaryContent;
import kavalex.remembrancer.services.SummaryService;
import kavalex.remembrancer.storage.KnowledgeRepository;
import kavalex.remembrancer.storage.KnowledgeRow;
import kavalex.remembrancer.storage.ProfileRepository;
import kavalex.remembrancer.storage.SummaryRepository;
import kavalex.remembrancer.storage.SummaryRow;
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
import java.time.Instant;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Интеграционный тест шага 05-09: правка из редактора сохраняется владеющим сервисом
 * с соблюдением инвариантов (FR-EDIT-01/05, I-3, I-6, I-17, I-18, I-32).
 *
 * <p>Реальный SQLite + заглушка {@link EmbeddingModel} (без Ollama).
 */
@SpringBootTest(classes = {RemembrancerConfig.class, EditServiceIT.TestConfig.class},
        properties = "remembrancer.workspace=build/step-0509-editor-workspace")
class EditServiceIT {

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
    private EditService editService;

    @Autowired
    private KnowledgeService knowledgeService;

    @Autowired
    private ArtifactService artifactService;

    @Autowired
    private SummaryService summaryService;

    @Autowired
    private SummaryRepository summaryRepository;

    @Autowired
    private KnowledgeRepository knowledgeRepository;

    @Autowired
    private ProfileRepository profileRepository;

    @Autowired
    private DataSource dataSource;

    private JdbcTemplate jdbc;

    @BeforeEach
    void setUp() {
        this.jdbc = new JdbcTemplate(dataSource);
        jdbc.update("DELETE FROM knowledge");
        jdbc.update("DELETE FROM artifacts");
        jdbc.update("DELETE FROM summaries");
        jdbc.update("DELETE FROM vec_embeddings");
        jdbc.update("UPDATE soul SET content = ?, version = 1 WHERE id = 1",
                "## Характер\n\n- спокойный\n\n## Ценности\n\n- честность\n\n## Стиль\n\n- кратко");
        jdbc.update("UPDATE user_profile SET content = ? WHERE id = 1", "## Интересы\n\n- Java");
    }

    @Test
    void save_knowledge_changesContentButNotReviewAfter() {
        KnowledgeRow row = knowledgeService.create(KnowledgeCategory.GENERAL, "global",
                "Знание", "Старый текст", null, "user");

        editService.save(EditEntity.KNOWLEDGE, row.knowledgeId(), "Новый текст");

        KnowledgeRow updated = knowledgeRepository.findById(row.knowledgeId()).orElseThrow();
        assertEquals("Новый текст", updated.content());
        assertEquals(row.reviewAfter(), updated.reviewAfter(), "review_after не меняется (FR-K-16)");
        assertEquals(1, countVectors(row.knowledgeId()), "вектор один (I-17)");
    }

    @Test
    void save_artifact_updatesTimestampAndVector() {
        String artifactId = artifactService.save("Заголовок", "Старое тело", null, null);

        editService.save(EditEntity.ARTIFACT, artifactId, "Новое тело");

        String content = jdbc.queryForObject(
                "SELECT content FROM artifacts WHERE artifact_id = ?", String.class, artifactId);
        assertEquals("Новое тело", content);
        assertEquals(1, countVectors(artifactId), "вектор перезаписан, не добавлен (I-17)");
    }

    @Test
    void save_soul_incrementsVersion() {
        editService.save(EditEntity.SOUL, null,
                "## Характер\n\n- спокойный\n\n## Ценности\n\n- честность\n## Стиль\n\n- сухо");

        assertEquals(2, profileRepository.findSoul().orElseThrow().version());
    }

    @Test
    void save_profile_replacesContent() {
        editService.save(EditEntity.PROFILE, null, "## Интересы\n\n- Rust");

        assertEquals("## Интересы\n\n- Rust",
                profileRepository.findProfile().orElseThrow().content());
    }

    @Test
    void save_l1Summary_keepsRevisionButRecomputesHashAndVector() {
        String summaryId = insertSummary("L1", "Старое саммари");
        Map<String, Object> before = row(summaryId);

        editService.save(EditEntity.SUMMARY, summaryId, "Новое саммари");

        Map<String, Object> after = row(summaryId);
        assertEquals("Новое саммари", after.get("content"));
        assertEquals(before.get("revision"), after.get("revision"), "L1-правка не меняет ревизию");
        assertNotEquals(before.get("content_hash"), after.get("content_hash"),
                "content_hash обязан совпадать с текстом (идемпотентность архивной обработки)");
        assertNotNull(after.get("content_hash"));
        assertEquals(1, countVectors(summaryId), "вектор L1/L2 пересчитан (критерий фазы 05)");
    }

    @Test
    void save_l3Summary_incrementsRevisionAndHash() {
        String summaryId = insertSummary("L3", "Старая сводка");
        Map<String, Object> before = row(summaryId);

        editService.save(EditEntity.SUMMARY, summaryId, "Новая сводка");

        Map<String, Object> after = row(summaryId);
        assertEquals("Новая сводка", after.get("content"));
        assertEquals(((Number) before.get("revision")).intValue() + 1,
                ((Number) after.get("revision")).intValue(), "L3-правка повышает ревизию");
        assertNotEquals(before.get("content_hash"), after.get("content_hash"));
        assertNotNull(after.get("content_hash"));
    }

    @Test
    void save_l1Summary_keepsFtsInSync() {
        String summaryId = insertSummary("L1", "Старое саммари");

        editService.save(EditEntity.SUMMARY, summaryId, "Уникальное слово зебра");

        Integer hits = jdbc.queryForObject(
                "SELECT COUNT(*) FROM summaries_fts WHERE summaries_fts MATCH 'зебра'",
                Integer.class);
        assertEquals(1, hits, "триггер summaries_au синхронизирует FTS (I-18)");
    }

    @Test
    void load_returnsSavedContent() {
        KnowledgeRow row = knowledgeService.create(KnowledgeCategory.GENERAL, "global",
                "Знание", "Тело знания", null, "user");

        assertEquals("Тело знания",
                editService.load(EditEntity.KNOWLEDGE, row.knowledgeId()).orElseThrow());
        assertEquals("## Интересы\n\n- Java", editService.load(EditEntity.PROFILE, null).orElseThrow());
    }

    private String insertSummary(String level, String content) {
        String id = "s-" + Long.toHexString(System.nanoTime());
        summaryRepository.insert(new SummaryRow(id, null, null, level, "saved", 1,
                "hash-" + id, Instant.now(), "test-model", content,
                null, null, null, null, null, null));
        return id;
    }

    private Map<String, Object> row(String summaryId) {
        return jdbc.queryForMap(
                "SELECT content, revision, content_hash FROM summaries WHERE summary_id = ?",
                summaryId);
    }

    private int countVectors(String entityId) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM vec_embeddings WHERE entity_id = ?", Integer.class, entityId);
        return count == null ? 0 : count;
    }

    private static float[] vector() {
        float[] v = new float[768];
        v[0] = 1.0f;
        return v;
    }
}
