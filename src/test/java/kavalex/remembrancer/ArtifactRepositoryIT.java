package kavalex.remembrancer;

import kavalex.remembrancer.storage.ArtifactRepository;
import kavalex.remembrancer.storage.ArtifactRow;
import kavalex.remembrancer.storage.TopicRepository;
import kavalex.remembrancer.storage.TopicRow;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Интеграционный тест шага 05-01: {@link ArtifactRepository} поверх реального SQLite.
 *
 * <p>Проверяет round-trip всех колонок (включая парсинг {@code Instant} из ISO-8601),
 * фильтрацию по теме, сортировку {@code created DESC}, удаление и отвязку от темы.
 */
@SpringBootTest(classes = RemembrancerConfig.class,
        properties = "remembrancer.workspace=build/step-0501-artifact-workspace")
class ArtifactRepositoryIT {

    @Autowired
    private ArtifactRepository artifactRepository;

    @Autowired
    private TopicRepository topicRepository;

    @Autowired
    private DataSource dataSource;

    private JdbcTemplate jdbc;

    @BeforeEach
    void setUp() {
        this.jdbc = new JdbcTemplate(dataSource);
        jdbc.update("DELETE FROM artifacts");
        jdbc.update("DELETE FROM topics");
        topicRepository.insert(TopicRow.active("payments", "Платежи", null));
        topicRepository.insert(TopicRow.active("home", "Дом", null));
    }

    private ArtifactRow artifact(String id, String topicId, String title, String created) {
        return new ArtifactRow(id, topicId, ArtifactRow.TYPE_NOTE, title, "body-" + id,
                ArtifactRow.SOURCE_DIALOG, null, Instant.parse(created), Instant.parse(created));
    }

    @Test
    void insertAndFindById_roundTripsAllColumns() {
        Instant created = Instant.parse("2026-03-01T09:00:00Z");
        Instant updated = Instant.parse("2026-03-02T10:15:30Z");
        ArtifactRow row = new ArtifactRow("ar-1", "payments", ArtifactRow.TYPE_EXCERPT,
                "Заголовок", "Markdown тело", ArtifactRow.SOURCE_USER, "[\"tag\"]", created, updated);

        artifactRepository.insert(row);
        ArtifactRow loaded = artifactRepository.findById("ar-1").orElseThrow();

        assertEquals("ar-1", loaded.artifactId());
        assertEquals("payments", loaded.topicId());
        assertEquals(ArtifactRow.TYPE_EXCERPT, loaded.type());
        assertEquals("Заголовок", loaded.title());
        assertEquals("Markdown тело", loaded.content());
        assertEquals(ArtifactRow.SOURCE_USER, loaded.source());
        assertEquals("[\"tag\"]", loaded.tags());
        assertEquals(created, loaded.created(), "created — точный Instant после round-trip");
        assertEquals(updated, loaded.updated(), "updated — точный Instant после round-trip");
    }

    @Test
    void findById_missingReturnsEmpty() {
        assertTrue(artifactRepository.findById("ar-missing").isEmpty());
    }

    @Test
    void findById_nullTopicRoundTrips() {
        artifactRepository.insert(artifact("ar-1", null, "Без темы", "2026-03-01T09:00:00Z"));

        assertNull(artifactRepository.findById("ar-1").orElseThrow().topicId());
    }

    @Test
    void findByTopic_filtersAndSortsByCreatedDesc() {
        artifactRepository.insert(artifact("ar-old", "payments", "Старый", "2026-02-01T00:00:00Z"));
        artifactRepository.insert(artifact("ar-new", "payments", "Новый", "2026-03-01T00:00:00Z"));
        artifactRepository.insert(artifact("ar-other", "home", "Другая тема", "2026-03-05T00:00:00Z"));

        List<ArtifactRow> rows = artifactRepository.findByTopic("payments", 10);

        assertEquals(2, rows.size(), "только артефакты запрошенной темы");
        assertEquals("ar-new", rows.get(0).artifactId(), "сначала самый свежий");
        assertEquals("ar-old", rows.get(1).artifactId());
    }

    @Test
    void findByTopic_respectsLimit() {
        for (int i = 0; i < 5; i++) {
            artifactRepository.insert(artifact("ar-" + i, "payments", "T" + i,
                    "2026-03-0" + (i + 1) + "T00:00:00Z"));
        }

        assertEquals(2, artifactRepository.findByTopic("payments", 2).size());
    }

    @Test
    void findRecent_returnsAllTopicsNewestFirst() {
        artifactRepository.insert(artifact("ar-1", "payments", "A", "2026-02-01T00:00:00Z"));
        artifactRepository.insert(artifact("ar-2", "home", "B", "2026-03-01T00:00:00Z"));
        artifactRepository.insert(artifact("ar-3", null, "C", "2026-01-01T00:00:00Z"));

        List<ArtifactRow> rows = artifactRepository.findRecent(10);

        assertEquals(3, rows.size());
        assertEquals("ar-2", rows.get(0).artifactId());
        assertEquals("ar-1", rows.get(1).artifactId());
        assertEquals("ar-3", rows.get(2).artifactId());
    }

    @Test
    void deleteById_removesRow() {
        artifactRepository.insert(artifact("ar-1", "payments", "A", "2026-03-01T00:00:00Z"));

        assertEquals(1, artifactRepository.deleteById("ar-1"));
        assertTrue(artifactRepository.findById("ar-1").isEmpty());
    }

    @Test
    void deleteById_missingReturnsZero() {
        assertEquals(0, artifactRepository.deleteById("ar-missing"));
    }

    @Test
    void updateTopicId_nullDetachesArtifact() {
        artifactRepository.insert(artifact("ar-1", "payments", "A", "2026-03-01T00:00:00Z"));

        assertEquals(1, artifactRepository.updateTopicId("ar-1", null));

        Optional<ArtifactRow> loaded = artifactRepository.findById("ar-1");
        assertTrue(loaded.isPresent());
        assertNull(loaded.get().topicId());
    }

    @Test
    void updateTopicId_movesArtifactBetweenTopics() {
        artifactRepository.insert(artifact("ar-1", "payments", "A", "2026-03-01T00:00:00Z"));

        artifactRepository.updateTopicId("ar-1", "home");

        assertEquals(1, artifactRepository.findByTopic("home", 10).size());
        assertFalse(artifactRepository.findByTopic("payments", 10).stream()
                .anyMatch(r -> r.artifactId().equals("ar-1")));
    }
}
