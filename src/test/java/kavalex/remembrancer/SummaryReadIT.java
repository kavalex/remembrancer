package kavalex.remembrancer;

import kavalex.remembrancer.services.SummaryDetail;
import kavalex.remembrancer.services.SummaryRef;
import kavalex.remembrancer.services.SummaryService;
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
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Интеграционный тест шага 02-05: чтение саммари из {@code summaries}.
 *
 * <p>Проверяет:
 * <ul>
 *   <li>{@code recentSummaries(limit)} — DESC по {@code created}, L1 включены, L2 исключены;</li>
 *   <li>{@code findDetail} — существующий id → DTO; отсутствующий → {@code Optional.empty()};</li>
 *   <li>DTO маппинг: {@code SummaryRef.snippet} пересчитан из {@code content}.</li>
 * </ul>
 */
@SpringBootTest(classes = {RemembrancerConfig.class, SummaryReadIT.TestConfig.class},
        properties = "remembrancer.workspace=build/step-0205-workspace")
class SummaryReadIT {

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
    private SummaryRepository summaryRepository;

    @Autowired
    private DataSource dataSource;

    private JdbcTemplate jdbc;

    @BeforeEach
    void setUp() {
        this.jdbc = new JdbcTemplate(this.dataSource);
        this.jdbc.update("DELETE FROM summaries");
    }

    private SummaryRow row(String id, String sessionId, String level, Instant created, String content) {
        return new SummaryRow(
                id, sessionId, null, level, "saved", 1,
                "deadbeef" + id.substring(0, 8), created,
                "qwen2.5:14b-instruct", content,
                null, null, null, null, null, null);
    }

    private void insert(SummaryRow r) {
        jdbc.update(
                "INSERT INTO summaries(summary_id, session_id, topic_id, level, status, "
                        + "revision, content_hash, created, model, content) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                r.summaryId(), r.sessionId(), r.topicId(), r.level(), r.status(),
                r.revision(), r.contentHash(), r.created().toString(),
                r.model(), r.content());
    }

    @Test
    void findByIds_returnsOnlyRequestedRows() {
        Instant t = Instant.parse("2025-01-01T10:00:00Z");
        insert(row("bbbb0001", "s1", "L1", t, "Первое"));
        insert(row("bbbb0002", "s1", "L1", t, "Второе"));
        insert(row("bbbb0003", "s1", "L1", t, "Третье"));

        List<SummaryRow> rows = summaryRepository.findByIds(List.of("bbbb0001", "bbbb0003"));

        assertEquals(2, rows.size());
        assertEquals(Set.of("bbbb0001", "bbbb0003"),
                rows.stream().map(SummaryRow::summaryId).collect(Collectors.toSet()));
    }

    @Test
    void findByIds_emptyOrNullInputReturnsEmptyList() {
        assertTrue(summaryRepository.findByIds(List.of()).isEmpty());
        assertTrue(summaryRepository.findByIds(null).isEmpty());
    }

    @Test
    void findByIds_unknownIdsAreSkipped() {
        Instant t = Instant.parse("2025-01-01T10:00:00Z");
        insert(row("cccc0001", "s1", "L1", t, "Единственное"));

        assertEquals(1, summaryRepository.findByIds(List.of("cccc0001", "нет-такого")).size());
    }

    @Test
    void recentSummaries_returnsL1InDescOrder() {
        Instant t1 = Instant.parse("2025-01-01T10:00:00Z");
        Instant t2 = Instant.parse("2025-01-02T10:00:00Z");
        Instant t3 = Instant.parse("2025-01-03T10:00:00Z");
        insert(row("aaaa0001", "s1", "L1", t1, "Первая строка\nВторая строка"));
        insert(row("aaaa0002", "s1", "L1", t2, "Другое саммари\nСниппет"));
        insert(row("aaaa0003", "s2", "L1", t3, "Третье\n— итог"));

        List<SummaryRef> refs = summaryService.recentSummaries(10);

        assertEquals(3, refs.size());
        // DESC по created: aaaa0003, aaaa0002, aaaa0001.
        assertEquals("aaaa0003", refs.get(0).summaryId());
        assertEquals("aaaa0002", refs.get(1).summaryId());
        assertEquals("aaaa0001", refs.get(2).summaryId());
        // snippet пересчитан — первая непустая строка.
        assertEquals("Первая строка", refs.get(2).snippet());
        assertEquals("Другое саммари", refs.get(1).snippet());
        assertEquals("Третье", refs.get(0).snippet());
    }

    @Test
    void recentSummaries_excludesL2AndL3() {
        Instant now = Instant.parse("2025-01-01T10:00:00Z");
        insert(row("aaaa0001", "s1", "L1", now, "L1-контент"));
        insert(row("aaaa0002", "s1", "L2", now, "L2-контент"));
        // L3 не получится вставить вместе с существующим session_id (CHECK constraint)
        // и с topic_id без записи в topics (FK). Поэтому L3-ветка проверяется
        // косвенно: фильтр {@code WHERE level='L1'} уже исключает любые другие level.
        List<SummaryRef> refs = summaryService.recentSummaries(10);

        assertEquals(1, refs.size());
        assertEquals("aaaa0001", refs.get(0).summaryId());
    }

    @Test
    void recentSummaries_respectsLimit() {
        Instant t1 = Instant.parse("2025-01-01T10:00:00Z");
        Instant t2 = Instant.parse("2025-01-02T10:00:00Z");
        Instant t3 = Instant.parse("2025-01-03T10:00:00Z");
        insert(row("aaaa0001", "s1", "L1", t1, "Саммари 1"));
        insert(row("aaaa0002", "s2", "L1", t2, "Саммари 2"));
        insert(row("aaaa0003", "s3", "L1", t3, "Саммари 3"));

        List<SummaryRef> refs = summaryService.recentSummaries(2);

        assertEquals(2, refs.size());
        assertEquals("aaaa0003", refs.get(0).summaryId());
        assertEquals("aaaa0002", refs.get(1).summaryId());
    }

    @Test
    void recentSummaries_emptyDatabaseReturnsEmptyList() {
        List<SummaryRef> refs = summaryService.recentSummaries(10);
        assertTrue(refs.isEmpty());
    }

    @Test
    void findDetail_existingIdReturnsDetail() {
        Instant t = Instant.parse("2025-01-01T10:00:00Z");
        insert(row("aaaa0001", "s1", "L1", t, "## Суть\n\nПолный текст саммари"));

        Optional<SummaryDetail> detail = summaryService.findDetail("aaaa0001");

        assertTrue(detail.isPresent());
        SummaryDetail d = detail.get();
        assertEquals("aaaa0001", d.summaryId());
        assertEquals("L1", d.level());
        assertEquals("saved", d.status());
        assertEquals(1, d.revision());
        assertNotNull(d.created());
        assertTrue(d.content().contains("Полный текст"));
    }

    @Test
    void findDetail_missingIdReturnsEmpty() {
        Optional<SummaryDetail> detail = summaryService.findDetail("ffffffff");
        assertFalse(detail.isPresent());
    }

    @Test
    void snippetIsTruncatedTo200Chars() {
        Instant t = Instant.parse("2025-01-01T10:00:00Z");
        String longText = "a".repeat(250);
        insert(row("aaaa0001", "s1", "L1", t, longText));

        List<SummaryRef> refs = summaryService.recentSummaries(10);
        assertEquals(1, refs.size());
        // 200 + "…"
        assertEquals(201, refs.get(0).snippet().length());
        assertTrue(refs.get(0).snippet().endsWith("…"));
    }

    @Test
    void findDetail_worksForAnyLevelAndOtherSessions() {
        Instant t = Instant.parse("2025-01-01T10:00:00Z");
        insert(row("aaaa0001", "s1", "L1", t, "L1 сессии s1"));
        insert(row("aaaa0002", "s1", "L2", t, "L2 сессии s1"));
        insert(row("aaaa0003", "s2", "L1", t, "L1 другой сессии"));

        // findDetail доступен по любому level (фильтр L1 действует только в recentSummaries)
        // и по саммари других сессий.
        Optional<SummaryDetail> l2 = summaryService.findDetail("aaaa0002");
        assertTrue(l2.isPresent());
        assertEquals("L2", l2.get().level());

        Optional<SummaryDetail> fromOtherSession = summaryService.findDetail("aaaa0003");
        assertTrue(fromOtherSession.isPresent());
        assertEquals("L1", fromOtherSession.get().level());
    }
}
