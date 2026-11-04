package kavalex.remembrancer.services;

import kavalex.remembrancer.properties.RemembrancerProperties;
import kavalex.remembrancer.storage.KnowledgeRepository;
import kavalex.remembrancer.storage.KnowledgeRow;
import kavalex.remembrancer.storage.WorkspaceInitializer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Тесты {@link KnowledgeInitializer} (шаг 05-04, FR-K-01, I-33).
 *
 * <p>Проверяет идемпотентность инициализации, заполнение {@code commit_hash} только у
 * {@code self}, неизменность {@code review_after} при {@code refresh} и то, что обновление
 * шаблонов не трогает пользовательские знания.
 */
@ExtendWith(MockitoExtension.class)
class KnowledgeInitializerTest {

    @Mock
    private KnowledgeRepository knowledgeRepository;

    @Mock
    private EmbeddingService embeddingService;

    @Mock
    private WorkspaceInitializer workspaceInitializer;

    @Mock
    private GitCommitReader gitCommitReader;

    @Mock
    private ConcurrencyGuard concurrencyGuard;

    @TempDir
    Path workspace;

    private TransactionTemplate transactionTemplate;

    private KnowledgeInitializer initializer;

    private static final String COMMIT = "0123456789abcdef0123456789abcdef01234567";

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        RemembrancerProperties properties = new RemembrancerProperties(workspace.toString(), null, null,
                null, null, new RemembrancerProperties.Knowledge("3m"), null, null, null, null,
                null, null, null, null, null, null);
        transactionTemplate = new TransactionTemplate() {
            @Override
            public <T> T execute(TransactionCallback<T> action) {
                return action.doInTransaction(null);
            }
        };
        lenient().doAnswer(invocation -> ((Supplier<Object>) invocation.getArgument(0)).get())
                .when(concurrencyGuard).withWriteLock(any(Supplier.class));
        lenient().when(workspaceInitializer.getWorkspaceRoot()).thenReturn(workspace);
        lenient().when(embeddingService.embed(anyString())).thenReturn(new float[768]);
        initializer = new KnowledgeInitializer(
                knowledgeRepository, embeddingService, workspaceInitializer, gitCommitReader,
                properties, concurrencyGuard, transactionTemplate);
    }

    @Test
    void initializeIfEmpty_emptyTableInsertsOneRowPerCategory() {
        when(knowledgeRepository.countAll()).thenReturn(0L);
        when(gitCommitReader.currentCommit()).thenReturn(Optional.empty());

        int inserted = initializer.initializeIfEmpty();

        assertEquals(4, inserted);
        ArgumentCaptor<KnowledgeRow> captor = ArgumentCaptor.forClass(KnowledgeRow.class);
        verify(knowledgeRepository, times(4)).insert(captor.capture());
        List<String> categories = captor.getAllValues().stream().map(KnowledgeRow::category).toList();
        assertEquals(List.of("self", "tool", "repo", "general"), categories);
        for (KnowledgeRow row : captor.getAllValues()) {
            assertEquals(KnowledgeRow.SCOPE_GLOBAL, row.scope());
            assertEquals(KnowledgeInitializer.SOURCE_TEMPLATE, row.source());
            assertFalse(row.needsReview());
            assertNotNull(row.displayName());
            assertFalse(row.displayName().isBlank());
            assertFalse(row.slug().isBlank());
            assertTrue(row.knowledgeId().startsWith("kn-"));
            assertNotNull(row.reviewAfter(), "review_after = now + defaultReviewInterval");
            assertTrue(row.reviewAfter().isAfter(Instant.now()));
        }
    }

    @Test
    void initializeIfEmpty_nonEmptyTableInsertsNothing() {
        when(knowledgeRepository.countAll()).thenReturn(2L);

        int inserted = initializer.initializeIfEmpty();

        assertEquals(0, inserted);
        verify(knowledgeRepository, never()).insert(any());
    }

    @Test
    void initializeIfEmpty_commitHashWrittenOnlyForSelf() {
        when(knowledgeRepository.countAll()).thenReturn(0L);
        when(gitCommitReader.currentCommit()).thenReturn(Optional.of(COMMIT));

        initializer.initializeIfEmpty();

        ArgumentCaptor<KnowledgeRow> captor = ArgumentCaptor.forClass(KnowledgeRow.class);
        verify(knowledgeRepository, times(4)).insert(captor.capture());
        String selfId = captor.getAllValues().stream()
                .filter(row -> "self".equals(row.category()))
                .map(KnowledgeRow::knowledgeId)
                .findFirst()
                .orElseThrow();
        verify(knowledgeRepository).updateCommitHash(selfId, COMMIT);
        verify(knowledgeRepository, times(1)).updateCommitHash(anyString(), anyString());
    }

    @Test
    void initializeIfEmpty_noCommitDoesNotWriteHash() {
        when(knowledgeRepository.countAll()).thenReturn(0L);
        when(gitCommitReader.currentCommit()).thenReturn(Optional.empty());

        initializer.initializeIfEmpty();

        verify(knowledgeRepository, never()).updateCommitHash(anyString(), any());
    }

    @Test
    void refreshSelf_updatesContentKeepingReviewAfter() {
        KnowledgeRow existing = selfRow("## Роль\n\nстарое", Instant.parse("2027-01-01T00:00:00Z"));
        when(knowledgeRepository.findBySource(KnowledgeInitializer.SOURCE_TEMPLATE))
                .thenReturn(List.of(existing));
        when(gitCommitReader.currentCommit()).thenReturn(Optional.of(COMMIT));

        int updated = initializer.refreshSelf();

        assertEquals(1, updated);
        verify(knowledgeRepository).updateContent(eq(existing.knowledgeId()), anyString(), eq(existing.tags()), any(Instant.class));
        verify(knowledgeRepository).updateCommitHash(existing.knowledgeId(), COMMIT);
        verify(knowledgeRepository, never()).updateReview(anyString(), any(), org.mockito.ArgumentMatchers.anyBoolean());
    }

    @Test
    void refreshTemplates_skipsUserRows() {
        KnowledgeRow templateRow = selfRow("old", Instant.now().plus(Duration.ofDays(30)));
        KnowledgeRow userRow = new KnowledgeRow("kn-user", "general", KnowledgeRow.SCOPE_GLOBAL,
                "Пользовательское", "user-row", "текст", "1", null, Instant.now(), null, null, null,
                false, "user");
        when(knowledgeRepository.findBySource(KnowledgeInitializer.SOURCE_TEMPLATE))
                .thenReturn(List.of(templateRow, userRow));
        when(gitCommitReader.currentCommit()).thenReturn(Optional.empty());

        initializer.refreshTemplates();

        verify(knowledgeRepository, never()).updateContent(eq(userRow.knowledgeId()), anyString(), any(), any());
    }

    @Test
    void refreshTemplates_insertsMissingCategory() {
        when(knowledgeRepository.findBySource(KnowledgeInitializer.SOURCE_TEMPLATE)).thenReturn(List.of());
        when(gitCommitReader.currentCommit()).thenReturn(Optional.empty());

        int touched = initializer.refreshTemplates();

        assertEquals(4, touched);
        verify(knowledgeRepository, times(4)).insert(any(KnowledgeRow.class));
    }

    @Test
    void readTemplate_workspaceOverridesClasspath() throws Exception {
        Path knowledgeDir = workspace.resolve("knowledge");
        Files.createDirectories(knowledgeDir);
        Files.writeString(knowledgeDir.resolve("self.md"), "# Своё\n\nсодержимое");

        String template = initializer.readTemplate(KnowledgeCategory.SELF);

        assertEquals("# Своё\n\nсодержимое", template);
    }

    @Test
    void readTemplate_missingWorkspaceFileFallsBackToClasspath() {
        String template = initializer.readTemplate(KnowledgeCategory.TOOL);

        assertTrue(template.startsWith("#"), "шаблон из classpath начинается с заголовка");
    }

    @Test
    void extractDisplayName_usesFirstNonBlankLine() {
        assertEquals("Кто я", KnowledgeInitializer.extractDisplayName("\n\n# Кто я\n\nтекст"));
        assertEquals("Инструменты", KnowledgeInitializer.extractDisplayName("# Инструменты"));
        assertThrows(IllegalStateException.class, () -> KnowledgeInitializer.extractDisplayName("   \n\n"));
    }

    @Test
    void stripHeading_dropsTitleKeepsBody() {
        assertEquals("Тело", KnowledgeInitializer.stripHeading("# Заголовок\n\nТело"));
        assertEquals("", KnowledgeInitializer.stripHeading("# Только заголовок"));
    }

    private static KnowledgeRow selfRow(String content, Instant reviewAfter) {
        return new KnowledgeRow("kn-self", "self", KnowledgeRow.SCOPE_GLOBAL, "Кто я", "kto-ya",
                content, "1", null, Instant.now(), reviewAfter, null, null, false,
                KnowledgeInitializer.SOURCE_TEMPLATE);
    }
}
