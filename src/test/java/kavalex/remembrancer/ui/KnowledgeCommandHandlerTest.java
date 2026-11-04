package kavalex.remembrancer.ui;

import javafx.application.Platform;
import kavalex.remembrancer.i18n.I18n;
import kavalex.remembrancer.services.EditEntity;
import kavalex.remembrancer.services.KnowledgeCategory;
import kavalex.remembrancer.services.KnowledgeInitializer;
import kavalex.remembrancer.services.KnowledgeService;
import kavalex.remembrancer.services.KnowledgeService.KnowledgeDetail;
import kavalex.remembrancer.services.KnowledgeService.KnowledgeRef;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.core.task.TaskExecutor;
import org.springframework.dao.EmptyResultDataAccessException;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Тесты команд {@code /knowledge *} (шаг 05-06, FR-K-09..FR-K-16).
 *
 * <p>Проверяется маршрутизация подкоманд, валидация аргументов, отсутствие прямого
 * доступа к БД (всё через сервисы) и неперсист ответов (I-22).
 */
@ExtendWith(MockitoExtension.class)
class KnowledgeCommandHandlerTest {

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

    @Mock
    private KnowledgeService knowledgeService;

    @Mock
    private KnowledgeInitializer knowledgeInitializer;

    @Mock
    private ChatView chatView;

    @Mock
    private I18n i18n;

    @Mock
    private EditCoordinator editCoordinator;

    @Mock
    private TaskExecutor executor;

    private KnowledgeCommandHandler handler;

    @BeforeEach
    void setUp() {
        handler = new KnowledgeCommandHandler(
                knowledgeService, knowledgeInitializer, chatView, i18n, editCoordinator, executor);
        lenient().when(i18n.get(anyString())).thenAnswer(call -> call.getArgument(0));
        lenient().when(i18n.get(anyString(), any())).thenAnswer(call ->
                call.getArgument(0) + ":" + call.getArgument(1));
        lenient().when(i18n.get(anyString(), any(), any())).thenAnswer(call ->
                call.getArgument(0) + ":" + call.getArgument(1) + ":" + call.getArgument(2));
    }

    private void executeInlineAndAwaitJfx() throws InterruptedException {
        CountDownLatch jfxLatch = new CountDownLatch(1);
        doAnswer(invocation -> {
            Runnable runnable = invocation.getArgument(0);
            runnable.run();
            try {
                Platform.runLater(jfxLatch::countDown);
                assertTrue(jfxLatch.await(5, TimeUnit.SECONDS),
                        "Platform.runLater не отработал в отведённое время");
            } catch (IllegalStateException ignored) {
                // Тулkit не поднялся — упавший verify() сообщит о причине.
            }
            return null;
        }).when(executor).execute(any(Runnable.class));
    }

    private static KnowledgeRef ref(String id, KnowledgeCategory category, boolean needsReview) {
        return new KnowledgeRef(id, category, "global", "Имя " + id,
                Instant.parse("2027-01-01T00:00:00Z"), needsReview);
    }

    @Test
    void bareCommand_showsCatalog() throws InterruptedException {
        when(knowledgeService.catalog(20)).thenReturn(List.of(
                ref("kn-1", KnowledgeCategory.SELF, false)));
        executeInlineAndAwaitJfx();

        assertTrue(handler.handle(parts("/knowledge")));

        verify(knowledgeService).catalog(20);
        verify(chatView).showInfo(anyString());
    }

    @Test
    void emptyCatalog_showsEmptyMessage() throws InterruptedException {
        when(knowledgeService.catalog(20)).thenReturn(List.of());
        executeInlineAndAwaitJfx();

        handler.handle(parts("/knowledge"));

        verify(chatView).showInfo("knowledge.empty");
    }

    @Test
    void add_createsSkeletonKnowledge() throws InterruptedException {
        when(knowledgeService.createRef(eq(KnowledgeCategory.SELF), eq("global"), eq("Моя роль"),
                eq(""), eq(null), eq("user")))
                .thenReturn(ref("kn-new", KnowledgeCategory.SELF, false));
        executeInlineAndAwaitJfx();

        handler.handle(parts("/knowledge add self Моя роль"));

        verify(chatView).showInfo(anyString());
        verify(editCoordinator).open(EditEntity.KNOWLEDGE, "kn-new");
    }

    @Test
    void add_unknownCategory_showsUsage() {
        handler.handle(parts("/knowledge add unknown foo"));

        verify(chatView).showError("knowledge.usage.add");
        verify(executor, never()).execute(any(Runnable.class));
    }

    @Test
    void add_missingArguments_showsUsage() {
        handler.handle(parts("/knowledge add self"));

        verify(chatView).showError("knowledge.usage.add");
    }

    @Test
    void selfCategory_listsByCategory() throws InterruptedException {
        when(knowledgeService.byCategory(KnowledgeCategory.SELF)).thenReturn(List.of());
        executeInlineAndAwaitJfx();

        handler.handle(parts("/knowledge self"));

        verify(knowledgeService).byCategory(KnowledgeCategory.SELF);
        verify(chatView).showInfo("knowledge.empty");
    }

    @Test
    void toolsCategory_listsByCategory() throws InterruptedException {
        when(knowledgeService.byCategory(KnowledgeCategory.TOOL)).thenReturn(List.of());
        executeInlineAndAwaitJfx();

        handler.handle(parts("/knowledge tools"));

        verify(knowledgeService).byCategory(KnowledgeCategory.TOOL);
    }

    @Test
    void staleEmpty_showsEmptyMessage() throws InterruptedException {
        when(knowledgeService.stale(20)).thenReturn(List.of());
        executeInlineAndAwaitJfx();

        handler.handle(parts("/knowledge stale"));

        verify(chatView).showInfo("knowledge.stale.empty");
    }

    @Test
    void open_existing_opensEditor() throws InterruptedException {
        KnowledgeDetail detail = new KnowledgeDetail("kn-1", KnowledgeCategory.REPO, "global",
                "Репозиторий", "текст", Instant.parse("2026-01-01T00:00:00Z"), null, false);
        when(knowledgeService.findDetail("kn-1")).thenReturn(Optional.of(detail));
        executeInlineAndAwaitJfx();

        handler.handle(parts("/knowledge open kn-1"));

        verify(editCoordinator).open(EditEntity.KNOWLEDGE, "kn-1");
        verify(chatView).showInfo(anyString());
    }

    @Test
    void open_missing_showsNotFound() throws InterruptedException {
        when(knowledgeService.findDetail("kn-missing")).thenReturn(Optional.empty());
        executeInlineAndAwaitJfx();

        handler.handle(parts("/knowledge open kn-missing"));

        verify(chatView).showError("knowledge.notFound:kn-missing");
        verify(editCoordinator, never()).open(any(), any());
    }

    @Test
    void verify_callsService() throws InterruptedException {
        executeInlineAndAwaitJfx();

        handler.handle(parts("/knowledge verify kn-1"));

        verify(knowledgeService).verify("kn-1");
    }

    @Test
    void verify_missing_showsNotFound() throws InterruptedException {
        doAnswer(invocation -> {
            throw new EmptyResultDataAccessException(1);
        }).when(knowledgeService).verify("kn-missing");
        executeInlineAndAwaitJfx();

        handler.handle(parts("/knowledge verify kn-missing"));

        verify(chatView).showError("knowledge.notFound:kn-missing");
    }

    @Test
    void postpone_parsesDuration() throws InterruptedException {
        executeInlineAndAwaitJfx();

        handler.handle(parts("/knowledge postpone kn-1 1y"));

        verify(knowledgeService).postpone("kn-1", Duration.ofDays(365));
    }

    @Test
    void postpone_invalidDuration_showsError() {
        handler.handle(parts("/knowledge postpone kn-1 2x"));

        verify(chatView).showError("knowledge.duration.invalid");
        verify(executor, never()).execute(any(Runnable.class));
    }

    @Test
    void postpone_missingArguments_showsUsage() {
        handler.handle(parts("/knowledge postpone kn-1"));

        verify(chatView).showError("knowledge.usage.postpone");
    }

    @Test
    void refreshSelf_callsInitializer() throws InterruptedException {
        when(knowledgeInitializer.refreshSelf()).thenReturn(1);
        executeInlineAndAwaitJfx();

        handler.handle(parts("/knowledge refresh self"));

        verify(knowledgeInitializer).refreshSelf();
    }

    @Test
    void refreshAll_callsRefreshTemplates() throws InterruptedException {
        when(knowledgeInitializer.refreshTemplates()).thenReturn(3);
        executeInlineAndAwaitJfx();

        handler.handle(parts("/knowledge refresh all"));

        verify(knowledgeInitializer).refreshTemplates();
    }

    @Test
    void refreshById_templateRow_isRefreshed() throws InterruptedException {
        when(knowledgeInitializer.refreshTemplate("kn-1")).thenReturn(true);
        executeInlineAndAwaitJfx();

        handler.handle(parts("/knowledge refresh kn-1"));

        verify(knowledgeInitializer).refreshTemplate("kn-1");
        verify(chatView).showInfo("knowledge.refreshed:kn-1");
    }

    @Test
    void refreshById_userRow_isDeferred() throws InterruptedException {
        when(knowledgeInitializer.refreshTemplate("kn-1")).thenReturn(false);
        executeInlineAndAwaitJfx();

        handler.handle(parts("/knowledge refresh kn-1"));

        verify(chatView).showInfo("knowledge.refresh.deferred");
    }

    @Test
    void refreshById_missing_showsNotFound() throws InterruptedException {
        when(knowledgeInitializer.refreshTemplate("kn-missing"))
                .thenThrow(new EmptyResultDataAccessException(1));
        executeInlineAndAwaitJfx();

        handler.handle(parts("/knowledge refresh kn-missing"));

        verify(chatView).showError("knowledge.notFound:kn-missing");
    }

    @Test
    void refresh_missingArguments_showsUsage() {
        handler.handle(parts("/knowledge refresh"));

        verify(chatView).showError("knowledge.usage.refresh");
    }

    @Test
    void from_missingArguments_showsUsage() {
        handler.handle(parts("/knowledge from ar-1"));

        verify(chatView).showError("knowledge.usage.from");
    }

    @Test
    void from_unknownCategory_showsUsage() {
        handler.handle(parts("/knowledge from ar-1 nope X"));

        verify(chatView).showError("knowledge.usage.from");
    }

    @Test
    void from_success_showsPromotedId() throws InterruptedException {
        when(knowledgeService.promoteFromArtifact(eq("ar-1"), eq(KnowledgeCategory.SELF), eq("Моя роль")))
                .thenReturn("kn-42");
        executeInlineAndAwaitJfx();

        handler.handle(parts("/knowledge from ar-1 self Моя роль"));

        verify(chatView).showInfo("knowledge.promoted:kn-42");
    }

    @Test
    void from_withoutDisplayName_passesNull() throws InterruptedException {
        when(knowledgeService.promoteFromArtifact("ar-1", KnowledgeCategory.REPO, null))
                .thenReturn("kn-43");
        executeInlineAndAwaitJfx();

        handler.handle(parts("/knowledge from ar-1 repo"));

        verify(chatView).showInfo("knowledge.promoted:kn-43");
    }

    @Test
    void from_missingArtifact_showsNotFound() throws InterruptedException {
        when(knowledgeService.promoteFromArtifact("ar-1", KnowledgeCategory.GENERAL, "X"))
                .thenThrow(new EmptyResultDataAccessException(1));
        executeInlineAndAwaitJfx();

        handler.handle(parts("/knowledge from ar-1 general X"));

        verify(chatView).showError("knowledge.notFound:ar-1");
    }

    @Test
    void from_serviceFailure_showsError() throws InterruptedException {
        when(knowledgeService.promoteFromArtifact("ar-1", KnowledgeCategory.GENERAL, "X"))
                .thenThrow(new IllegalArgumentException("плохое имя"));
        executeInlineAndAwaitJfx();

        handler.handle(parts("/knowledge from ar-1 general X"));

        verify(chatView).showError("knowledge.from.error:плохое имя");
    }

    @Test
    void unknownSubcommand_showsGenericUsage() {
        handler.handle(parts("/knowledge nope"));

        verify(chatView).showError("knowledge.usage.generic");
    }

    @Test
    void serviceFailure_logsAndShowsError() throws InterruptedException {
        when(knowledgeService.catalog(20)).thenThrow(new IllegalStateException("boom"));
        executeInlineAndAwaitJfx();

        handler.handle(parts("/knowledge"));

        verify(chatView).showError("knowledge.error:boom");
    }

    private static String[] parts(String command) {
        return command.split("\\s+");
    }
}
