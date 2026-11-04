package kavalex.remembrancer.services;

import kavalex.remembrancer.properties.RemembrancerProperties;
import kavalex.remembrancer.services.ArtifactService.ArtifactDetail;
import kavalex.remembrancer.storage.KnowledgeRepository;
import kavalex.remembrancer.storage.KnowledgeRow;
import kavalex.remembrancer.storage.TopicRepository;
import kavalex.remembrancer.storage.TopicRow;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit-тесты {@link KnowledgeService} (шаг 05-03).
 */
@ExtendWith(MockitoExtension.class)
class KnowledgeServiceTest {

    @Mock
    private KnowledgeRepository knowledgeRepository;
    @Mock
    private TopicRepository topicRepository;
    @Mock
    private ArtifactService artifactService;
    @Mock
    private EmbeddingService embeddingService;
    @Mock
    private RemembrancerProperties properties;
    @Mock
    private ConcurrencyGuard concurrencyGuard;

    private KnowledgeService service;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        TransactionTemplate transactionTemplate = new TransactionTemplate() {
            @Override
            public <T> T execute(TransactionCallback<T> action) {
                return action.doInTransaction(null);
            }
        };
        lenient().when(properties.knowledge()).thenReturn(new RemembrancerProperties.Knowledge("3m"));
        lenient().when(embeddingService.embed(anyString())).thenReturn(new float[768]);
        lenient().doAnswer(invocation -> {
            Supplier<Object> supplier = invocation.getArgument(0);
            return supplier.get();
        }).when(concurrencyGuard).withWriteLock(any(Supplier.class));
        service = new KnowledgeService(knowledgeRepository, topicRepository, artifactService,
                embeddingService, properties, concurrencyGuard, transactionTemplate);
    }

    // --- create ---

    @Test
    void create_insertsRowInsideOneTransaction() {
        when(topicRepository.findById("payments")).thenReturn(Optional.of(
                TopicRow.active("payments", "Платежи", null)));
        when(knowledgeRepository.findBySlug(eq("payments"), anyString())).thenReturn(Optional.empty());

        KnowledgeRow row = service.create(KnowledgeCategory.REPO, "payments", "Сборка проекта",
                "Тело знания", null, "user");

        ArgumentCaptor<KnowledgeRow> captor = ArgumentCaptor.forClass(KnowledgeRow.class);
        verify(knowledgeRepository, times(1)).insert(captor.capture());
        KnowledgeRow inserted = captor.getValue();
        assertEquals(row.knowledgeId(), inserted.knowledgeId());
        assertTrue(inserted.knowledgeId().startsWith("kn-"));
        assertEquals(19, inserted.knowledgeId().length());
        assertEquals("repo", inserted.category());
        assertEquals("payments", inserted.scope());
        assertEquals("1", inserted.version());
        assertNull(inserted.commitHash(), "commit_hash заполняется только инициализатором у self");
        assertNull(inserted.tags());
        assertFalse(inserted.needsReview());
        assertEquals("user", inserted.source());
        assertEquals("sborka-proekta", inserted.slug());
    }

    @Test
    void create_allowsEmptyContent() {
        when(knowledgeRepository.findBySlug(anyString(), anyString())).thenReturn(Optional.empty());

        KnowledgeRow row = service.create(KnowledgeCategory.GENERAL, "global", "Заметка", "", null, "user");

        assertEquals("", row.content(), "пустой content — легальное состояние «создано, не заполнено»");
        verify(knowledgeRepository).insert(any(KnowledgeRow.class));
    }

    @Test
    void create_rejectsBlankDisplayName() {
        assertThrows(IllegalArgumentException.class,
                () -> service.create(KnowledgeCategory.SELF, "global", "  ", "x", null, "user"));
        verify(knowledgeRepository, never()).insert(any());
    }

    @Test
    void create_rejectsUnknownTopicScope() {
        when(topicRepository.findById("nope")).thenReturn(Optional.empty());

        assertThrows(IllegalArgumentException.class,
                () -> service.create(KnowledgeCategory.REPO, "nope", "Имя", "x", null, "user"));
        verify(knowledgeRepository, never()).insert(any());
    }

    @Test
    void create_nullScopeBecomesGlobal() {
        when(knowledgeRepository.findBySlug(anyString(), anyString())).thenReturn(Optional.empty());

        KnowledgeRow row = service.create(KnowledgeCategory.GENERAL, null, "Общее", "x", null, null);

        assertEquals(KnowledgeRow.SCOPE_GLOBAL, row.scope());
        assertEquals("user", row.source(), "source по умолчанию — user");
        verify(topicRepository, never()).findById(anyString());
    }

    @Test
    void create_reviewAfterDefaultsToThreeMonths() {
        when(knowledgeRepository.findBySlug(anyString(), anyString())).thenReturn(Optional.empty());
        Instant before = Instant.now();

        KnowledgeRow row = service.create(KnowledgeCategory.GENERAL, "global", "Имя", "x", null, "user");

        long days = ChronoUnit.DAYS.between(before, row.reviewAfter());
        assertTrue(days >= 89 && days <= 90, "3m = 90 дней, получено " + days);
    }

    @Test
    void create_slugCollisionAppendsSuffix() {
        when(knowledgeRepository.findBySlug("global", "zametka"))
                .thenReturn(Optional.of(row("kn-1", "Заметка")));
        when(knowledgeRepository.findBySlug("global", "zametka-2")).thenReturn(Optional.empty());

        KnowledgeRow created = service.create(KnowledgeCategory.GENERAL, "global", "Заметка", "x", null, "user");

        assertEquals("zametka-2", created.slug());
    }

    @Test
    void create_longSlugWithCollisionsStaysWithinFiftyChars() {
        String name = "Очень длинное имя знания которое заведомо длиннее пятидесяти символов";
        String base = KnowledgeService.slugFor(name);
        assertEquals(50, base.length());

        String second = base.substring(0, 48) + "-2";
        when(knowledgeRepository.findBySlug(eq("global"), anyString()))
                .thenAnswer(invocation -> {
                    String slug = invocation.getArgument(1);
                    if (slug.equals(base) || slug.equals(second)) {
                        return Optional.of(row("kn-x", name));
                    }
                    return Optional.empty();
                });

        KnowledgeRow created = service.create(KnowledgeCategory.GENERAL, "global", name, "x", null, "user");

        assertTrue(created.slug().length() <= 50, "slug ≤ 50: " + created.slug());
        assertTrue(created.slug().endsWith("-3"), "третий вариант: " + created.slug());
    }

    @Test
    void create_nameWithoutTransliterableCharsFailsWithDisplayName() {
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> service.create(KnowledgeCategory.GENERAL, "global", "🎉🎉🎉", "x", null, "user"));

        assertTrue(error.getMessage().contains("🎉🎉🎉"), "сообщение упоминает displayName");
        verify(knowledgeRepository, never()).insert(any());
    }

    // --- updateContent ---

    @Test
    void updateContent_rejectsBlankContent() {
        assertThrows(IllegalArgumentException.class, () -> service.updateContent("kn-1", "  "));
        verify(knowledgeRepository, never()).updateContent(anyString(), anyString(), any(), any());
    }

    @Test
    void updateContent_preservesExistingTags() {
        when(knowledgeRepository.findById("kn-1")).thenReturn(Optional.of(
                new KnowledgeRow("kn-1", "general", "global", "Имя", "imya", "old", "1",
                        null, Instant.now(), null, null, "[\"a\"]", false, "user")));
        when(knowledgeRepository.updateContent(eq("kn-1"), eq("new"), eq("[\"a\"]"), any()))
                .thenReturn(1);

        service.updateContent("kn-1", "new");

        verify(knowledgeRepository).updateContent(eq("kn-1"), eq("new"), eq("[\"a\"]"), any(Instant.class));
    }

    @Test
    void updateContent_missingRowThrows() {
        when(knowledgeRepository.findById("kn-missing")).thenReturn(Optional.empty());

        assertThrows(EmptyResultDataAccessException.class,
                () -> service.updateContent("kn-missing", "содержимое"));
    }

    // --- verify / postpone ---

    @Test
    void verify_setsReviewAfterAndClearsFlag() {
        when(knowledgeRepository.updateReview(eq("kn-1"), any(Instant.class), eq(false))).thenReturn(1);
        Instant before = Instant.now();

        service.verify("kn-1");

        ArgumentCaptor<Instant> captor = ArgumentCaptor.forClass(Instant.class);
        verify(knowledgeRepository).updateReview(eq("kn-1"), captor.capture(), eq(false));
        long days = ChronoUnit.DAYS.between(before, captor.getValue());
        assertTrue(days >= 89 && days <= 90, "verify ставит now + 3m, получено " + days);
    }

    @Test
    void verify_missingRowThrows() {
        when(knowledgeRepository.updateReview(eq("kn-x"), any(), anyBoolean())).thenReturn(0);

        assertThrows(EmptyResultDataAccessException.class, () -> service.verify("kn-x"));
    }

    @Test
    void postpone_oneYearAdds365Days() {
        when(knowledgeRepository.updateReview(eq("kn-1"), any(Instant.class), eq(false))).thenReturn(1);
        Instant before = Instant.now();

        service.postpone("kn-1", KnowledgeService.parseInterval("1y"));

        ArgumentCaptor<Instant> captor = ArgumentCaptor.forClass(Instant.class);
        verify(knowledgeRepository).updateReview(eq("kn-1"), captor.capture(), eq(false));
        long days = ChronoUnit.DAYS.between(before, captor.getValue());
        assertTrue(days >= 364 && days <= 365, "1y = 365 дней, получено " + days);
    }

    @Test
    void postpone_missingRowThrows() {
        when(knowledgeRepository.updateReview(eq("kn-x"), any(), anyBoolean())).thenReturn(0);

        assertThrows(EmptyResultDataAccessException.class,
                () -> service.postpone("kn-x", Duration.ofDays(30)));
    }

    // --- чтение ---

    @Test
    void findDetail_mapsRow() {
        Instant updated = Instant.parse("2026-02-01T10:00:00Z");
        when(knowledgeRepository.findById("kn-1")).thenReturn(Optional.of(
                new KnowledgeRow("kn-1", "self", "global", "Обо мне", "obo-mne", "текст", "1",
                        null, updated, updated, null, null, true, "template")));

        KnowledgeService.KnowledgeDetail detail = service.findDetail("kn-1").orElseThrow();

        assertEquals(KnowledgeCategory.SELF, detail.category());
        assertEquals("текст", detail.content());
        assertEquals(updated, detail.updated());
        assertTrue(detail.needsReview());
    }

    @Test
    void findDetail_missingIsEmpty() {
        when(knowledgeRepository.findById("kn-x")).thenReturn(Optional.empty());

        assertTrue(service.findDetail("kn-x").isEmpty());
    }

    @Test
    void catalog_limitsResults() {
        when(knowledgeRepository.findAll()).thenReturn(List.of(
                row("kn-1", "A"), row("kn-2", "B"), row("kn-3", "C")));

        assertEquals(2, service.catalog(2).size());
        assertEquals(3, service.catalog(20).size());
    }

    @Test
    void byCategory_usesDbValue() {
        when(knowledgeRepository.findByCategory("tool")).thenReturn(List.of(row("kn-1", "A")));

        List<KnowledgeService.KnowledgeRef> refs = service.byCategory(KnowledgeCategory.TOOL);

        assertEquals(1, refs.size());
        verify(knowledgeRepository).findByCategory("tool");
    }

    @Test
    void stale_usesNowAndLimit() {
        when(knowledgeRepository.findStale(any(Instant.class), eq(5)))
                .thenReturn(List.of(row("kn-1", "A")));

        assertEquals(1, service.stale(5).size());
    }

    @Test
    void commandHints_containsAllSubcommands() {
        assertEquals(List.of("add", "self", "tools", "stale", "open", "verify", "postpone", "from", "refresh"),
                service.commandHints());
    }

    // --- parseInterval ---

    @Test
    void parseInterval_supportsYearMonthWeek() {
        assertEquals(365, KnowledgeService.parseInterval("1y").toDays());
        assertEquals(180, KnowledgeService.parseInterval("6m").toDays());
        assertEquals(90, KnowledgeService.parseInterval("3m").toDays());
        assertEquals(30, KnowledgeService.parseInterval("1m").toDays());
        assertEquals(7, KnowledgeService.parseInterval("1w").toDays());
    }

    @Test
    void parseInterval_rejectsUnknownSuffix() {
        assertThrows(IllegalArgumentException.class, () -> KnowledgeService.parseInterval("2x"));
        assertThrows(IllegalArgumentException.class, () -> KnowledgeService.parseInterval("10d"));
        assertThrows(IllegalArgumentException.class, () -> KnowledgeService.parseInterval("5h"));
    }

    @Test
    void parseInterval_rejectsBadNumbers() {
        assertThrows(IllegalArgumentException.class, () -> KnowledgeService.parseInterval("m"));
        assertThrows(IllegalArgumentException.class, () -> KnowledgeService.parseInterval("0m"));
        assertThrows(IllegalArgumentException.class, () -> KnowledgeService.parseInterval(""));
    }

    private static KnowledgeRow row(String knowledgeId, String displayName) {
        return new KnowledgeRow(knowledgeId, "general", "global", displayName, "slug", "x", "1",
                null, Instant.now(), null, null, null, false, "user");
    }

    // --- promotion (шаг 05-07) ---

    private static ArtifactDetail artifact(String artifactId, String topicId, String content) {
        return new ArtifactDetail(artifactId, topicId, "note", "Заголовок артефакта", content,
                Instant.parse("2026-01-01T00:00:00Z"), Instant.parse("2026-01-01T00:00:00Z"));
    }

    @Test
    void promoteFromArtifact_missingArtifactThrows() {
        when(artifactService.findDetail("ar-missing")).thenReturn(Optional.empty());

        assertThrows(EmptyResultDataAccessException.class,
                () -> service.promoteFromArtifact("ar-missing", KnowledgeCategory.GENERAL, "X"));
        verify(knowledgeRepository, never()).insert(any());
    }

    @Test
    void promoteFromArtifact_inheritsTopicAndMarksNeedsReview() {
        when(artifactService.findDetail("ar-1"))
                .thenReturn(Optional.of(artifact("ar-1", "payments", "текст без ссылок")));
        when(topicRepository.findById("payments")).thenReturn(Optional.of(
                new kavalex.remembrancer.storage.TopicRow("payments", "Оплата",
                        null, Instant.parse("2026-01-01T00:00:00Z"), "active")));
        when(knowledgeRepository.findBySlug(eq("payments"), anyString())).thenReturn(Optional.empty());

        String knowledgeId = service.promoteFromArtifact("ar-1", KnowledgeCategory.REPO, "Моё знание");

        ArgumentCaptor<KnowledgeRow> captor = ArgumentCaptor.forClass(KnowledgeRow.class);
        verify(knowledgeRepository).insert(captor.capture());
        KnowledgeRow row = captor.getValue();
        assertTrue(knowledgeId.startsWith("kn-"));
        assertEquals("payments", row.scope());
        assertEquals("Моё знание", row.displayName());
        assertEquals("artifact:ar-1", row.source());
        assertTrue(row.needsReview());
        assertNotNull(row.reviewAfter());
        assertNull(row.sources());
        assertEquals("текст без ссылок", row.content());
    }

    @Test
    void promoteFromArtifact_nullDisplayNameUsesArtifactTitle() {
        when(artifactService.findDetail("ar-1"))
                .thenReturn(Optional.of(artifact("ar-1", null, "текст")));
        when(knowledgeRepository.findBySlug(eq("global"), anyString())).thenReturn(Optional.empty());

        service.promoteFromArtifact("ar-1", KnowledgeCategory.GENERAL, null);

        ArgumentCaptor<KnowledgeRow> captor = ArgumentCaptor.forClass(KnowledgeRow.class);
        verify(knowledgeRepository).insert(captor.capture());
        assertEquals("Заголовок артефакта", captor.getValue().displayName());
        assertEquals("global", captor.getValue().scope());
    }

    @Test
    void promoteFromArtifact_extractsDedupedUrls() {
        when(artifactService.findDetail("ar-1")).thenReturn(Optional.of(artifact("ar-1", null,
                "см. https://a.example/1 и https://b.example/2, повтор https://a.example/1.")));
        when(knowledgeRepository.findBySlug(eq("global"), anyString())).thenReturn(Optional.empty());

        service.promoteFromArtifact("ar-1", KnowledgeCategory.GENERAL, "X");

        ArgumentCaptor<KnowledgeRow> captor = ArgumentCaptor.forClass(KnowledgeRow.class);
        verify(knowledgeRepository).insert(captor.capture());
        assertEquals("[\"https://a.example/1\",\"https://b.example/2\"]", captor.getValue().sources());
    }

    @Test
    void promoteFromArtifact_doesNotTouchArtifact() {
        when(artifactService.findDetail("ar-1")).thenReturn(Optional.of(artifact("ar-1", null, "текст")));
        when(knowledgeRepository.findBySlug(eq("global"), anyString())).thenReturn(Optional.empty());

        service.promoteFromArtifact("ar-1", KnowledgeCategory.GENERAL, "X");

        verify(artifactService, never()).delete(anyString());
        verify(artifactService, never()).reassign(anyString(), any());
    }

    @Test
    void extractSources_returnsNullWithoutUrls() {
        assertNull(KnowledgeService.extractSources("нет ссылок"));
        assertNull(KnowledgeService.extractSources(""));
        assertNull(KnowledgeService.extractSources(null));
    }

    @Test
    void extractSources_capsAtTwenty() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 30; i++) {
            sb.append("https://example.com/").append(i).append(' ');
        }

        String sources = KnowledgeService.extractSources(sb.toString());

        assertEquals(20, sources.split(",").length);
    }

    // --- индексация (шаг 05-08, I-17) ---

    @Test
    void create_embedsBeforeTakingWriteLock() {
        when(knowledgeRepository.findBySlug(eq("global"), anyString())).thenReturn(Optional.empty());

        service.create(KnowledgeCategory.GENERAL, "global", "Сборка", "Тело", null, "user");

        InOrder order = inOrder(embeddingService, concurrencyGuard);
        order.verify(embeddingService).embed("Сборка\n\nТело");
        order.verify(concurrencyGuard).withWriteLock(any(Supplier.class));
    }

    @Test
    void create_storesVectorInsideTransaction() {
        when(knowledgeRepository.findBySlug(eq("global"), anyString())).thenReturn(Optional.empty());

        KnowledgeRow row = service.create(KnowledgeCategory.GENERAL, "global", "Сборка", "Тело", null, "user");

        verify(embeddingService).storeKnowledgeEmbedding(eq(row.knowledgeId()), any(float[].class));
    }

    @Test
    void create_emptyContentIndexesDisplayName() {
        when(knowledgeRepository.findBySlug(eq("global"), anyString())).thenReturn(Optional.empty());

        KnowledgeRow row = service.create(KnowledgeCategory.GENERAL, "global", "Новое знание", "", null, "user");

        assertEquals("", row.content());
        verify(embeddingService).embed("Новое знание");
    }

    @Test
    void updateContent_recomputesEmbedding() {
        when(knowledgeRepository.findById("kn-1")).thenReturn(Optional.of(row("kn-1", "Имя")));
        when(knowledgeRepository.updateContent(eq("kn-1"), eq("Новое"), any(), any(Instant.class)))
                .thenReturn(1);

        service.updateContent("kn-1", "Новое");

        verify(embeddingService).embed("Имя\n\nНовое");
        verify(embeddingService).storeKnowledgeEmbedding(eq("kn-1"), any(float[].class));
    }

    @Test
    void delete_removesVectorAndRowInOneTransaction() {
        when(knowledgeRepository.deleteById("kn-1")).thenReturn(1);

        service.delete("kn-1");

        InOrder order = inOrder(embeddingService, knowledgeRepository);
        order.verify(embeddingService).deleteKnowledgeEmbedding("kn-1");
        order.verify(knowledgeRepository).deleteById("kn-1");
    }

    @Test
    void delete_missingRowThrows() {
        when(knowledgeRepository.deleteById("kn-missing")).thenReturn(0);

        assertThrows(EmptyResultDataAccessException.class, () -> service.delete("kn-missing"));
    }

    @Test
    void indexText_usesDisplayNameForSkeleton() {
        KnowledgeRow skeleton = new KnowledgeRow("kn-1", "general", "global", "Имя", "slug", "",
                "1", null, Instant.now(), null, null, null, false, "user");

        assertEquals("Имя", KnowledgeService.indexText(skeleton));
    }

    @Test
    void indexText_joinsNameAndContent() {
        KnowledgeRow row = new KnowledgeRow("kn-1", "general", "global", "Имя", "slug", "Тело",
                "1", null, Instant.now(), null, null, null, false, "user");

        assertEquals("Имя\n\nТело", KnowledgeService.indexText(row));
    }
}
