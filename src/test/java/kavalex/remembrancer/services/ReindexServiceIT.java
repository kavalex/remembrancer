package kavalex.remembrancer.services;

import kavalex.remembrancer.RemembrancerConfig;
import kavalex.remembrancer.storage.KnowledgeRepository;
import kavalex.remembrancer.storage.KnowledgeRow;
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
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;

/**
 * Интеграционный тест шагов 04-06 и 05-08: пересборка FTS5 и дозаполнение эмбеддингов
 * саммари, артефактов и знаний (FR-IDX-02, FR-IDX-04, FR-IDX-05, I-13, I-16, I-17, I-18).
 *
 * <p>Реальный SQLite + заглушка {@link EmbeddingModel}: проверяются восстановление
 * повреждённого FTS5-индекса, дозаполнение {@code vec_embeddings} и идемпотентность.
 */
@SpringBootTest(classes = {RemembrancerConfig.class, ReindexServiceIT.TestConfig.class},
        properties = "remembrancer.workspace=build/step-0406-workspace")
class ReindexServiceIT {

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

    private static final Instant NOW = Instant.parse("2026-10-07T10:00:00Z");

    @Autowired
    private ReindexService reindexService;

    @Autowired
    private SummaryRepository summaryRepository;

    @Autowired
    private KnowledgeRepository knowledgeRepository;

    @Autowired
    private EmbeddingModel embeddingModel;

    @Autowired
    private DataSource dataSource;

    private JdbcTemplate jdbc;

    @BeforeEach
    void setUp() {
        this.jdbc = new JdbcTemplate(dataSource);
        jdbc.update("DELETE FROM summaries");
        jdbc.update("DELETE FROM artifacts");
        jdbc.update("DELETE FROM knowledge");
        jdbc.update("DELETE FROM vec_embeddings");
        reset(embeddingModel);
        when(embeddingModel.embed(anyString())).thenReturn(vector(1.0f));
    }

    @Test
    void reindex_emptyDatabase_reportsZeros() {
        ReindexService.ReindexReport report = reindexService.reindex();

        assertEquals(0, report.ftsRebuilt());
        assertEquals(0, report.embeddingsBackfilled());
        assertEquals(0, report.knowledgeBackfilled());
    }

    @Test
    void reindex_restoresDeletedFtsRow() {
        summaryRepository.insert(summary("sum-a"));
        assertEquals(List.of("sum-a"), summaryRepository.searchIds("Содержимое", 10));
        jdbc.update("DELETE FROM summaries_fts WHERE summary_id = 'sum-a'");
        assertEquals(List.of(), summaryRepository.searchIds("Содержимое", 10));

        ReindexService.ReindexReport report = reindexService.reindex();

        assertEquals(1, report.ftsRebuilt());
        assertEquals(List.of("sum-a"), summaryRepository.searchIds("Содержимое", 10));
    }

    @Test
    void reindex_backfillsMissingEmbeddings() {
        summaryRepository.insert(summary("sum-a"));
        summaryRepository.insert(summary("sum-b"));

        ReindexService.ReindexReport report = reindexService.reindex();

        assertEquals(2, report.embeddingsBackfilled());
        assertEquals(2L, jdbc.queryForObject(
                "SELECT COUNT(*) FROM vec_embeddings WHERE scope = 'summary'", Long.class));
    }

    @Test
    void reindex_isIdempotent() {
        summaryRepository.insert(summary("sum-a"));
        reindexService.reindex();

        ReindexService.ReindexReport second = reindexService.reindex();

        assertEquals(1, second.ftsRebuilt());
        assertEquals(0, second.embeddingsBackfilled());
        assertEquals(0, second.knowledgeBackfilled());
    }

    @Test
    void reindex_failingEmbeddingModel_propagatesButFtsAlreadyRebuilt() {
        summaryRepository.insert(summary("sum-a"));
        jdbc.update("DELETE FROM summaries_fts WHERE summary_id = 'sum-a'");
        when(embeddingModel.embed(anyString())).thenThrow(new IllegalStateException("LLM down"));

        assertThrows(IllegalStateException.class, () -> reindexService.reindex());

        assertEquals(List.of("sum-a"), summaryRepository.searchIds("Содержимое", 10));
        assertEquals(0L, jdbc.queryForObject(
                "SELECT COUNT(*) FROM vec_embeddings WHERE scope = 'summary'", Long.class));
    }

    @Test
    void reindex_backfillsMissingKnowledgeEmbeddings() {
        knowledgeRepository.insert(knowledge("kn-a", "Первое знание", "Тело первого"));
        knowledgeRepository.insert(knowledge("kn-b", "Второе знание", ""));

        ReindexService.ReindexReport report = reindexService.reindex();

        assertEquals(2, report.knowledgeBackfilled());
        assertEquals(2L, jdbc.queryForObject(
                "SELECT COUNT(*) FROM vec_embeddings WHERE scope = 'knowledge'", Long.class));
    }

    @Test
    void reindex_knowledgeCounterIsSeparateFromSummaryCounter() {
        summaryRepository.insert(summary("sum-a"));
        knowledgeRepository.insert(knowledge("kn-a", "Знание", "Тело"));

        ReindexService.ReindexReport report = reindexService.reindex();

        assertEquals(1, report.embeddingsBackfilled());
        assertEquals(1, report.knowledgeBackfilled());
    }

    @Test
    void reindex_secondRunReportsNoKnowledgeBackfill() {
        knowledgeRepository.insert(knowledge("kn-a", "Знание", "Тело"));
        reindexService.reindex();

        ReindexService.ReindexReport second = reindexService.reindex();

        assertEquals(0, second.knowledgeBackfilled());
    }

    private static KnowledgeRow knowledge(String knowledgeId, String displayName, String content) {
        return new KnowledgeRow(knowledgeId, "general", "global", displayName, "slug-" + knowledgeId,
                content, "1", null, NOW, NOW.plusSeconds(86_400), null, null, false, "user");
    }

    private static SummaryRow summary(String summaryId) {
        return new SummaryRow(summaryId, "s-1", null, "L1", "saved", 1,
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
