package kavalex.remembrancer.ui;

import javafx.application.Platform;
import kavalex.remembrancer.i18n.I18n;
import kavalex.remembrancer.services.PendingOperationNotice;
import kavalex.remembrancer.services.PendingOperationsService;
import kavalex.remembrancer.storage.PendingOperationRow;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.core.task.TaskExecutor;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Тесты команд очереди отложенных операций (шаг 06-05):
 * {@code /pending}, {@code /retry <id>}, {@code /retry all}, {@code /cancel <id>}.
 */
@ExtendWith(MockitoExtension.class)
class PendingCommandHandlerTest {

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
    private PendingOperationsService pendingOperationsService;

    @Mock
    private ChatView chatView;

    @Mock
    private I18n i18n;

    @Mock
    private TaskExecutor executor;

    private PendingCommandHandler handler;

    @BeforeEach
    void setUp() {
        lenient().when(i18n.get(anyString())).thenAnswer(call -> call.getArgument(0));
        // get(key, args...) — varargs: возвращаем ключ и подставленные значения,
        // чтобы в выводе были видны идентификатор операции и её статус.
        // Mockito.packaging varargs: аргумент方法可以 прийти как Object[],
        // так и отдельными значениями — разбираем оба вида, иначе на FX-потоке
        // падал ClassCastException и ответ команды не показывался.
        lenient().when(i18n.get(anyString(), any(Object[].class))).thenAnswer(call -> {
            StringBuilder sb = new StringBuilder(call.getArgument(0));
            Object[] args = call.getArguments();
            for (int i = 1; i < args.length; i++) {
                Object arg = args[i];
                if (arg instanceof Object[] array) {
                    for (Object value : array) {
                        sb.append(' ').append(value);
                    }
                } else {
                    sb.append(' ').append(arg);
                }
            }
            return sb.toString();
        });
        lenient().doAnswer(invocation -> {
            Runnable runnable = invocation.getArgument(0);
            runnable.run();
            return null;
        }).when(executor).execute(any(Runnable.class));
        handler = new PendingCommandHandler(pendingOperationsService, chatView, i18n, executor);
    }

    @Test
    void unknownCommandIsNotHandled() {
        assertFalse(handler.handle(new String[]{"/unknown"}));
    }

    @Test
    void emptyQueueIsReported() throws Exception {
        when(pendingOperationsService.list()).thenReturn(List.of());

        assertTrue(handler.handle(new String[]{"/pending"}));
        awaitJfx();

        verify(chatView).showInfo("pending.empty");
    }

    @Test
    void queueIsShownWithIdentifierAndStatus() throws Exception {
        when(pendingOperationsService.list()).thenReturn(List.of(new PendingOperationRow(
                "po-1", "summarize", "sess-1", "sess-1",
                Instant.parse("2026-12-01T10:00:00Z"), 2,
                Instant.parse("2026-12-01T10:00:00Z"), "ollama недоступна",
                Instant.parse("2026-12-01T10:05:00Z"), "pending")));

        assertTrue(handler.handle(new String[]{"/pending"}));
        awaitJfx();

        ArgumentCaptor<String> captor = ArgumentCaptor.forClass(String.class);
        verify(chatView).showInfo(captor.capture());
        String text = captor.getValue();
        assertTrue(text.contains("po-1"), "идентификатор операции показан: " + text);
        assertTrue(text.contains("summarize"), "тип операции показан: " + text);
        assertTrue(text.contains("ollama недоступна"), "текст ошибки показан: " + text);
    }

    @Test
    void retryByIdCallsService() throws Exception {
        when(pendingOperationsService.retry("po-1")).thenReturn(true);

        assertTrue(handler.handle(new String[]{"/retry", "po-1"}));
        awaitJfx();

        verify(pendingOperationsService).retry("po-1");
        verify(chatView).showInfo(argThat(text -> text.startsWith("pending.retry.done")));
    }

    @Test
    void retryAllCallsService() throws Exception {
        when(pendingOperationsService.retryAll()).thenReturn(3);

        assertTrue(handler.handle(new String[]{"/retry", "all"}));
        awaitJfx();

        verify(pendingOperationsService).retryAll();
        verify(pendingOperationsService, never()).retry(anyString());
    }

    @Test
    void cancelCallsService() throws Exception {
        when(pendingOperationsService.cancel("po-1")).thenReturn(true);

        assertTrue(handler.handle(new String[]{"/cancel", "po-1"}));
        awaitJfx();

        verify(pendingOperationsService).cancel("po-1");
        verify(chatView).showInfo(argThat(text -> text.startsWith("pending.cancel.done")));
    }

    @Test
    void missingArgumentShowsUsage() {
        assertTrue(handler.handle(new String[]{"/retry"}));
        verify(chatView).showError("pending.usage");
        verify(pendingOperationsService, never()).retry(anyString());
    }

    @Test
    void unknownOperationIsReported() throws Exception {
        when(pendingOperationsService.retry("po-404")).thenReturn(false);

        assertTrue(handler.handle(new String[]{"/retry", "po-404"}));
        awaitJfx();

        verify(chatView).showInfo(argThat(text -> text.startsWith("pending.retry.notfound")));
    }

    @Test
    void enqueueNoticeIsShownInChat() throws Exception {
        handler.onNotice(PendingOperationNotice.enqueued(operation("po-1", "pending"), java.time.Instant.parse("2026-12-01T10:00:00Z")));

        awaitJfx();

        verify(chatView).showInfo(argThat(text -> text.startsWith("pending.notice.enqueued")));
    }

    @Test
    void failureNoticeIsShownAsError() throws Exception {
        handler.onNotice(PendingOperationNotice.failed(operation("po-1", "failed"), java.time.Instant.parse("2026-12-01T10:00:00Z")));

        awaitJfx();

        verify(chatView).showError(argThat(text -> text.startsWith("pending.notice.failed")));
    }

    @Test
    void startupNoticeCountsNonCancelledOperations() throws Exception {
        when(pendingOperationsService.list()).thenReturn(List.of(
                operation("po-1", "failed"), operation("po-2", "cancelled")));

        handler.onMainWindowReady(null);
        awaitJfx();

        verify(chatView).showInfo(argThat(text -> text.startsWith("pending.startup")));
    }

    private PendingOperationRow operation(String id, String status) {
        return new PendingOperationRow(id, "summarize", "sess-1", "sess-1",
                Instant.parse("2026-12-01T10:00:00Z"), 1,
                Instant.parse("2026-12-01T10:00:00Z"), null,
                Instant.parse("2026-12-01T10:01:00Z"), status);
    }

    private void awaitJfx() throws InterruptedException {
        CountDownLatch latch = new CountDownLatch(1);
        Platform.runLater(latch::countDown);
        assertTrue(latch.await(5, TimeUnit.SECONDS), "Platform.runLater не отработал вовремя");
    }
}
