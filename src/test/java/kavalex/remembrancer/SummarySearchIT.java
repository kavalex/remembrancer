package kavalex.remembrancer;

import kavalex.remembrancer.storage.SummaryRepository;
import kavalex.remembrancer.storage.SummaryRow;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Интеграционный тест шага 04-05: FTS5-поиск {@link SummaryRepository#searchIds}.
 *
 * <p>Проверяет релевантность ({@code bm25}), поиск по словоформе и поведение при
 * невалидном FTS-выражении. Индексация выполняется триггерами {@code summaries_ai} (I-18).
 */
@SpringBootTest(classes = RemembrancerConfig.class,
        properties = "remembrancer.workspace=build/step-0405-workspace")
class SummarySearchIT {

    private static final Instant NOW = Instant.parse("2026-10-07T09:00:00Z");

    @Autowired
    private SummaryRepository summaryRepository;

    @Autowired
    private DataSource dataSource;

    private JdbcTemplate jdbc;

    @BeforeEach
    void setUp() {
        this.jdbc = new JdbcTemplate(dataSource);
        jdbc.update("DELETE FROM summaries");
    }

    @Test
    void searchIds_findsByWord() {
        summaryRepository.insert(row("sum-trip", "Обсудили командировку в Казань на две недели"));
        summaryRepository.insert(row("sum-other", "Настроили резервное копирование"));

        List<String> ids = summaryRepository.searchIds("командировку", 10);

        assertEquals(List.of("sum-trip"), ids);
    }

    @Test
    void searchIds_ranksByRelevance() {
        summaryRepository.insert(row("sum-rich",
                "командировка командировка командировка детали поездки"));
        // FTS5 не делает стемминг: формы слова должны совпадать с запросом.
        summaryRepository.insert(row("sum-poor",
                "встреча, между делом упомянули командировка и всё"));

        List<String> ids = summaryRepository.searchIds("командировка", 10);

        assertEquals("sum-rich", ids.get(0));
        assertEquals(2, ids.size());
    }

    @Test
    void searchIds_respectsLimit() {
        summaryRepository.insert(row("sum-1", "командировка один"));
        summaryRepository.insert(row("sum-2", "командировка два"));

        assertEquals(1, summaryRepository.searchIds("командировка", 1).size());
    }

    @Test
    void searchIds_noMatch_returnsEmpty() {
        summaryRepository.insert(row("sum-1", "Обсудили отпуск"));

        assertTrue(summaryRepository.searchIds("командировка", 10).isEmpty());
    }

    @Test
    void searchIds_invalidFtsExpression_propagates() {
        summaryRepository.insert(row("sum-1", "Обсудили отпуск"));

        // Незакрытая кавычка — синтаксическая ошибка FTS5; подмены на LIKE нет (D-FAIL-FAST).
        assertThrows(RuntimeException.class,
                () -> summaryRepository.searchIds("\"незакрытая", 10));
    }

    @Test
    void searchIds_deletedSummaryDisappearsFromIndex() {
        summaryRepository.insert(row("sum-1", "Обсудили командировку"));
        summaryRepository.deleteById("sum-1");

        assertTrue(summaryRepository.searchIds("командировка", 10).isEmpty(),
                "триггер summaries_ad удалил запись из FTS5");
    }

    private static SummaryRow row(String summaryId, String content) {
        return new SummaryRow(summaryId, "s-1", null, "L1", "saved", 1,
                "hash-" + summaryId, NOW, "qwen2.5:7b-instruct", content,
                null, null, null, null, null, null);
    }
}
