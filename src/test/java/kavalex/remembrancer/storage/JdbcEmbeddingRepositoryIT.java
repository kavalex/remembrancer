package kavalex.remembrancer.storage;

import kavalex.remembrancer.RemembrancerConfig;
import kavalex.remembrancer.storage.EmbeddingRepository.EmbeddingNeighbour;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Интеграционный тест шага 04-04: {@link EmbeddingRepository} поверх реального {@code vec0}.
 *
 * <p>Проверяет, что репозиторий отдаёт <b>сырое</b> косинусное расстояние (никакого
 * {@code 1 - distance} на уровне хранения), фильтрует по {@code scope} и считает покрытие.
 */
@SpringBootTest(classes = RemembrancerConfig.class,
        properties = "remembrancer.workspace=build/step-0404-repo-workspace")
class JdbcEmbeddingRepositoryIT {

    @Autowired
    private EmbeddingRepository embeddingRepository;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private DataSource dataSource;

    private JdbcTemplate jdbc;

    @BeforeEach
    void setUp() {
        this.jdbc = new JdbcTemplate(dataSource);
        jdbc.update("DELETE FROM vec_embeddings");
    }

    @Test
    void findNearest_returnsClosestFirstWithRawDistance() {
        transactionTemplate.execute(status -> {
            embeddingRepository.upsert("summary", "sum-near", "nomic-embed-text", vector(1.0f));
            embeddingRepository.upsert("summary", "sum-far", "nomic-embed-text", vector(0.0f));
            return null;
        });

        List<EmbeddingNeighbour> hits = embeddingRepository.findNearest("summary", vector(1.0f), 10);

        assertEquals(2, hits.size());
        assertEquals("sum-near", hits.get(0).entityId());
        assertEquals(0.0, hits.get(0).distance(), 1e-6,
                "идентичные направления → distance 0, без преобразования в score");
        assertEquals(1.0, hits.get(1).distance(), 1e-6);
    }

    @Test
    void findNearest_filtersByScope() {
        transactionTemplate.execute(status -> {
            embeddingRepository.upsert("summary", "sum-1", "nomic-embed-text", vector(1.0f));
            embeddingRepository.upsert("knowledge", "kn-1", "nomic-embed-text", vector(1.0f));
            return null;
        });

        List<EmbeddingNeighbour> hits = embeddingRepository.findNearest("summary", vector(1.0f), 10);

        assertEquals(1, hits.size());
        assertEquals("sum-1", hits.get(0).entityId());
    }

    @Test
    void findNearest_respectsLimit() {
        transactionTemplate.execute(status -> {
            for (int i = 0; i < 5; i++) {
                embeddingRepository.upsert("summary", "sum-" + i, "nomic-embed-text", vector(1.0f - i * 0.1f));
            }
            return null;
        });

        assertEquals(2, embeddingRepository.findNearest("summary", vector(1.0f), 2).size());
    }

    @Test
    void countByScope_countsOnlyOwnScope() {
        transactionTemplate.execute(status -> {
            embeddingRepository.upsert("summary", "sum-1", "nomic-embed-text", vector(1.0f));
            embeddingRepository.upsert("summary", "sum-2", "nomic-embed-text", vector(0.5f));
            embeddingRepository.upsert("knowledge", "kn-1", "nomic-embed-text", vector(1.0f));
            return null;
        });

        assertEquals(2, embeddingRepository.countByScope("summary"));
        assertEquals(1, embeddingRepository.countByScope("knowledge"));
        assertEquals(0, embeddingRepository.countByScope("artifact"));
    }


    @Test
    void findNearest_invalidVectorLength_failsFast() {
        assertThrows(IllegalArgumentException.class,
                () -> embeddingRepository.findNearest("summary", new float[10], 5));
    }

    private static float[] vector(float head) {
        float[] v = new float[768];
        v[0] = head;
        v[1] = (float) Math.sqrt(Math.max(0.0, 1.0 - head * head));
        return v;
    }
}
