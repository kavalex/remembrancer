package kavalex.remembrancer.ui;

import kavalex.remembrancer.i18n.I18n;
import kavalex.remembrancer.services.GreetingService;
import kavalex.remembrancer.services.SessionEndService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.core.task.TaskExecutor;
import org.springframework.scheduling.TaskScheduler;

import java.time.Instant;
import java.util.concurrent.ScheduledFuture;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Тесты завершения приложения (05-audit-44).
 *
 * <p>Проверяется то, что нельзя увидеть в коде вызова: завершение сессии уходит на
 * {@code chatExecutor} (не на FX-поток), {@link ShutdownCompletedEvent} публикуется
 * <b>ровно один раз</b> при любом исходе (норма, сбой, watchdog), а стрим отменяется
 * до запуска фоновой работы.
 *
 * <p>FX-toolkit не требуется: координатор больше не трогает JavaFX напрямую —
 * {@code Platform.runLater} живёт в {@link MainWindow}.
 */
@ExtendWith(MockitoExtension.class)
class SessionLifecycleCoordinatorTest {

    @Mock
    private SessionEndService sessionEndService;
    @Mock
    private GreetingService greetingService;
    @Mock
    private ChatStreamCoordinator streamCoordinator;
    @Mock
    private ChatView chatView;
    @Mock
    private I18n i18n;
    @Mock
    private ApplicationEventPublisher eventPublisher;
    @Mock
    private TaskExecutor executor;
    @Mock
    private TaskScheduler scheduler;
    @Mock
    private ScheduledFuture<Object> watchdogFuture;

    private SessionLifecycleCoordinator coordinator() {
        return new SessionLifecycleCoordinator(sessionEndService, greetingService, streamCoordinator,
                chatView, i18n, eventPublisher, executor, scheduler);
    }

    /** Запускает сценарий закрытия окна; возвращает планировщик-заглушку watchdog'а. */
    private SessionLifecycleCoordinator startShutdown() {
        lenient().when(watchdogFuture.cancel(false)).thenReturn(true);
        doReturn(watchdogFuture).when(scheduler).schedule(any(Runnable.class), any(Instant.class));
        SessionLifecycleCoordinator coordinator = coordinator();
        coordinator.onShutdown(new ApplicationShutdownEvent(this));
        return coordinator;
    }

    /** Захватывает фоновую работу, не выполняя её: так проверяется асинхронность. */
    private Runnable captureExecutorTask() {
        ArgumentCaptor<Runnable> captor = ArgumentCaptor.forClass(Runnable.class);
        verify(executor).execute(captor.capture());
        return captor.getValue();
    }

    private Runnable captureWatchdogTask() {
        ArgumentCaptor<Runnable> captor = ArgumentCaptor.forClass(Runnable.class);
        verify(scheduler).schedule(captor.capture(), any(Instant.class));
        return captor.getValue();
    }

    @Test
    void onShutdown_defersSessionEndToExecutor() {
        startShutdown();

        // На FX-потоке сессия не завершается: только отмена стрима и индикация прогресса.
        // Записи в БД на FX-потоке нет — она брала writer-lock и могла заморозить окно.
        verifyNoInteractions(sessionEndService);
        verify(streamCoordinator).abortStream();
        verify(streamCoordinator, never()).abortAndPersistPartial();
        verify(chatView).setBusy(true);
    }

    @Test
    void onShutdown_abortsStreamBeforeShowingProgress() {
        startShutdown();

        InOrder order = inOrder(streamCoordinator, chatView);
        order.verify(streamCoordinator).abortStream();
        order.verify(chatView).showInfo(any());
        order.verify(chatView).setBusy(true);
    }

    @Test
    void onShutdown_afterSessionEnd_publishesCompletedOnceAndCancelsWatchdog() {
        startShutdown();

        captureExecutorTask().run();

        verify(sessionEndService).endActiveSession("shutdown");
        verify(eventPublisher, times(1)).publishEvent(any(ShutdownCompletedEvent.class));
        verify(watchdogFuture).cancel(false);
    }

    @Test
    void onShutdown_watchdogFirst_publishesCompletedOnlyOnce() {
        startShutdown();

        // Watchdog срабатывает первым — выход не должен ждать зависший HTTP.
        captureWatchdogTask().run();
        // Поздний finally из executor'а гасится атомарным флагом.
        captureExecutorTask().run();

        verify(eventPublisher, times(1)).publishEvent(any(ShutdownCompletedEvent.class));
    }

    @Test
    void onShutdown_sessionEndFails_stillPublishesCompleted() {
        when(sessionEndService.endActiveSession("shutdown"))
                .thenThrow(new IllegalStateException("LLM недоступна"));
        startShutdown();

        captureExecutorTask().run();

        // Сбой завершения не должен оставить приложение висеть без окон.
        verify(eventPublisher, times(1)).publishEvent(any(ShutdownCompletedEvent.class));
    }


    /**
     * 05-audit-54: повторный {@link ApplicationShutdownEvent} не должен запускать второй
     * watchdog и второй {@code endActiveSession}. Первый {@code ScheduledFuture} иначе
     * терялся бы при {@code set(...)} и не отменялся — висящая задача в планировщике.
     */
    @Test
    void onShutdown_secondEvent_isIgnored() {
        SessionLifecycleCoordinator coordinator = startShutdown();

        coordinator.onShutdown(new ApplicationShutdownEvent(this));

        // Второй вызов не должен планировать ещё один watchdog.
        verify(scheduler, times(1)).schedule(any(Runnable.class), any(Instant.class));
        // И не должен планировать второе завершение сессии.
        verify(executor, times(1)).execute(any(Runnable.class));
    }

    @Test
    void completeShutdown_isIdempotentWhenCalledRepeatedly() {
        startShutdown();
        Runnable watchdog = captureWatchdogTask();
        Runnable work = captureExecutorTask();

        watchdog.run();
        watchdog.run();
        work.run();

        verify(eventPublisher, times(1)).publishEvent(any(ShutdownCompletedEvent.class));
        verify(watchdogFuture, times(1)).cancel(false);
    }
}
