package kavalex.remembrancer;

import kavalex.remembrancer.services.KnowledgeInitializer;
import kavalex.remembrancer.storage.KnowledgeRepository;
import kavalex.remembrancer.storage.KnowledgeRow;
import kavalex.remembrancer.storage.WorkspaceInitializer;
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
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Интеграционный тест шага 05-04: инициализация знаний из шаблонов.
 *
 * <p>Проверяет на реальном SQLite:
 * <ul>
 *   <li>первый запуск вставляет по одной записи каждой категории (D-F5);</li>
 *   <li>повторный запуск ничего не вставляет (I-33);</li>
 *   <li>{@code refreshSelf} обновляет содержимое, но не {@code review_after} (FR-K-16);</li>
 *   <li>{@code refreshTemplates} восстанавливает удалённую шаблонную строку и не трогает
 *       строки с {@code source = 'user'}.</li>
 * </ul>
 */
@SpringBootTest(classes = {RemembrancerConfig.class, KnowledgeInitializerIT.TestConfig.class},
        properties = "remembrancer.workspace=build/step-0504-knowledge-workspace")
class KnowledgeInitializerIT {

    /**
     * Заглушка модели эмбеддингов: с шага 05-08 инициализация пишет вектор каждой категории,
     * без подмены модель пошла бы в Ollama (D-EMBEDDINGS-LOCAL-ONLY).
     */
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

    private static final Pattern COMMIT = Pattern.compile("[0-9a-f]{40}");

    @Autowired
    private KnowledgeInitializer knowledgeInitializer;

    @Autowired
    private KnowledgeRepository knowledgeRepository;

    @Autowired
    private WorkspaceInitializer workspaceInitializer;

    @Autowired
    private DataSource dataSource;

    private JdbcTemplate jdbc;

    @BeforeEach
    void setUp() {
        this.jdbc = new JdbcTemplate(this.dataSource);
        this.jdbc.update("DELETE FROM knowledge");
    }

    @Test
    void initializeIfEmpty_insertsOneRowPerCategory() {
        int inserted = knowledgeInitializer.initializeIfEmpty();

        assertEquals(4, inserted);
        List<KnowledgeRow> rows = knowledgeRepository.findAll();
        assertEquals(4, rows.size());
        assertEquals(Set.of("self", "tool", "repo", "general"),
                rows.stream().map(KnowledgeRow::category).collect(Collectors.toSet()));

        for (KnowledgeRow row : rows) {
            assertEquals(KnowledgeRow.SCOPE_GLOBAL, row.scope());
            assertEquals(KnowledgeInitializer.SOURCE_TEMPLATE, row.source());
            assertFalse(row.needsReview(), "свежая шаблонная строка не требует ревью");
            assertNotNull(row.reviewAfter(), "review_after выставлен из defaultReviewInterval");
            assertTrue(row.reviewAfter().isAfter(Instant.now()), "ревью в будущем");
            assertFalse(row.displayName().isBlank(), "display_name из заголовка шаблона");
            assertFalse(row.content().isBlank(), "шаблоны содержат тело");
            assertFalse(row.slug().isBlank());
            assertTrue(row.slug().length() <= 50, "slug ≤ 50 символов");
            assertEquals("1", row.version());
            assertEquals("kn-", row.knowledgeId().substring(0, 3));
        }

        List<String> slugs = rows.stream().map(KnowledgeRow::slug).toList();
        assertEquals(slugs.size(), Set.copyOf(slugs).size(), "слаги уникальны");
    }

    @Test
    void initializeIfEmpty_commitHashOnlyForSelf() {
        knowledgeInitializer.initializeIfEmpty();

        for (KnowledgeRow row : knowledgeRepository.findAll()) {
            if ("self".equals(row.category())) {
                assertTrue(row.commitHash() == null || COMMIT.matcher(row.commitHash()).matches(),
                        "commit_hash у self — null или 40 hex");
            } else {
                assertNull(row.commitHash(), "commit_hash только у self (I-8, CHECK схемы)");
            }
        }
    }

    @Test
    void initializeIfEmpty_secondRunInsertsNothing() {
        assertEquals(4, knowledgeInitializer.initializeIfEmpty());

        int second = knowledgeInitializer.initializeIfEmpty();

        assertEquals(0, second, "повторный запуск не вставляет (I-33)");
        assertEquals(4, knowledgeRepository.countAll());
    }

    @Test
    void refreshSelf_updatesContentButKeepsReviewAfter() throws IOException {
        knowledgeInitializer.initializeIfEmpty();
        KnowledgeRow self = selfRow();
        Instant reviewAfter = Instant.parse("2030-01-01T00:00:00Z");
        knowledgeRepository.updateReview(self.knowledgeId(), reviewAfter, false);

        Path template = workspaceInitializer.getWorkspaceRoot()
                .resolve("knowledge").resolve("self.md");
        Files.writeString(template,
                "# Кто я\n\n## Роль\n\n- интеграционный тест\n", StandardCharsets.UTF_8);

        int updated = knowledgeInitializer.refreshSelf();

        assertEquals(1, updated);
        KnowledgeRow refreshed = knowledgeRepository.findById(self.knowledgeId()).orElseThrow();
        assertTrue(refreshed.content().contains("интеграционный тест"), "содержимое из шаблона");
        assertEquals(reviewAfter, refreshed.reviewAfter(),
                "refresh_self не меняет review_after (FR-K-16)");
        assertNotNull(refreshed.updated());
    }

    @Test
    void refreshTemplates_restoresDeletedRowAndKeepsUserRows() {
        knowledgeInitializer.initializeIfEmpty();
        jdbc.update("DELETE FROM knowledge WHERE category = 'general'");

        KnowledgeRow userRow = KnowledgeRow.created("general", KnowledgeRow.SCOPE_GLOBAL,
                "Моя заметка", "moya-zametka", "пользовательский текст", null, "user");
        knowledgeRepository.insert(userRow);

        int refreshed = knowledgeInitializer.refreshTemplates();

        assertEquals(4, refreshed, "3 обновления + 1 восстановление");
        assertEquals(5, knowledgeRepository.countAll(),
                "4 шаблонных + 1 пользовательская");

        KnowledgeRow templateGeneral = knowledgeRepository.findBySlug(
                KnowledgeRow.SCOPE_GLOBAL, "obshchie-znaniya")
                .or(() -> knowledgeRepository.findByCategory("general").stream()
                        .filter(r -> KnowledgeInitializer.SOURCE_TEMPLATE.equals(r.source()))
                        .findFirst())
                .orElseThrow();
        assertEquals(KnowledgeInitializer.SOURCE_TEMPLATE, templateGeneral.source(),
                "шаблонная строка категории general восстановлена");

        KnowledgeRow user = knowledgeRepository.findById(userRow.knowledgeId()).orElseThrow();
        assertEquals("пользовательский текст", user.content(), "строка source='user' не перезаписана");
        assertEquals("user", user.source());
    }

    private KnowledgeRow selfRow() {
        return knowledgeRepository.findByCategory("self").stream()
                .filter(row -> KnowledgeInitializer.SOURCE_TEMPLATE.equals(row.source()))
                .findFirst()
                .orElseThrow();
    }
}
