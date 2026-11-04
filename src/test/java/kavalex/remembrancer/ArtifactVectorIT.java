package kavalex.remembrancer;

import kavalex.remembrancer.services.ArtifactService;
import kavalex.remembrancer.storage.EmbeddingRepository;
import kavalex.remembrancer.services.EmbeddingService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Интеграционный тест шага 05-02: артефакт и его эмбеддинг пишутся одной транзакцией (I-17).
 *
 * <p>Реальный SQLite + заглушка {@link EmbeddingModel} — без Ollama. Проверяется состав
 * {@code vec_embeddings} (область {@code artifact}, логическая уникальность
 * {@code (scope, entity_id)}) и очистка при удалении.
 */
@SpringBootTest(classes = {RemembrancerConfig.class, ArtifactVectorIT.TestConfig.class},
        properties = "remembrancer.workspace=build/step-0502-vector-workspace")
class ArtifactVectorIT {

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

    @Autowired
    private ArtifactService artifactService;

    @Autowired
    private EmbeddingRepository embeddingRepository;

    @Autowired
    private EmbeddingService embeddingService;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private DataSource dataSource;

    private JdbcTemplate jdbc;

    @BeforeEach
    void setUp() {
        this.jdbc = new JdbcTemplate(dataSource);
        jdbc.update("DELETE FROM artifacts");
        jdbc.update("DELETE FROM vec_embeddings");
        jdbc.update("DELETE FROM topics");
        jdbc.update("INSERT INTO topics(topic_id, display_name, created, status) "
                + "VALUES ('payments', 'Платежи', '2026-01-01T00:00:00Z', 'active')");
    }

    @Test
    void save_storesArtifactAndEmbeddingInOneScope() {
        String artifactId = artifactService.save("Счёт за март", "Оплатить до 10 числа",
                null, "payments");

        Integer artifacts = jdbc.queryForObject(
                "SELECT COUNT(*) FROM artifacts WHERE artifact_id = ?", Integer.class, artifactId);
        Integer embedded = jdbc.queryForObject(
                "SELECT COUNT(*) FROM vec_embeddings WHERE scope = 'artifact' AND entity_id = ?",
                Integer.class, artifactId);

        assertEquals(1, artifacts);
        assertEquals(1, embedded);
        assertEquals(1L, embeddingRepository.countByScope(EmbeddingService.ARTIFACT_SCOPE));
    }

    @Test
    void delete_removesArtifactAndEmbedding() {
        String artifactId = artifactService.save("Заметка", "Текст заметки", null, null);
        assertEquals(1L, embeddingRepository.countByScope(EmbeddingService.ARTIFACT_SCOPE));

        artifactService.delete(artifactId);

        assertEquals(0, jdbc.queryForObject(
                "SELECT COUNT(*) FROM artifacts WHERE artifact_id = ?", Integer.class, artifactId));
        assertEquals(0L, embeddingRepository.countByScope(EmbeddingService.ARTIFACT_SCOPE));
    }

    @Test
    void storeArtifactEmbedding_repeatedForSameId_keepsSingleVector() {
        String artifactId = artifactService.save("Заметка", "Текст", null, null);

        jdbc.update("DELETE FROM vec_embeddings");

        float[] vector = embeddingService.embed("Заметка\n\nТекст");
        transactionTemplate.executeWithoutResult(status -> {
            embeddingService.storeArtifactEmbedding(artifactId, vector);
            embeddingService.storeArtifactEmbedding(artifactId, vector);
        });

        assertEquals(1L, embeddingRepository.countByScope(EmbeddingService.ARTIFACT_SCOPE));
        assertEquals(1, jdbc.queryForObject(
                "SELECT COUNT(*) FROM vec_embeddings WHERE scope = 'artifact' AND entity_id = ?",
                Integer.class, artifactId));
    }

    @Test
    void embeddingScopeIsDistinctFromSummaries() {
        artifactService.save("Заметка", "Текст", null, null);

        assertEquals(0L, embeddingRepository.countByScope(EmbeddingService.SUMMARY_SCOPE));
        assertEquals(1L, embeddingRepository.countByScope(EmbeddingService.ARTIFACT_SCOPE));
    }

    private static float[] vector(float head) {
        float[] v = new float[768];
        v[0] = head;
        v[1] = 1.0f - head;
        return v;
    }
}
