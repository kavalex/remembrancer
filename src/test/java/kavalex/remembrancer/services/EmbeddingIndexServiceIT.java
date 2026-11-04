package kavalex.remembrancer.services;

import kavalex.remembrancer.RemembrancerConfig;
import kavalex.remembrancer.storage.ArtifactRepository;
import kavalex.remembrancer.storage.ArtifactRow;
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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Интеграционный тест шага 04-04: покрытие векторного индекса саммари (I-16).
 *
 * <p>Реальный SQLite + заглушка {@link EmbeddingModel}: проверяются счётчики,
 * идемпотентность бэкфилла и поведение при искусственном расхождении.
 */
@SpringBootTest(classes = {RemembrancerConfig.class, EmbeddingIndexServiceIT.TestConfig.class},
        properties = "remembrancer.workspace=build/step-0404-workspace")
class EmbeddingIndexServiceIT {

    @TestConfiguration
    static class TestConfig {

        @Bean
        @Primary
        EmbeddingModel embeddingModel() {
            EmbeddingModel mock = mock(EmbeddingModel.class);
            when(mock.embed(anyString())).thenReturn(vector(1.0f));
            return mock;
        }
    }

    private static final Instant NOW = Instant.parse("2026-10-05T10:00:00Z");

    @Autowired
    private EmbeddingIndexService indexService;

    @Autowired
    private SummaryRepository summaryRepository;

    @Autowired
    private ArtifactRepository artifactRepository;

    @Autowired
    private DataSource dataSource;

    private JdbcTemplate jdbc;

    @BeforeEach
    void setUp() {
        this.jdbc = new JdbcTemplate(dataSource);
        jdbc.update("DELETE FROM summaries");
        jdbc.update("DELETE FROM artifacts");
        jdbc.update("DELETE FROM vec_embeddings");
    }

    @Test
    void verifyConsistency_emptyDatabaseIsConsistent() {
        EmbeddingIndexService.ConsistencyReport report = indexService.verifyConsistency();

        assertEquals(0, report.summaries());
        assertEquals(0, report.embeddings());
        assertTrue(report.consistent());
    }

    @Test
    void backfill_indexesSummariesWithoutEmbedding() {
        summaryRepository.insert(summary("sum-a"));
        summaryRepository.insert(summary("sum-b"));

        assertEquals(2, indexService.backfill());

        EmbeddingIndexService.ConsistencyReport report = indexService.verifyConsistency();
        assertEquals(2, report.summaries());
        assertEquals(2, report.embeddings());
        assertTrue(report.consistent());
    }

    @Test
    void backfill_isIdempotent() {
        summaryRepository.insert(summary("sum-a"));
        indexService.backfill();

        assertEquals(0, indexService.backfill());
        assertEquals(1, indexService.verifyConsistency().embeddings());
    }

    @Test
    void backfill_skipsL3() {
        summaryRepository.insert(l3("sum-l3"));
        summaryRepository.insert(summary("sum-l1"));

        assertEquals(1, indexService.backfill());
        assertEquals(1, indexService.verifyConsistency().summaries());
    }

    @Test
    void verifyConsistency_detectsMissingEmbeddingWithoutThrowing() {
        summaryRepository.insert(summary("sum-a"));
        indexService.backfill();
        jdbc.update("DELETE FROM vec_embeddings WHERE entity_id = 'sum-a'");

        EmbeddingIndexService.ConsistencyReport report = indexService.verifyConsistency();

        assertFalse(report.consistent());
        assertEquals(1, report.summaries());
        assertEquals(0, report.embeddings());
    }

    @Test
    void backfill_restoresMissingEmbedding() {
        summaryRepository.insert(summary("sum-a"));
        indexService.backfill();
        jdbc.update("DELETE FROM vec_embeddings");

        assertEquals(1, indexService.backfill());
        assertTrue(indexService.verifyConsistency().consistent());
    }


    @Test
    void verifyArtifacts_emptyDatabaseIsConsistent() {
        EmbeddingIndexService.ConsistencyReport report = indexService.verifyArtifacts();

        assertEquals(0, report.summaries());
        assertEquals(0, report.embeddings());
        assertTrue(report.consistent());
    }

    @Test
    void backfillArtifacts_indexesArtifactsWithoutEmbedding() {
        artifactRepository.insert(artifact("ar-a"));
        artifactRepository.insert(artifact("ar-b"));

        assertEquals(2, indexService.backfillArtifacts());

        EmbeddingIndexService.ConsistencyReport report = indexService.verifyArtifacts();
        assertEquals(2, report.summaries());
        assertEquals(2, report.embeddings());
        assertTrue(report.consistent());
    }

    @Test
    void backfillArtifacts_isIdempotentAndIndependentOfSummaries() {
        artifactRepository.insert(artifact("ar-a"));
        summaryRepository.insert(summary("sum-a"));

        assertEquals(1, indexService.backfillArtifacts());
        assertEquals(0, indexService.backfillArtifacts());
        assertEquals(1, indexService.verifyArtifacts().embeddings());
        assertTrue(indexService.verifyArtifacts().consistent());
    }

    @Test
    void verifyArtifacts_detectsMissingEmbedding() {
        artifactRepository.insert(artifact("ar-a"));
        indexService.backfillArtifacts();
        jdbc.update("DELETE FROM vec_embeddings WHERE entity_id = 'ar-a'");

        EmbeddingIndexService.ConsistencyReport report = indexService.verifyArtifacts();

        assertFalse(report.consistent());
        assertEquals(1, report.summaries());
        assertEquals(0, report.embeddings());
    }

    private static ArtifactRow artifact(String artifactId) {
        return new ArtifactRow(artifactId, null, ArtifactRow.TYPE_NOTE, "Заголовок " + artifactId,
                "Содержимое " + artifactId, ArtifactRow.SOURCE_DIALOG, null, NOW, NOW);
    }

    private static SummaryRow summary(String summaryId) {
        return row(summaryId, "L1");
    }

    private static SummaryRow l3(String summaryId) {
        // Схема: CHECK (level != 'L3' OR session_id IS NULL) — L3 не привязан к сессии.
        return new SummaryRow(summaryId, null, null, "L3", "saved", 1,
                "hash-" + summaryId, NOW, "qwen2.5:7b-instruct", "Содержимое " + summaryId,
                null, null, null, null, null, null);
    }

    private static SummaryRow row(String summaryId, String level) {
        return new SummaryRow(summaryId, "s-1", null, level, "saved", 1,
                "hash-" + summaryId, NOW, "qwen2.5:7b-instruct", "Содержимое " + summaryId,
                null, null, null, null, null, null);
    }

    private static float[] vector(float head) {
        float[] v = new float[768];
        v[0] = head;
        v[1] = 1.0f - head;
        return v;
    }
}
