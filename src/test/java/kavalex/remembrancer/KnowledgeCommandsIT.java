package kavalex.remembrancer;

import javafx.application.Platform;
import kavalex.remembrancer.i18n.I18n;
import kavalex.remembrancer.services.KnowledgeCategory;
import kavalex.remembrancer.services.KnowledgeInitializer;
import kavalex.remembrancer.services.KnowledgeService;
import kavalex.remembrancer.storage.KnowledgeRepository;
import kavalex.remembrancer.storage.KnowledgeRow;
import kavalex.remembrancer.ui.ChatView;
import kavalex.remembrancer.ui.EditCoordinator;
import kavalex.remembrancer.ui.KnowledgeCommandHandler;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Интеграционный тест команд {@code /knowledge *} на реальном SQLite (шаг 05-06).
 *
 * <p>Проверяет, что команды действительно меняют состояние базы: {@code add} создаёт
 * каркас, {@code verify} сдвигает {@code review_after} и снимает {@code needs_review},
 * {@code refresh self} обновляет содержимое, не трогая {@code review_after} (FR-K-16),
 * {@code refresh all} обновляет только шаблонные строки и восстанавливает удалённую.
 */
@SpringBootTest(classes = {RemembrancerConfig.class, KnowledgeCommandsIT.TestConfig.class},
        properties = "remembrancer.workspace=build/step-0506-knowledge-workspace")
class KnowledgeCommandsIT {

    /**
     * Заглушка модели эмбеддингов: с шага 05-08 команды пишут вектор знания,
     * без подмены модель пошла бы в Ollama (D-EMBEDDINGS-LOCAL-ONLY).
     */
    @TestConfiguration
    static class TestConfig {

        @Bean
        @Primary
        EmbeddingModel embeddingModel() {
            EmbeddingModel mock = Mockito.mock(EmbeddingModel.class);
            Mockito.when(mock.embed(Mockito.anyString())).thenReturn(vector());
            return mock;
        }

        private static float[] vector() {
            float[] v = new float[768];
            v[0] = 1.0f;
            return v;
        }
    }

    private static final AtomicBoolean TOOLKIT_STARTED = new AtomicBoolean(false);

    @BeforeAll
    static void initToolkit() {
        if (TOOLKIT_STARTED.compareAndSet(false, true)) {
            try {
                CountDownLatch latch = new CountDownLatch(1);
                Platform.startup(latch::countDown);
                latch.await(5, TimeUnit.SECONDS);
            } catch (IllegalStateException already) {
                // Уже инициализирован — ок.
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
            }
        }
    }

    @Autowired
    private KnowledgeService knowledgeService;

    @Autowired
    private KnowledgeInitializer knowledgeInitializer;

    @Autowired
    private KnowledgeRepository knowledgeRepository;

    @Autowired
    private I18n i18n;

    @Autowired
    private DataSource dataSource;

    private JdbcTemplate jdbc;
    private KnowledgeCommandHandler handler;

    @BeforeEach
    void setUp() {
        this.jdbc = new JdbcTemplate(dataSource);
        jdbc.update("DELETE FROM knowledge");
        knowledgeInitializer.initializeIfEmpty();
        this.handler = new KnowledgeCommandHandler(
                knowledgeService, knowledgeInitializer, Mockito.mock(ChatView.class), i18n,
                Mockito.mock(EditCoordinator.class),
                command -> {
                    try {
                        command.run();
                    } catch (RuntimeException e) {
                        throw e;
                    }
                });
    }

    @Test
    void add_createsSkeletonRow() {
        handler.handle(parts("/knowledge add general Моя заметка"));

        Optional<KnowledgeRow> created = knowledgeRepository.findByCategory("general").stream()
                .filter(row -> "Моя заметка".equals(row.displayName()))
                .findFirst();
        assertTrue(created.isPresent());
        assertEquals("", created.get().content());
        assertEquals("user", created.get().source());
        assertEquals(KnowledgeRow.SCOPE_GLOBAL, created.get().scope());
    }

    @Test
    void verify_movesReviewAfterAndClearsNeedsReviewFlag() {
        KnowledgeRow row = knowledgeRepository.findByCategory("self").getFirst();
        Instant past = Instant.parse("2020-01-01T00:00:00Z");
        knowledgeRepository.updateReview(row.knowledgeId(), past, true);

        handler.handle(parts("/knowledge verify " + row.knowledgeId()));

        KnowledgeRow verified = knowledgeRepository.findById(row.knowledgeId()).orElseThrow();
        assertFalse(verified.needsReview());
        assertTrue(verified.reviewAfter().isAfter(Instant.now()));
        assertTrue(verified.reviewAfter().isAfter(past));
    }

    @Test
    void postpone_movesReviewAfter() {
        KnowledgeRow row = knowledgeRepository.findByCategory("self").getFirst();

        handler.handle(parts("/knowledge postpone " + row.knowledgeId() + " 1y"));

        KnowledgeRow postponed = knowledgeRepository.findById(row.knowledgeId()).orElseThrow();
        assertTrue(postponed.reviewAfter().isAfter(Instant.now().plusMillis(300L * 24 * 3600 * 1000)));
    }

    @Test
    void refreshSelf_updatesContentButKeepsReviewAfter() {
        Instant reviewAfter = Instant.parse("2030-01-01T00:00:00Z");
        KnowledgeRow self = knowledgeRepository.findByCategory("self").getFirst();
        knowledgeRepository.updateReview(self.knowledgeId(), reviewAfter, false);
        knowledgeRepository.updateContent(self.knowledgeId(), "старое содержимое", null, Instant.now());

        handler.handle(parts("/knowledge refresh self"));

        KnowledgeRow refreshed = knowledgeRepository.findById(self.knowledgeId()).orElseThrow();
        assertFalse("старое содержимое".equals(refreshed.content()));
        assertEquals(reviewAfter, refreshed.reviewAfter());
    }

    @Test
    void refreshAll_updatesTemplatesAndKeepsUserRows() {
        knowledgeService.create(KnowledgeCategory.GENERAL, "global", "Пользовательская",
                "мой текст", null, "user");
        KnowledgeRow templateGeneral = knowledgeRepository.findByCategory("general").stream()
                .filter(row -> KnowledgeInitializer.SOURCE_TEMPLATE.equals(row.source()))
                .findFirst()
                .orElseThrow();
        knowledgeRepository.updateContent(templateGeneral.knowledgeId(), "устаревший шаблон", null,
                Instant.now());
        knowledgeRepository.updateReview(templateGeneral.knowledgeId(),
                Instant.parse("2030-01-01T00:00:00Z"), false);

        handler.handle(parts("/knowledge refresh all"));

        KnowledgeRow restored = knowledgeRepository.findById(templateGeneral.knowledgeId()).orElseThrow();
        assertFalse("устаревший шаблон".equals(restored.content()));
        assertEquals(Instant.parse("2030-01-01T00:00:00Z"), restored.reviewAfter());

        KnowledgeRow user = knowledgeRepository.findByCategory("general").stream()
                .filter(row -> "Пользовательская".equals(row.displayName()))
                .findFirst()
                .orElseThrow();
        assertEquals("мой текст", user.content());
    }

    @Test
    void refreshAll_restoresDeletedTemplateRow() {
        KnowledgeRow general = knowledgeRepository.findByCategory("general").getFirst();
        jdbc.update("DELETE FROM knowledge WHERE knowledge_id = ?", general.knowledgeId());

        handler.handle(parts("/knowledge refresh all"));

        List<KnowledgeRow> generalRows = knowledgeRepository.findByCategory("general");
        assertEquals(1, generalRows.size());
        assertEquals(KnowledgeInitializer.SOURCE_TEMPLATE, generalRows.getFirst().source());
    }

    private static String[] parts(String command) {
        return command.split("\\s+");
    }
}
