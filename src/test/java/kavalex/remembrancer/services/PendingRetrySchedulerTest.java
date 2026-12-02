package kavalex.remembrancer.services;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.scheduling.TaskScheduler;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Проверки планировщика auto-retry (шаг 06-04, аудит фазы 06).
 */
@ExtendWith(MockitoExtension.class)
class PendingRetrySchedulerTest {

    private static final Instant NOW = Instant.parse("2026-12-01T10:00:00Z");

    @Mock
    private PendingOperationsService pendingOperationsService;

    @Mock
    private ResourceMonitor resourceMonitor;

    @Mock
    private TaskScheduler scheduler;

    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);

    private PendingRetryScheduler schedulerService() {
        return new PendingRetryScheduler(pendingOperationsService, resourceMonitor, scheduler, clock);
    }

    @Test
    void queueIsProcessedWhileLlmIsAvailable() {
        when(resourceMonitor.isLlmAvailable()).thenReturn(true);
        when(pendingOperationsService.processDue()).thenReturn(1);

        schedulerService().processDue();

        verify(pendingOperationsService).processDue();
    }

    @Test
    void queueIsNotProcessedWhileLlmIsUnavailable() {
        when(resourceMonitor.isLlmAvailable()).thenReturn(false);

        schedulerService().processDue();

        verify(pendingOperationsService, never()).processDue();
    }

    @Test
    void startSchedulesFirstTickAfterConfiguredPeriod() {
        schedulerService().start(Duration.ofSeconds(45));

        ArgumentCaptor<Instant> start = ArgumentCaptor.forClass(Instant.class);
        ArgumentCaptor<Duration> period = ArgumentCaptor.forClass(Duration.class);
        verify(scheduler).scheduleWithFixedDelay(any(Runnable.class), start.capture(), period.capture());
        assertEquals(NOW.plusSeconds(45), start.getValue());
        assertEquals(Duration.ofSeconds(45), period.getValue());
    }

    @Test
    void recoveryTriggersImmediateRetryAfterStart() {
        PendingRetryScheduler service = schedulerService();
        service.start(Duration.ofSeconds(30));

        service.onLlmAvailabilityChanged(new LlmAvailabilityChanged(true));

        verify(scheduler).schedule(any(Runnable.class), any(Instant.class));
        verify(pendingOperationsService, never()).processDue();
    }

    @Test
    void eventBeforeStartIsIgnored() {
        schedulerService().onLlmAvailabilityChanged(new LlmAvailabilityChanged(true));

        verify(scheduler, never()).schedule(any(Runnable.class), any(Instant.class));
    }

    @Test
    void outageDoesNotTriggerRetry() {
        PendingRetryScheduler service = schedulerService();
        service.start(Duration.ofSeconds(30));

        service.onLlmAvailabilityChanged(new LlmAvailabilityChanged(false));

        verify(scheduler, never()).schedule(any(Runnable.class), any(Instant.class));
    }

    @Test
    void schedulerErrorDoesNotBreakTheTick() {
        when(resourceMonitor.isLlmAvailable()).thenReturn(true);
        when(pendingOperationsService.processDue()).thenThrow(new IllegalStateException("boom"));

        schedulerService().processDue();

        verify(pendingOperationsService).processDue();
    }
}
