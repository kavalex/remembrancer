package kavalex.remembrancer.services;

import kavalex.remembrancer.properties.TestProperties;
import kavalex.remembrancer.storage.PendingOperationRepository;
import kavalex.remembrancer.storage.PendingOperationRow;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Проверки очереди отложенных операций (шаг 06-03, I-4, I-25, I-26).
 */
@ExtendWith(MockitoExtension.class)
class PendingOperationsServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-01T10:00:00Z");

    @Mock
    private PendingOperationRepository repository;

    @Mock
    private ApplicationEventPublisher eventPublisher;

    @Mock
    private PendingOperationHandler handler;

    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);

    private PendingOperationsService service(PendingOperationHandler... handlers) {
        return new PendingOperationsService(
                repository,
                TestProperties.defaults(),
                List.of(handlers),
                eventPublisher,
                clock);
    }

    private PendingOperationRow operation(int attempts, String status) {
        return operation("po-1", attempts, status);
    }

    private PendingOperationRow operation(String id, int attempts, String status) {
        return new PendingOperationRow(id, "summarize", "sess-1", "sess-1",
                NOW.minusSeconds(600), attempts, NOW.minusSeconds(300), null, NOW.minusSeconds(60), status);
    }

    /**
     * CAS-переходы по умолчанию успешны; конкретные тесты переопределяют результат.
     * После handle() сервис повторно читает статус — по умолчанию по-прежнему running.
     */
    @BeforeEach
    void setUp() {
        lenient().when(repository.findById("po-1"))
                .thenReturn(Optional.of(operation(1, "running")));
        lenient().when(repository.delete(anyString(), anyString())).thenReturn(1);
        lenient().when(repository.markRetry(anyString(), anyInt(), anyString(), any(), anyString()))
                .thenReturn(1);
        lenient().when(repository.markFailed(anyString(), anyInt(), anyString(), anyString()))
                .thenReturn(1);
        lenient().when(repository.scheduleManualRetry(anyString(), any(), anyList()))
                .thenReturn(1);
    }

    @Test
    void enqueueStartsFromFirstAttemptAndFirstBackoff() {
        String id = service().enqueue(PendingOperationType.SUMMARIZE, "sess-1", "sess-1");

        assertNotNull(id);
        ArgumentCaptor<PendingOperationRow> captor = ArgumentCaptor.forClass(PendingOperationRow.class);
        verify(repository).insert(captor.capture());
        PendingOperationRow row = captor.getValue();
        assertEquals(1, row.attempts(), "попытки считаются с 1 (I-25)");
        assertEquals("pending", row.status());
        assertEquals(NOW.plusSeconds(60), row.nextRetry(), "первая попытка — через минуту");
        assertEquals(NOW, row.lastAttempt());
    }

    @Test
    void successfulOperationIsRemovedFromQueue() {
        when(repository.findDue(any())).thenReturn(List.of(operation(1, "pending")));
        when(repository.markRunning(anyString(), any())).thenReturn(1);
        when(handler.type()).thenReturn(PendingOperationType.SUMMARIZE);

        int processed = service(handler).processDue();

        assertEquals(1, processed);
        verify(handler).handle(any());
        verify(repository).delete("po-1", "running");
        verify(repository, never()).markRetry(anyString(), anyInt(), anyString(), any(), anyString());
    }

    @Test
    void firstFailureIncrementsAttemptsAndWaitsFiveMinutes() {
        when(repository.findDue(any())).thenReturn(List.of(operation(1, "pending")));
        when(repository.markRunning(anyString(), any())).thenReturn(1);
        when(handler.type()).thenReturn(PendingOperationType.SUMMARIZE);
        doThrow(new IllegalStateException("ollama недоступна")).when(handler).handle(any());

        service(handler).processDue();

        verify(repository).markRetry(eq("po-1"), eq(2), anyString(), eq(NOW.plusSeconds(300)), eq("running"));
        verify(repository, never()).markFailed(anyString(), anyInt(), anyString(), anyString());
    }

    @Test
    void thirdFailureWaitsOneHour() {
        when(repository.findDue(any())).thenReturn(List.of(operation(3, "pending")));
        when(repository.markRunning(anyString(), any())).thenReturn(1);
        when(handler.type()).thenReturn(PendingOperationType.SUMMARIZE);
        doThrow(new IllegalStateException("ollama недоступна")).when(handler).handle(any());

        service(handler).processDue();

        verify(repository).markRetry(eq("po-1"), eq(4), anyString(), eq(NOW.plusSeconds(3600)), eq("running"));
    }

    @Test
    void fourthFailureMarksOperationFailed() {
        when(repository.findDue(any())).thenReturn(List.of(operation(4, "pending")));
        when(repository.markRunning(anyString(), any())).thenReturn(1);
        when(handler.type()).thenReturn(PendingOperationType.SUMMARIZE);
        doThrow(new IllegalStateException("ollama недоступна")).when(handler).handle(any());

        service(handler).processDue();

        verify(repository).markFailed(eq("po-1"), eq(4), anyString(), eq("running"));
        verify(repository, never()).markRetry(anyString(), anyInt(), anyString(), any(), anyString());
    }

    @Test
    void permanentFailureDoesNotConsumeRemainingAttempts() {
        when(repository.findDue(any())).thenReturn(List.of(operation(1, "pending")));
        when(repository.markRunning(anyString(), any())).thenReturn(1);
        when(handler.type()).thenReturn(PendingOperationType.SUMMARIZE);
        doThrow(new PermanentOperationException("нет реплик")).when(handler).handle(any());

        service(handler).processDue();

        verify(repository).markFailed(eq("po-1"), eq(1), anyString(), eq("running"));
        verify(repository, never()).markRetry(anyString(), anyInt(), anyString(), any(), anyString());
    }

    @Test
    void operationWithoutHandlerIsFailedImmediately() {
        when(repository.findDue(any())).thenReturn(List.of(operation(1, "pending")));
        when(repository.markRunning(anyString(), any())).thenReturn(1);

        service().processDue();

        verify(repository).markFailed(eq("po-1"), eq(1), anyString(), eq("running"));
    }

    @Test
    void operationAlreadyTakenByAnotherThreadIsSkipped() {
        when(repository.findDue(any())).thenReturn(List.of(operation(1, "pending")));
        when(repository.markRunning(anyString(), any())).thenReturn(0);
        when(handler.type()).thenReturn(PendingOperationType.SUMMARIZE);

        int processed = service(handler).processDue();

        assertEquals(0, processed);
        verify(handler, never()).handle(any());
    }

    @Test
    void manualRetryRestartsAttemptCounter() {
        when(repository.findById("po-1")).thenReturn(Optional.of(operation(4, "failed")));
        when(repository.scheduleManualRetry(anyString(), any(), anyList())).thenReturn(1);

        boolean retried = service().retry("po-1");

        assertTrue(retried);
        verify(repository).scheduleManualRetry("po-1", NOW, List.of("pending", "failed"));
    }

    @Test
    void cancelledOperationCannotBeRetried() {
        when(repository.findById("po-1")).thenReturn(Optional.of(operation(1, "cancelled")));

        assertFalse(service().retry("po-1"));
        verify(repository, never()).scheduleManualRetry(anyString(), any(), anyList());
    }

    @Test
    void retryAllSkipsCancelledOperations() {
        when(repository.findAll()).thenReturn(List.of(
                operation(1, "failed"),
                operation(1, "cancelled")));
        when(repository.scheduleManualRetry(anyString(), any(), anyList())).thenReturn(1);

        int count = service().retryAll();

        assertEquals(1, count);
        verify(repository).scheduleManualRetry("po-1", NOW, List.of("pending", "failed"));
        verify(repository, never()).scheduleManualRetry(eq("po-2"), any(), anyList());
    }

    @Test
    void runningOperationCannotBeRetriedManually() {
        when(repository.findById("po-1")).thenReturn(Optional.of(operation(1, "running")));

        assertFalse(service().retry("po-1"));
        verify(repository, never()).scheduleManualRetry(anyString(), any(), anyList());
    }

    @Test
    void retryAllSkipsRunningOperations() {
        when(repository.findAll()).thenReturn(List.of(
                operation("po-1", 1, "failed"),
                operation("po-2", 1, "cancelled"),
                operation("po-3", 1, "running")));

        assertEquals(1, service().retryAll());
        verify(repository).scheduleManualRetry(eq("po-1"), any(), anyList());
        verify(repository, never()).scheduleManualRetry(eq("po-3"), any(), anyList());
    }

    @Test
    void cancelMarksOperationCancelled() {
        when(repository.markCancelled("po-1")).thenReturn(1);

        assertTrue(service().cancel("po-1"));
        verify(repository).markCancelled("po-1");
    }

    @Test
    void interruptedOperationsReturnToQueueOnStartup() {
        when(repository.releaseRunning(any())).thenReturn(2);

        service().recoverInterruptedOperations();

        verify(repository).releaseRunning(NOW);
    }

    @Test
    void enqueueNotifiesChat() {
        service().enqueue(PendingOperationType.SUMMARIZE, "sess-1", "sess-1");

        assertNotice(PendingOperationNotice.Kind.ENQUEUED);
    }

    @Test
    void successfulRetryNotifiesChat() {
        when(repository.findDue(any())).thenReturn(List.of(operation(1, "pending")));
        when(repository.markRunning(anyString(), any())).thenReturn(1);
        when(handler.type()).thenReturn(PendingOperationType.SUMMARIZE);

        service(handler).processDue();

        assertNotice(PendingOperationNotice.Kind.COMPLETED);
    }

    @Test
    void exhaustedOperationNotifiesChat() {
        when(repository.findDue(any())).thenReturn(List.of(operation(4, "pending")));
        when(repository.markRunning(anyString(), any())).thenReturn(1);
        when(handler.type()).thenReturn(PendingOperationType.SUMMARIZE);
        doThrow(new IllegalStateException("ollama недоступна")).when(handler).handle(any());

        service(handler).processDue();

        assertNotice(PendingOperationNotice.Kind.FAILED);
    }

    @Test
    void cancelDuringExecutionSuppressesCompletionNotice() {
        when(repository.findDue(any())).thenReturn(List.of(operation(1, "pending")));
        when(repository.markRunning(anyString(), any())).thenReturn(1);
        when(handler.type()).thenReturn(PendingOperationType.SUMMARIZE);
        doAnswer(invocation -> {
            when(repository.findById("po-1")).thenReturn(Optional.of(operation(1, "cancelled")));
            return null;
        }).when(handler).handle(any());

        service(handler).processDue();

        verify(repository, never()).delete(anyString(), anyString());
        assertNoNotice(PendingOperationNotice.Kind.COMPLETED);
    }

    @Test
    void duplicateHandlersAreRejected() {
        when(handler.type()).thenReturn(PendingOperationType.SUMMARIZE);

        assertThrows(IllegalStateException.class, () -> service(handler, handler));
    }

    private void assertNoNotice(PendingOperationNotice.Kind kind) {
        ArgumentCaptor<Object> events = ArgumentCaptor.forClass(Object.class);
        verify(eventPublisher, atLeastOnce()).publishEvent(events.capture());
        assertTrue(events.getAllValues().stream()
                        .noneMatch(event -> event instanceof PendingOperationNotice notice
                                && notice.kind() == kind),
                "событие " + kind + " не должно публиковаться");
    }

    private void assertNotice(PendingOperationNotice.Kind kind) {
        ArgumentCaptor<Object> events = ArgumentCaptor.forClass(Object.class);
        verify(eventPublisher, atLeastOnce()).publishEvent(events.capture());
        assertTrue(events.getAllValues().stream()
                        .anyMatch(event -> event instanceof PendingOperationNotice notice
                                && notice.kind() == kind),
                "событие " + kind + " опубликовано для чата");
    }

    @Test
    void dialogIsNotAQueuableType() {
        for (PendingOperationType type : PendingOperationType.values()) {
            assertFalse("dialog".equals(type.dbValue()),
                    "диалог не ставится в очередь (I-22, D-DIALOG-NO-QUEUE)");
        }
    }
}
