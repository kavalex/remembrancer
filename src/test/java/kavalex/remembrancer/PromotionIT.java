package kavalex.remembrancer;

import kavalex.remembrancer.services.ArtifactService;
import kavalex.remembrancer.services.KnowledgeCategory;
import kavalex.remembrancer.services.KnowledgeService;
import kavalex.remembrancer.storage.ArtifactRepository;
import kavalex.remembrancer.storage.KnowledgeRepository;
import kavalex.remembrancer.storage.KnowledgeRow;
import kavalex.remembrancer.storage.TopicRepository;
import kavalex.remembrancer.storage.TopicRow;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Интеграционный тест promotion артефакта в знание на реальном SQLite (шаг 05-07,
 * FR-A-09, WF-14).
 *
 * <p>Проверяет происхождение записи ({@code source = artifact:<id>}), флаг
 * {@code needs_review}, наследование области видимости темы, извлечение URL
 * в {@code sources} и неизменность исходного артефакта.
 */
@SpringBootTest(classes = {RemembrancerConfig.class, PromotionIT.TestConfig.class},
        properties = "remembrancer.workspace=build/step-0507-promotion-workspace")
class PromotionIT {

    /** Заглушка модели эмбеддингов: promotion пока индексирует через ArtifactService.save. */
    @TestConfiguration
    static class TestConfig {

        @Bean
        @Primary
        EmbeddingModel embeddingModel() {
            EmbeddingModel mock = mock(EmbeddingModel.class);
            when(mock.embed(anyString())).thenReturn(vector(1.0f));
            return mock;
        }

        private static float[] vector(float value) {
            float[] vector = new float[768];
            java.util.Arrays.fill(vector, value);
            return vector;
        }
    }

    @Autowired
    private KnowledgeService knowledgeService;

    @Autowired
    private ArtifactService artifactService;

    @Autowired
    private ArtifactRepository artifactRepository;

    @Autowired
    private KnowledgeRepository knowledgeRepository;

    @Autowired
    private TopicRepository topicRepository;

    @Autowired
    private DataSource dataSource;

    private JdbcTemplate jdbc;

    @BeforeEach
    void setUp() {
        this.jdbc = new JdbcTemplate(dataSource);
        jdbc.update("DELETE FROM knowledge");
        jdbc.update("DELETE FROM artifacts");
        jdbc.update("DELETE FROM topics");
        topicRepository.insert(new TopicRow("payments", "Оплата",
                "Платежи и счета", Instant.parse("2026-01-01T00:00:00Z"),
                TopicRow.STATUS_ACTIVE));
    }

    @Test
    void promoteFromArtifact_createsKnowledgeWithProvenance() {
        String artifactId = artifactService.save("Счёт за март",
                "Оплатить до 10 числа. См. https://example.com/invoice.",
                ArtifactRowTypes.NOTE, "payments");

        String knowledgeId = knowledgeService.promoteFromArtifact(
                artifactId, KnowledgeCategory.GENERAL, "Оплата счетов");

        KnowledgeRow row = knowledgeRepository.findById(knowledgeId).orElseThrow();
        assertEquals("Оплата счетов", row.displayName());
        assertEquals("general", row.category());
        assertEquals("payments", row.scope());
        assertEquals("artifact:" + artifactId, row.source());
        assertTrue(row.needsReview());
        assertNotNull(row.reviewAfter());
        assertEquals("[\"https://example.com/invoice\"]", row.sources());
        assertEquals("Оплатить до 10 числа. См. https://example.com/invoice.", row.content());
        assertTrue(knowledgeId.startsWith("kn-"));
    }

    @Test
    void promoteFromArtifact_nullDisplayNameUsesArtifactTitle() {
        String artifactId = artifactService.save("Заголовок артефакта", "тело",
                ArtifactRowTypes.NOTE, null);

        String knowledgeId = knowledgeService.promoteFromArtifact(
                artifactId, KnowledgeCategory.GENERAL, null);

        KnowledgeRow row = knowledgeRepository.findById(knowledgeId).orElseThrow();
        assertEquals("Заголовок артефакта", row.displayName());
        assertEquals(KnowledgeRow.SCOPE_GLOBAL, row.scope());
    }

    @Test
    void promoteFromArtifact_keepsArtifactIntact() {
        String artifactId = artifactService.save("Заметка", "тело", ArtifactRowTypes.NOTE, "payments");

        knowledgeService.promoteFromArtifact(artifactId, KnowledgeCategory.REPO, "Заметка");

        assertTrue(artifactRepository.findById(artifactId).isPresent());
        assertEquals("Заметка", artifactRepository.findById(artifactId).orElseThrow().title());
    }

    @Test
    void promoteFromArtifact_missingArtifactThrows() {
        assertThrows(EmptyResultDataAccessException.class,
                () -> knowledgeService.promoteFromArtifact("ar-missing", KnowledgeCategory.SELF, "X"));
        assertTrue(knowledgeRepository.findAll().isEmpty());
    }

    @Test
    void promoteFromArtifact_failedCategoryStillRequiresExistingArtifact() {
        String artifactId = artifactService.save("Без темы", "тело", ArtifactRowTypes.NOTE, null);

        knowledgeService.promoteFromArtifact(artifactId, KnowledgeCategory.TOOL, "Инструмент");

        List<KnowledgeRow> rows = knowledgeRepository.findByCategory("tool");
        assertEquals(1, rows.size());
        assertEquals(KnowledgeRow.SCOPE_GLOBAL, rows.getFirst().scope());
        assertEquals(null, rows.getFirst().sources());
    }

    /** Константы типов артефактов продублированы, чтобы тест не зависел от storage. */
    private static final class ArtifactRowTypes {
        private static final String NOTE = "note";
    }
}
