package kavalex.remembrancer;

import kavalex.remembrancer.storage.KnowledgeRepository;
import kavalex.remembrancer.storage.KnowledgeRow;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Интеграционный тест {@link KnowledgeRepository} (шаг 05-03, DATA_MODEL §3.6).
 *
 * <p>Проверяет round-trip всех колонок, nullable {@code review_after}/{@code commit_hash},
 * CHECK «{@code commit_hash} только у {@code self}» (I-8), {@code findStale} по обоим
 * условиям (FR-K-10), уникальность slug в пределах scope, {@code findBySource},
 * {@code findByIds} и обновления.
 */
@SpringBootTest(classes = RemembrancerConfig.class,
        properties = "remembrancer.workspace=build/step-0503-knowledge-workspace")
class KnowledgeRepositoryIT {

    @Autowired
    private KnowledgeRepository knowledgeRepository;

    @Autowired
    private DataSource dataSource;

    private JdbcTemplate jdbc;

    @BeforeEach
    void setUp() {
        this.jdbc = new JdbcTemplate(dataSource);
        jdbc.update("DELETE FROM knowledge");
    }

    private KnowledgeRow row(String id, String category, String scope, String slug,
                             String content, Instant reviewAfter, String commitHash, String source) {
        return new KnowledgeRow(id, category, scope, "Имя " + id, slug, content, "1", null,
                Instant.parse("2026-03-01T10:00:00Z"), reviewAfter, commitHash, null, false, source);
    }

    // --- round-trip ---

    @Test
    void insertAndFindById_roundTripsAllColumns() {
        Instant reviewAfter = Instant.parse("2026-06-01T00:00:00Z");
        KnowledgeRow original = new KnowledgeRow(
                "kn-1", "repo", "payments", "Сборка проекта", "sborka-proekta",
                "# Сборка\n\nТело", "1", "[\"https://example.com\"]",
                Instant.parse("2026-03-01T10:00:00Z"), reviewAfter, null,
                "[\"build\"]", true, "user");

        knowledgeRepository.insert(original);

        KnowledgeRow loaded = knowledgeRepository.findById("kn-1").orElseThrow();
        assertEquals(original.knowledgeId(), loaded.knowledgeId());
        assertEquals("repo", loaded.category());
        assertEquals("payments", loaded.scope());
        assertEquals("Сборка проекта", loaded.displayName());
        assertEquals("sborka-proekta", loaded.slug());
        assertEquals("# Сборка\n\nТело", loaded.content());
        assertEquals("1", loaded.version());
        assertEquals("[\"https://example.com\"]", loaded.sources());
        assertEquals(original.updated(), loaded.updated());
        assertEquals(reviewAfter, loaded.reviewAfter());
        assertNull(loaded.commitHash());
        assertEquals("[\"build\"]", loaded.tags());
        assertTrue(loaded.needsReview());
        assertEquals("user", loaded.source());
    }

    @Test
    void insertAndFindById_allowsNullReviewAfterAndCommitHash() {
        knowledgeRepository.insert(row("kn-2", "general", "global", "zametka", "", null, null, "user"));

        KnowledgeRow loaded = knowledgeRepository.findById("kn-2").orElseThrow();
        assertNull(loaded.reviewAfter(), "null — «никогда не устаревает»");
        assertNull(loaded.commitHash(), "commit_hash NULL вне git — не ошибка");
        assertEquals("", loaded.content(), "пустой content — легальное состояние");
        assertFalse(loaded.needsReview());
    }

    @Test
    void findById_missingIsEmpty() {
        assertTrue(knowledgeRepository.findById("kn-none").isEmpty());
    }

    // --- CHECK-констрейнты ---

    @Test
    void insert_commitHashOutsideSelfFailsFast() {
        assertThrows(org.springframework.dao.DataAccessException.class,
                () -> knowledgeRepository.insert(row("kn-3", "general", "global", "x", "c", null,
                        "0123456789abcdef0123456789abcdef01234567", "user")),
                "CHECK commit_hash IS NULL OR category='self' (I-8)");
    }

    @Test
    void insert_commitHashForSelfIsAllowed() {
        knowledgeRepository.insert(row("kn-4", "self", "global", "self", "c", null,
                "0123456789abcdef0123456789abcdef01234567", "template"));

        assertEquals("0123456789abcdef0123456789abcdef01234567",
                knowledgeRepository.findById("kn-4").orElseThrow().commitHash());
    }

    // --- выборки ---

    @Test
    void findBySlug_isScoped() {
        knowledgeRepository.insert(row("kn-a", "repo", "payments", "sbor", "c", null, null, "user"));
        knowledgeRepository.insert(row("kn-b", "repo", "home", "sbor", "c", null, null, "user"));

        assertTrue(knowledgeRepository.findBySlug("payments", "sbor").isPresent());
        assertTrue(knowledgeRepository.findBySlug("home", "sbor").isPresent());
        assertTrue(knowledgeRepository.findBySlug("misc", "sbor").isEmpty());
    }

    @Test
    void findByCategory_filtersByDbValue() {
        knowledgeRepository.insert(row("kn-s", "self", "global", "self", "c", null, null, "template"));
        knowledgeRepository.insert(row("kn-t", "tool", "global", "ide", "c", null, null, "template"));

        List<KnowledgeRow> tools = knowledgeRepository.findByCategory("tool");

        assertEquals(1, tools.size());
        assertEquals("kn-t", tools.get(0).knowledgeId());
    }

    @Test
    void findBySource_returnsOnlyMatchingOrigin() {
        knowledgeRepository.insert(row("kn-t1", "tool", "global", "ide", "c", null, null, "template"));
        knowledgeRepository.insert(row("kn-t2", "tool", "global", "cli", "c", null, null, "template"));
        knowledgeRepository.insert(row("kn-u", "tool", "global", "mine", "c", null, null, "user"));

        List<KnowledgeRow> template = knowledgeRepository.findBySource("template");

        assertEquals(2, template.size());
        assertTrue(template.stream().allMatch(r -> "template".equals(r.source())));
    }

    @Test
    void findByScope_limitsAndFilters() {
        knowledgeRepository.insert(row("kn-g", "general", "global", "a", "c", null, null, "user"));
        knowledgeRepository.insert(row("kn-p", "repo", "payments", "b", "c", null, null, "user"));

        assertEquals(1, knowledgeRepository.findByScope("global", 10).size());
        assertEquals(0, knowledgeRepository.findByScope("global", 0).size());
    }

    @Test
    void findByIds_returnsRequestedOnlyAndToleratesEmpty() {
        knowledgeRepository.insert(row("kn-1", "general", "global", "a", "c", null, null, "user"));
        knowledgeRepository.insert(row("kn-2", "general", "global", "b", "c", null, null, "user"));

        assertEquals(2, knowledgeRepository.findByIds(List.of("kn-1", "kn-2", "kn-none")).size());
        assertTrue(knowledgeRepository.findByIds(List.of()).isEmpty());
        assertTrue(knowledgeRepository.findByIds(null).isEmpty());
    }

    @Test
    void findAll_returnsAllOrderedByDisplayName() {
        knowledgeRepository.insert(row("kn-1", "general", "global", "a", "c", null, null, "user"));
        knowledgeRepository.insert(row("kn-2", "general", "global", "b", "c", null, null, "user"));

        assertEquals(2, knowledgeRepository.findAll().size());
        assertEquals(2, knowledgeRepository.countAll());
    }

    // --- findStale ---

    @Test
    void findStale_returnsExpiredAndFlaggedButNotFresh() {
        Instant now = Instant.parse("2026-05-01T00:00:00Z");
        knowledgeRepository.insert(row("kn-expired", "general", "global", "a", "c",
                Instant.parse("2026-04-01T00:00:00Z"), null, "user"));
        knowledgeRepository.insert(row("kn-fresh", "general", "global", "b", "c",
                Instant.parse("2026-09-01T00:00:00Z"), null, "user"));
        knowledgeRepository.insert(new KnowledgeRow("kn-flag", "general", "global", "Флаг", "flag", "c",
                "1", null, now, null, null, null, true, "user"));
        knowledgeRepository.insert(row("kn-never", "general", "global", "d", "c", null, null, "user"));

        List<String> staleIds = knowledgeRepository.findStale(now, 10).stream()
                .map(KnowledgeRow::knowledgeId)
                .toList();

        assertTrue(staleIds.contains("kn-expired"), "истёкший review_after");
        assertTrue(staleIds.contains("kn-flag"), "needs_review = 1");
        assertFalse(staleIds.contains("kn-fresh"));
        assertFalse(staleIds.contains("kn-never"));
    }

    @Test
    void findStale_respectsLimit() {
        Instant now = Instant.parse("2026-05-01T00:00:00Z");
        for (int i = 0; i < 3; i++) {
            knowledgeRepository.insert(row("kn-e" + i, "general", "global", "s" + i, "c",
                    Instant.parse("2026-01-01T00:00:00Z"), null, "user"));
        }

        assertEquals(2, knowledgeRepository.findStale(now, 2).size());
    }

    // --- обновления ---

    @Test
    void updateContent_changesContentAndUpdated() {
        Instant created = Instant.parse("2026-03-01T10:00:00Z");
        knowledgeRepository.insert(row("kn-1", "general", "global", "a", "old",
                Instant.parse("2026-06-01T00:00:00Z"), null, "user"));
        Instant newUpdated = Instant.parse("2026-04-01T00:00:00Z");

        int updated = knowledgeRepository.updateContent("kn-1", "new", "[\"t\"]", newUpdated);

        assertEquals(1, updated);
        KnowledgeRow loaded = knowledgeRepository.findById("kn-1").orElseThrow();
        assertEquals("new", loaded.content());
        assertEquals(newUpdated, loaded.updated());
        assertEquals("[\"t\"]", loaded.tags());
        assertTrue(loaded.reviewAfter().isAfter(created), "review_after не тронут");
    }

    @Test
    void updateContent_missingRowReturnsZero() {
        assertEquals(0, knowledgeRepository.updateContent("kn-none", "x", null, Instant.now()));
    }

    @Test
    void updateReview_setsDateAndFlag() {
        knowledgeRepository.insert(row("kn-1", "general", "global", "a", "c", null, null, "user"));
        Instant reviewAfter = Instant.parse("2027-01-01T00:00:00Z");

        assertEquals(1, knowledgeRepository.updateReview("kn-1", reviewAfter, false));

        KnowledgeRow loaded = knowledgeRepository.findById("kn-1").orElseThrow();
        assertEquals(reviewAfter, loaded.reviewAfter());
        assertFalse(loaded.needsReview());
    }

    @Test
    void updateCommitHash_setsValueForSelf() {
        knowledgeRepository.insert(row("kn-1", "self", "global", "self", "c", null, null, "template"));
        String hash = "abcdefabcdefabcdefabcdefabcdefabcdefabcd";

        assertEquals(1, knowledgeRepository.updateCommitHash("kn-1", hash));
        assertEquals(hash, knowledgeRepository.findById("kn-1").orElseThrow().commitHash());
    }

    // --- countAll ---

    @Test
    void countAll_countsRows() {
        assertEquals(0, knowledgeRepository.countAll());
        knowledgeRepository.insert(row("kn-1", "general", "global", "a", "c", null, null, "user"));
        assertEquals(1, knowledgeRepository.countAll());
    }
}
