package kavalex.remembrancer;

import kavalex.remembrancer.services.TopicSeedService;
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

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Интеграционный тест шага 03-04: {@link TopicRepository} и seeding дефолтных тем.
 *
 * <p>Проверяет:
 * <ul>
 *   <li>seeding пустой таблицы вставляет ровно N тем из конфигурации и идемпотентен;</li>
 *   <li>{@code findActive} — только active, в алфавитном порядке;</li>
 *   <li>{@code updateStatus} убирает тему из {@code findActive};</li>
 *   <li>{@code updateEmbedding} — round-trip {@code byte[]};</li>
 *   <li>коллизия {@code topic_id} → {@code DataAccessException} (fail-fast, D-FAIL-FAST).</li>
 * </ul>
 */
@SpringBootTest(classes = RemembrancerConfig.class,
        properties = "remembrancer.workspace=build/step-0304-workspace")
class TopicRepositoryIT {

    @Autowired
    private TopicRepository topicRepository;

    @Autowired
    private TopicSeedService topicSeedService;

    @Autowired
    private DataSource dataSource;

    private JdbcTemplate jdbc;

    @BeforeEach
    void setUp() {
        this.jdbc = new JdbcTemplate(this.dataSource);
        // Seeding проверяется на чистой таблице; ApplicationRunner уже отработал при старте контекста.
        this.jdbc.update("DELETE FROM topics");
    }

    private int defaultsCount() {
        return jdbc.queryForObject(
                "SELECT COUNT(*) FROM topics WHERE topic_id IN "
                        + "('payments','hr','it-support','projects','home','misc')",
                Integer.class);
    }

    // --- seeding (FR-G-06) ---

    @Test
    void seedDefaultsIfEmpty_insertsConfiguredTopics() {
        int inserted = topicSeedService.seedDefaultsIfEmpty();

        assertEquals(6, inserted, "вставлено тем из application.yml");
        assertEquals(6, topicRepository.countAll());
        assertEquals(6, defaultsCount(), "все темы из конфигурации, без посторонних");
    }

    @Test
    void seedDefaultsIfEmpty_isIdempotent() {
        topicSeedService.seedDefaultsIfEmpty();
        int second = topicSeedService.seedDefaultsIfEmpty();

        assertEquals(0, second, "вторая попытка не вставляет ничего");
        assertEquals(6, topicRepository.countAll(), "дубликатов нет");
    }

    @Test
    void seedDefaultsIfEmpty_keepsUserTopics() {
        // Тема, созданная пользователем («Создать новую», 03-05), не должна перетираться seeding'ом.
        topicRepository.insert(TopicRow.active("my-own-topic", "Моя тема", null));

        assertEquals(0, topicSeedService.seedDefaultsIfEmpty());

        assertEquals(1, topicRepository.countAll());
        assertTrue(topicRepository.findById("my-own-topic").isPresent(), "пользовательская тема сохранена");
    }

    @Test
    void seedDefaultsIfEmpty_topicsAreActiveAndDescribed() {
        topicSeedService.seedDefaultsIfEmpty();

        List<TopicRow> active = topicRepository.findActive();
        assertEquals(6, active.size());
        for (TopicRow row : active) {
            assertEquals(TopicRow.STATUS_ACTIVE, row.status());
            assertNotNull(row.created(), "created проставлен");
        }
        assertTrue(topicRepository.findById("payments").orElseThrow().description().contains("платеж"),
                "описание темы из конфигурации сохранено");
    }

    // --- чтение ---

    @Test
    void findActive_returnsSortedByDisplayName() {
        topicSeedService.seedDefaultsIfEmpty();

        List<TopicRow> active = topicRepository.findActive();

        List<String> names = active.stream().map(TopicRow::displayName).toList();
        assertEquals(names.stream().sorted().toList(), names, "алфавитный порядок по display_name");
    }

    @Test
    void findById_missingReturnsEmpty() {
        assertTrue(topicRepository.findById("no-such-topic").isEmpty());
    }

    @Test
    void findById_roundTripsAllColumns() {
        Instant created = Instant.parse("2026-01-15T10:30:00Z");
        topicRepository.insert(new TopicRow("t-1", "Тема", "Описание", created, TopicRow.STATUS_ACTIVE));

        TopicRow loaded = topicRepository.findById("t-1").orElseThrow();

        assertEquals("t-1", loaded.topicId());
        assertEquals("Тема", loaded.displayName());
        assertEquals("Описание", loaded.description());
        assertEquals(created, loaded.created(), "created — точный Instant после round-trip ISO-8601");
        assertEquals(TopicRow.STATUS_ACTIVE, loaded.status());
    }

    // --- изменение ---

    @Test
    void updateStatus_archivedHidesTopicFromFindActive() {
        topicSeedService.seedDefaultsIfEmpty();
        assertEquals(6, topicRepository.findActive().size());

        topicRepository.updateStatus("misc", TopicRow.STATUS_ARCHIVED);

        assertEquals(5, topicRepository.findActive().size(), "архивная тема скрыта из findActive");
        assertFalse(topicRepository.findActive().stream().anyMatch(t -> t.topicId().equals("misc")));
        assertTrue(topicRepository.findById("misc").isPresent(),
                "архивная тема остаётся доступна по id — история не теряется");
    }

    @Test
    void updateStatus_restoresTopic() {
        topicSeedService.seedDefaultsIfEmpty();
        topicRepository.updateStatus("misc", TopicRow.STATUS_ARCHIVED);
        topicRepository.updateStatus("misc", TopicRow.STATUS_ACTIVE);

        assertEquals(6, topicRepository.findActive().size());
    }

    @Test
    void updateStatus_unknownTopicFailsFast() {
        assertThrows(org.springframework.dao.EmptyResultDataAccessException.class,
                () -> topicRepository.updateStatus("no-such-topic", TopicRow.STATUS_ACTIVE));
    }

    // --- кэш эмбеддингов (заполнение — Phase 4) ---

    @Test
    void updateEmbedding_roundTripsBytes() {
        topicSeedService.seedDefaultsIfEmpty();
        assertTrue(topicRepository.findEmbedding("payments").isEmpty(),
                "эмбеддинга нет до вычисления");

        byte[] embedding = new float[768].length == 0 ? new byte[0] : new byte[3072];
        for (int i = 0; i < embedding.length; i++) {
            embedding[i] = (byte) (i % 251);
        }
        topicRepository.updateEmbedding("payments", embedding);

        Optional<byte[]> loaded = topicRepository.findEmbedding("payments");
        assertTrue(loaded.isPresent());
        assertArrayEquals(embedding, loaded.get(), "BLOB переживает round-trip без искажений");
        assertEquals(768 * 4, loaded.get().length, "размерность 768 float (I-14)");
    }

    @Test
    void findEmbedding_unknownTopicIsEmpty() {
        assertTrue(topicRepository.findEmbedding("no-such-topic").isEmpty());
    }

    // --- конфликты ---

    @Test
    void insert_duplicateTopicIdFailsFast() {
        topicRepository.insert(TopicRow.active("dup", "Первая", null));

        // Коллизию ловит PK: уникальность идентификаторов тем — ответственность БД (D-FAIL-FAST).
        // Тип исключения — общий DataAccessException, а не DuplicateKeyException: драйвер
        // SQLite не отдаёт SQLState, который Spring транслирует в DuplicateKeyException,
        // поэтому проверяется факт отказа БД, а не конкретный класс.
        assertThrows(org.springframework.dao.DataAccessException.class,
                () -> topicRepository.insert(TopicRow.active("dup", "Вторая", null)));
    }

    // --- идемпотентная вставка (05-audit-47) ---

    @Test
    void insertIfAbsent_returnsInsertedRowWhenIdIsFree() {
        TopicRow inserted = topicRepository.insertIfAbsent(TopicRow.active("new-topic", "Новая", null));

        assertEquals("new-topic", inserted.topicId());
        assertEquals("Новая", inserted.displayName());
        assertEquals(1, countById("new-topic"));
    }

    /**
     * Конфликт не должен ни падать, ни перезаписывать существующую тему: возвращается
     * строка из БД (её {@code displayName} показывается в UI вместо введённого текста).
     */
    @Test
    void insertIfAbsent_returnsExistingRowOnConflict() {
        topicRepository.insert(TopicRow.active("rabota", "Работа", null));

        TopicRow result = topicRepository.insertIfAbsent(
                TopicRow.active("rabota", "Работа (новая формулировка)", null));

        assertEquals("rabota", result.topicId());
        assertEquals("Работа", result.displayName(), "существующая тема не перезаписана");
        assertEquals(1, countById("rabota"), "дубль не создан");
    }

    @Test
    void insertIfAbsent_isIdempotentAcrossRepeatedCalls() {
        topicRepository.insertIfAbsent(TopicRow.active("proekty", "Проекты", null));
        topicRepository.insertIfAbsent(TopicRow.active("proekty", "Проекты", null));
        topicRepository.insertIfAbsent(TopicRow.active("proekty", "Проекты", null));

        assertEquals(1, countById("proekty"));
    }

    private int countById(String topicId) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM topics WHERE topic_id = ?", Integer.class, topicId);
        return count == null ? 0 : count;
    }
}