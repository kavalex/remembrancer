package kavalex.remembrancer.ui;

import javafx.application.Platform;
import kavalex.remembrancer.i18n.I18n;
import kavalex.remembrancer.services.BackupService;
import kavalex.remembrancer.services.PendingOperationsService;
import kavalex.remembrancer.services.RestoreService;
import kavalex.remembrancer.services.UserSettingsService;
import kavalex.remembrancer.storage.SessionRepository;
import kavalex.remembrancer.storage.WorkspaceInitializer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.core.task.TaskExecutor;

import java.nio.file.Path;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Команды профиля: {@code /backup}, {@code /restore}, {@code /profile}.
 *
 * <p>Проверяется главное правило двухфазного восстановления: подготовка разрешена
 * только при отсутствии незавершённой работы, а после неё приложение завершается.
 */
@ExtendWith(MockitoExtension.class)
class PortabilityCommandHandlerTest {

    private static final AtomicBoolean TOOLKIT_STARTED = new AtomicBoolean();

    @TempDir
    Path workspaceRoot;

    @Mock
    private BackupService backupService;
    @Mock
    private RestoreService restoreService;
    @Mock
    private UserSettingsService userSettingsService;
    @Mock
    private WorkspaceInitializer workspaceInitializer;
    @Mock
    private PendingOperationsService pendingOperationsService;
    @Mock
    private SessionRepository sessionRepository;
    @Mock
    private SessionLifecycleCoordinator sessionLifecycleCoordinator;
    @Mock
    private ChatView chatView;
    @Mock
    private I18n i18n;
    @Mock
    private TaskExecutor executor;

    private PortabilityCommandHandler handler;

    @BeforeAll
    static void startToolkit() throws InterruptedException {
        if (TOOLKIT_STARTED.compareAndSet(false, true)) {
            CountDownLatch latch = new CountDownLatch(1);
            try {
                Platform.startup(latch::countDown);
            } catch (IllegalStateException e) {
                latch.countDown();
            }
            latch.await();
        }
    }

    @BeforeEach
    void setUp() {
        lenient().when(i18n.get(anyString(), any())).thenAnswer(call -> call.getArgument(0));
        lenient().when(i18n.get(anyString())).thenAnswer(call -> call.getArgument(0));
        lenient().when(workspaceInitializer.getWorkspaceRoot()).thenReturn(workspaceRoot);
        lenient().doAnswer(call -> {
            ((Runnable) call.getArgument(0)).run();
            return null;
        }).when(executor).execute(any());
        handler = new PortabilityCommandHandler(backupService, restoreService,
                userSettingsService, workspaceInitializer, pendingOperationsService,
                sessionRepository, sessionLifecycleCoordinator, chatView, i18n, executor);
    }

    @Test
    void backupReportsCreatedArchive() throws Exception {
        Path archive = workspaceRoot.resolve("backups/profile.zip");
        when(backupService.createBackup(any())).thenReturn(archive);

        assertTrue(handler.handle(new String[]{"/backup"}));
        awaitJfx();

        verify(chatView).showInfo(argThat(text -> text.startsWith("profile.backup.done")));
    }

    @Test
    void backupWithoutArchivesUsesReducedOption() {
        when(backupService.createBackup(any())).thenReturn(workspaceRoot.resolve("p.zip"));

        handler.handle(new String[]{"/backup", "--no-archives"});

        verify(backupService).createBackup(
                argThat(options -> !options.includeArchives()));
    }

    @Test
    void restoreIsRefusedWhileSessionIsActive() throws Exception {
        when(sessionRepository.findActive()).thenReturn(Optional.of(
                new kavalex.remembrancer.storage.SessionRow("sess-1", Instant.EPOCH,
                        null, null, "qwen2.5:14b", 3, null, null, false)));

        handler.handle(new String[]{"/restore", "profile.zip"});
        awaitJfx();

        verify(chatView).showError(argThat(text -> text.startsWith("profile.restore.busy")));
        verify(restoreService, never()).prepare(any(), anyBoolean());
        verify(sessionLifecycleCoordinator, never()).requestSessionEnd(anyString());
    }

    @Test
    void successfulPrepareEndsTheSession() throws Exception {
        when(sessionRepository.findActive()).thenReturn(Optional.empty());
        when(pendingOperationsService.activeCount()).thenReturn(0);
        when(restoreService.prepare(any(), eq(false))).thenReturn(
                new RestoreService.Result(true, null, workspaceRoot.resolve("p.zip"), 3));

        handler.handle(new String[]{"/restore", "profile.zip"});
        awaitJfx();

        verify(chatView).showInfo(argThat(text -> text.startsWith("profile.restore.prepared")));
        verify(sessionLifecycleCoordinator).requestSessionEnd(anyString());
    }

    @Test
    void failedPrepareKeepsApplicationRunning() throws Exception {
        when(sessionRepository.findActive()).thenReturn(Optional.empty());
        when(pendingOperationsService.activeCount()).thenReturn(0);
        when(restoreService.prepare(any(), eq(false))).thenReturn(
                new RestoreService.Result(false, RestoreService.ERROR_CHECKSUM,
                        workspaceRoot.resolve("p.zip"), 0));

        handler.handle(new String[]{"/restore", "profile.zip"});
        awaitJfx();

        verify(chatView).showError(
                argThat(text -> text.startsWith(RestoreService.ERROR_CHECKSUM)));
        verify(sessionLifecycleCoordinator, never()).requestSessionEnd(anyString());
    }

    @Test
    void dryRunDoesNotStageAnything() throws Exception {
        when(restoreService.prepare(any(), eq(true))).thenReturn(
                new RestoreService.Result(true, null, workspaceRoot.resolve("p.zip"), 2));

        handler.handle(new String[]{"/restore", "profile.zip", "--dry-run"});
        awaitJfx();

        verify(chatView).showInfo(argThat(text -> text.startsWith("profile.restore.checked")));
        verify(restoreService, never()).prepare(any(), eq(false));
        verify(sessionLifecycleCoordinator, never()).requestSessionEnd(anyString());
    }

    @Test
    void profileShowsWorkspaceAndSettingsCount() throws Exception {
        when(userSettingsService.read()).thenReturn(Map.of("remembrancer.locale", "ru"));
        when(restoreService.isPending()).thenReturn(false);

        assertTrue(handler.handle(new String[]{"/profile"}));
        awaitJfx();

        verify(chatView).showInfo(argThat(text ->
                text.contains("profile.workspace") && text.contains("profile.settings.count")));
    }

    @Test
    void unknownCommandIsNotHandled() {
        assertFalse(handler.handle(new String[]{"/search", "query"}));
    }

    /** Ждёт, пока FX-поток выполнит все поставленные задачи (как в других UI-тестах). */
    private void awaitJfx() throws InterruptedException {
        CountDownLatch latch = new CountDownLatch(1);
        Platform.runLater(latch::countDown);
        assertTrue(latch.await(5, java.util.concurrent.TimeUnit.SECONDS),
                "Platform.runLater не отработал вовремя");
    }
}
