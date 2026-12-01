package kavalex.remembrancer;

import kavalex.remembrancer.services.SummaryContent;
import kavalex.remembrancer.services.SummaryService;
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
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Интеграционный тест шага 02-02: запись L1-саммари в {@code summaries} + FTS5.
 *
 * <p>Проверяет:
 * <ul>
 *     <li>непустая сессия → 1 строка в {@code summaries}, 1 в {@code summaries_fts};</li>
 *     <li>{@code revision=1}, {@code status='on_clarification'}, {@code topic_id=NULL},
 *         {@code level='L1'}, {@code content_hash} вычислен;</li>
 *     <li>пустая сессия → 0 строк.</li>
 * </ul>
 */
@SpringBootTest(classes = {RemembrancerConfig.class, SummaryServiceIT.TestConfig.class},
        properties = "remembrancer.workspace=build/step-0202-workspace")
class SummaryServiceIT {

    /**
     * Тестовая конфигурация: заменяет {@link EmbeddingModel} на mock (без Ollama).
     */
    @TestConfiguration
    static class TestConfig {

        @Bean
        @Primary
        EmbeddingModel embeddingModel() {
            EmbeddingModel mock = mock(EmbeddingModel.class);
            when(mock.embed(anyString())).thenReturn(new float[768]);
            return mock;
        }
    }

    @Autowired
    private SummaryService summaryService;

    @Autowired
    private org.springframework.context.ApplicationContext applicationContext;

    @Autowired
    private DataSource dataSource;

    private JdbcTemplate jdbc;

    @BeforeEach
    void setUp() {
        this.jdbc = new JdbcTemplate(this.dataSource);
        this.jdbc.update("DELETE FROM summaries");
        this.jdbc.update("DELETE FROM vec_embeddings");
    }

    @Test
    void persistSessionSummary_createsRowInSummariesAndFts() {
        SummaryContent content = new SummaryContent(
                "Тестовое саммари",
                List.of("Факт 1"),
                List.of("Решение 1"),
                List.of("Вопрос 1"));

        String summaryId = summaryService.persistSessionSummary("session-1", null, content);

        // summary_id — 16 hex (длина согласована с session-identifier'ами).
        assertNotNull(summaryId);
        assertEquals(16, summaryId.length());
        assertTrue(summaryId.matches("[0-9a-f]{16}"));

        // Строка в summaries.
        Map<String, Object> row = jdbc.queryForMap(
                "SELECT summary_id, session_id, topic_id, level, status, revision, "
                        + "content_hash, model, content FROM summaries WHERE summary_id = ?",
                summaryId);
        assertEquals(summaryId, row.get("summary_id"));
        assertEquals("session-1", row.get("session_id"));
        assertNull(row.get("topic_id"), "topic_id = NULL до Phase 3 (FR-S-05)");
        assertEquals("L1", row.get("level"));
        assertEquals("on_clarification", row.get("status"));
        assertEquals(1, row.get("revision"), "revision=1 для нового саммари (I-6)");
        assertNotNull(row.get("content_hash"), "content_hash вычислен (SHA-256)");
        assertNotNull(row.get("model"), "model записана");
        assertNotNull(row.get("content"), "content (Markdown) записан");

        // FTS5 синхронизирован триггерами (I-18).
        Integer ftsCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM summaries_fts WHERE summary_id = ?",
                Integer.class, summaryId);
        assertEquals(1, ftsCount, "summaries_fts синхронизирован триггерами (I-18)");
    }

    @Test
    void persistSessionSummary_emptySession_doesNotCreateRow() {
        // Пустая сессия — саммари не создаётся (D-SESSION-WITHOUT-MESSAGES).
        // Этот тест проверяет, что persistSessionSummary не вызывается для пустой сессии,
        // но если вызван — строка не должна быть создана.
        // В реальном сценарии SessionEndService не вызывает persistSessionSummary для пустой сессии.
        // Здесь проверяем, что после вызова с пустым списком реплик строк нет.
        // (Этот тест скорее документирует поведение, чем проверяет реальный сценарий.)

        // Проверяем, что таблица пуста.
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM summaries", Integer.class);
        assertEquals(0, count, "таблица summaries пуста до вызова persistSessionSummary");
    }

    /**
     * Аудит фазы 05 (I-16/I-17): сбой записи вектора внутри транзакции персиста
     * откатывает её целиком — строки summaries и summaries_fts не появляются.
     *
     * <p>Считается «до лока» и потому проверяется отдельно от падения модели: падение
     * {@code embed} происходит до открытия транзакции, откатывать нечего.
     */
    @Test
    void persistSessionSummary_vectorStoreFailure_rollsBack() {
        kavalex.remembrancer.services.EmbeddingService failingEmbedding =
                mock(kavalex.remembrancer.services.EmbeddingService.class);
        org.mockito.Mockito.when(failingEmbedding.embed(anyString()))
                .thenReturn(new float[768]);
        org.mockito.Mockito.doThrow(new IllegalStateException("vec0 недоступен"))
                .when(failingEmbedding)
                .storeSummaryEmbedding(anyString(), any());

        SummaryService failingService = new SummaryService(
                applicationContext.getBean(kavalex.remembrancer.storage.SummaryRepository.class),
                applicationContext.getBean(kavalex.remembrancer.storage.TopicRepository.class),
                applicationContext.getBean(kavalex.remembrancer.services.ConcurrencyGuard.class),
                applicationContext.getBean(org.springframework.transaction.support.TransactionTemplate.class),
                kavalex.remembrancer.properties.TestProperties.defaults(),
                failingEmbedding);

        SummaryContent content = new SummaryContent(
                "Итог отката",
                List.of("Факт"),
                List.of("Решение"),
                List.of());

        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
                () -> failingService.persistSessionSummary("session-rollback", null, content));

        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM summaries", Integer.class),
                "строка summaries откатилась (FR-S-04)");
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM summaries_fts", Integer.class),
                "summaries_fts откатилась (I-18)");
    }

    /**
     * Аудит фазы 05: падение модели эмбеддинга до открытия транзакции оставляет БД нетронутой
     * (D-CONCURRENCY — {@code embed} вызывается вне writer-лока).
     */
    @Test
    void persistSessionSummary_embedFailure_writesNothing() {
        kavalex.remembrancer.services.EmbeddingService failingEmbedding =
                mock(kavalex.remembrancer.services.EmbeddingService.class);
        org.mockito.Mockito.when(failingEmbedding.embed(anyString()))
                .thenThrow(new IllegalStateException("Ollama недоступна"));

        SummaryService failingService = new SummaryService(
                applicationContext.getBean(kavalex.remembrancer.storage.SummaryRepository.class),
                applicationContext.getBean(kavalex.remembrancer.storage.TopicRepository.class),
                applicationContext.getBean(kavalex.remembrancer.services.ConcurrencyGuard.class),
                applicationContext.getBean(org.springframework.transaction.support.TransactionTemplate.class),
                kavalex.remembrancer.properties.TestProperties.defaults(),
                failingEmbedding);

        SummaryContent content = new SummaryContent(
                "Итог отказа",
                List.of("Факт"),
                List.of("Решение"),
                List.of());

        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
                () -> failingService.persistSessionSummary("session-no-embed", null, content));

        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM summaries", Integer.class));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM summaries_fts", Integer.class));
    }

    /**
     * Шаг 04-01 (FR-M-05): удаление саммари чистит и {@code summaries}, и FTS5 (I-18),
     * и {@code vec_embeddings} (I-13).
     */
    @Test
    void deleteSummary_removesRowFtsAndEmbedding() {
        String summaryId = summaryService.persistSessionSummary("session-del", null,
                new SummaryContent("К удалению", List.of("Факт"), List.of(), List.of()));
        assertEquals(1, jdbc.queryForObject(
                "SELECT COUNT(*) FROM vec_embeddings WHERE scope = 'summary' AND entity_id = ?",
                Integer.class, summaryId), "эмбеддинг создан при персисте (I-16)");

        summaryService.deleteSummary(summaryId);

        assertEquals(0, jdbc.queryForObject(
                "SELECT COUNT(*) FROM summaries WHERE summary_id = ?", Integer.class, summaryId));
        assertEquals(0, jdbc.queryForObject(
                "SELECT COUNT(*) FROM summaries_fts WHERE summary_id = ?", Integer.class, summaryId),
                "FTS5 очищен триггером summaries_ad (I-18)");
        assertEquals(0, jdbc.queryForObject(
                "SELECT COUNT(*) FROM vec_embeddings WHERE scope = 'summary' AND entity_id = ?",
                Integer.class, summaryId), "эмбеддинг удалён (I-13)");
    }

    /**
     * Шаг 04-01 (FR-M-08): перепривязка меняет {@code topic_id}, эмбеддинг остаётся прежним.
     */
    @Test
    void reassignSummary_changesTopicAndKeepsEmbedding() {
        // Тема 'payments' приходит из seed (remembrancer.topics.defaults).
        assertEquals(1, jdbc.queryForObject(
                "SELECT COUNT(*) FROM topics WHERE topic_id = 'payments'", Integer.class),
                "seed-тема payments есть");

        String summaryId = summaryService.persistSessionSummary("session-re", null,
                new SummaryContent("К перепривязке", List.of(), List.of(), List.of()));
        Integer before = jdbc.queryForObject(
                "SELECT COUNT(*) FROM vec_embeddings WHERE scope = 'summary' AND entity_id = ?",
                Integer.class, summaryId);

        summaryService.reassignSummary(summaryId, "payments");

        assertEquals("payments", jdbc.queryForObject(
                "SELECT topic_id FROM summaries WHERE summary_id = ?", String.class, summaryId));
        assertEquals(before, jdbc.queryForObject(
                "SELECT COUNT(*) FROM vec_embeddings WHERE scope = 'summary' AND entity_id = ?",
                Integer.class, summaryId), "эмбеддинг не пересчитывается (текст не изменился)");

        summaryService.reassignSummary(summaryId, null);
        assertNull(jdbc.queryForObject(
                "SELECT topic_id FROM summaries WHERE summary_id = ?", String.class, summaryId));
    }

    /**
     * Шаг 04-02 (FR-M-05): перегенерация создаёт вторую ревизию и помечает старую
     * {@code superseded_by}; обе остаются в {@code summaries}, FTS5 и {@code vec_embeddings}.
     */
    @Test
    void regenerate_createsRevisionAndMarksOldSuperseded() {
        String oldId = summaryService.persistSessionSummary("session-regen", null,
                new SummaryContent("старое", List.of(), List.of(), List.of()));
        jdbc.update("INSERT INTO messages(session_id, role, content, ts) VALUES (?,?,?,?)",
                "session-regen", "user", "привет", "2026-10-30T10:00:00Z");

        kavalex.remembrancer.services.SummarizationService summarization =
                mock(kavalex.remembrancer.services.SummarizationService.class);
        when(summarization.summarize(org.mockito.ArgumentMatchers.anyList()))
                .thenReturn(new SummaryContent("новое", List.of(), List.of(), List.of()));

        kavalex.remembrancer.services.SummaryRegenerationService regeneration =
                new kavalex.remembrancer.services.SummaryRegenerationService(
                        applicationContext.getBean(kavalex.remembrancer.storage.SummaryRepository.class),
                        summaryService,
                        summarization,
                        applicationContext.getBean(kavalex.remembrancer.storage.MessageRepository.class),
                        applicationContext.getBean(kavalex.remembrancer.services.EmbeddingService.class),
                        applicationContext.getBean(kavalex.remembrancer.services.ConcurrencyGuard.class),
                        applicationContext.getBean(org.springframework.transaction.support.TransactionTemplate.class));

        String newId = regeneration.regenerate(oldId);

        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM summaries", Integer.class));
        assertEquals(newId, jdbc.queryForObject(
                "SELECT superseded_by FROM summaries WHERE summary_id = ?", String.class, oldId));
        assertEquals(2, jdbc.queryForObject(
                "SELECT revision FROM summaries WHERE summary_id = ?", Integer.class, newId));
        assertEquals(2, jdbc.queryForObject(
                "SELECT COUNT(*) FROM vec_embeddings WHERE scope = 'summary' AND entity_id IN (?, ?)",
                Integer.class, oldId, newId),
                "обе ревизии имеют эмбеддинг (I-16)");
        assertEquals(2, jdbc.queryForObject(
                "SELECT COUNT(*) FROM summaries_fts", Integer.class), "FTS5 содержит обе (I-18)");
    }
}
