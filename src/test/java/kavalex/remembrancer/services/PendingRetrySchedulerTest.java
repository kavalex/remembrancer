package kavalex.remembrancer.services;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.scheduling.TaskScheduler;

import java.time.Instant;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Проверки планировщика auto-retry (шаг 06-04).
 */
@ExtendWith(MockitoExtension.class)
class PendingRetrySchedulerTest {

    @Mock
    private PendingOperationsService pendingOperationsService;

    @Mock
    private ResourceMonitor resourceMonitor;

    @Mock
    private TaskScheduler scheduler;

    @Test
    void queueIsProcessedWhileLlmIsAvailable() {
        when(resourceMonitor.isLlmAvailable()).thenReturn(true);
        when(pendingOperationsService.processDue()).thenReturn(1);

        new PendingRetryScheduler(pendingOperationsService, resourceMonitor, scheduler).processDue();

        verify(pendingOperationsService).processDue();
    }

    @Test
    void queueIsNotProcessedWhileLlmIsUnavailable() {
        when(resourceMonitor.isLlmAvailable()).thenReturn(false);

        new PendingRetryScheduler(pendingOperationsService, resourceMonitor, scheduler).processDue();

        verify(pendingOperationsService, never()).processDue();
    }

    @Test
    void recoveryTriggersImmediateRetry() {
        new PendingRetryScheduler(pendingOperationsService, resourceMonitor, scheduler)
                .onLlmAvailabilityChanged(new LlmAvailabilityChanged(true));

        verify(scheduler).schedule(any(Runnable.class), any(Instant.class));
        verify(pendingOperationsService, never()).processDue();
    }

    @Test
    void outageDoesNotTriggerRetry() {
        new PendingRetryScheduler(pendingOperationsService, resourceMonitor, scheduler)
                .onLlmAvailabilityChanged(new LlmAvailabilityChanged(false));

        verify(scheduler, never()).schedule(any(Runnable.class), any(Instant.class));
    }

    @Test
    void schedulerErrorDoesNotBreakTheTick() {
        when(resourceMonitor.isLlmAvailable()).thenReturn(true);
        when(pendingOperationsService.processDue()).thenThrow(new IllegalStateException("boom"));

        new PendingRetryScheduler(pendingOperationsService, resourceMonitor, scheduler).processDue();

        verify(pendingOperationsService).processDue();
    }
}
