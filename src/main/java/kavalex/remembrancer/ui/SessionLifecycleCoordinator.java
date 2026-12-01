package kavalex.remembrancer.ui;

import javafx.application.Platform;
import kavalex.remembrancer.i18n.I18n;
import kavalex.remembrancer.services.GreetingAfterSession;
import kavalex.remembrancer.services.GreetingService;
import kavalex.remembrancer.services.SessionEndOutcome;
import kavalex.remembrancer.services.SessionEndService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.core.task.TaskExecutor;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Жизненный цикл сессии диалога на стороне UI (выделено из {@code ChatController}, FX-10):
 * завершение по команде/кнопке, приветствие после сессии, завершение при закрытии
 * приложения.
 *
 * <p>Завершение выполняется в фоновом потоке {@code chat-llm-} (не в JavaFX Thread),
 * результат отражается в UI через {@link Platform#runLater(Runnable)} (шаг 01-04,
 * WF-2 §4.2). Отмена активного стрима и сохранение частичного ответа делегируются
 * порту {@link kavalex.remembrancer.services.DialogStreamControl} через
 * {@link ChatStreamCoordinator}.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SessionLifecycleCoordinator {

    private final SessionEndService sessionEndService;
    private final GreetingService greetingService;
    private final ChatStreamCoordinator streamCoordinator;
    private final ChatView chatView;
    private final I18n i18n;
    private final ApplicationEventPublisher eventPublisher;

    @Qualifier("chatExecutor")
    private final TaskExecutor executor;

    /**
     * Планировщик для страховки завершения (05-audit-19). Переиспользуется, а не
     * {@code CompletableFuture.delayedExecutor}: ENGINEERING §3.5 требует именованных пулов.
     */
    @Qualifier("sessionTimeoutScheduler")
    private final TaskScheduler scheduler;

    /**
     * Страховка от зависшего HTTP: суммаризации даётся {@value #SHUTDOWN_WATCHDOG_SECONDS} с.
     * Это не «таймаут на суммаризацию» (локальная модель на CPU легко уходит за минуту),
     * а выход из клинча, когда Ollama не отвечает вовсе.
     */
    private static final long SHUTDOWN_WATCHDOG_SECONDS = 120;

    /** Завершение выполняется ровно один раз: либо нормальный путь, либо watchdog. */
    private final AtomicBoolean shutdownCompleted = new AtomicBoolean(false);

    /**
     * Защита от повторного запуска (05-audit-54).
     *
     * <p>Повторный {@link ApplicationShutdownEvent} приходить не должен — окно
     * консумирует первое закрытие, — но защищаться от него обязательно: второй запуск
     * породил бы второй watchdog, а первый {@code ScheduledFuture} потерялся бы при
     * {@code set(...)} и никогда не отменился. Плюс дублирующий вызов
     * {@code endActiveSession} — лишний writer-lock в момент, когда он на вес золота.
     *
     * <p>Отдельный флаг, а не {@code shutdownCompleted}: тот отмечает <b>наступление</b>
     * завершения, а этот — <b>старт</b>. Один и тот же флаг сделал бы второй вызов
     * холостым до начала работы, но не отличил бы «уже стартовали» от «уже закончили».
     */
    private final AtomicBoolean shutdownStarted = new AtomicBoolean(false);

    /**
     * Страховка от зависшего HTTP (05-audit-44: {@code AtomicReference} вместо поля).
     *
     * <p>Пишется на FX-потоке в {@link #onShutdown}, читается и обнуляется из
     * планировщика либо из {@code chatExecutor}. Обычное поле здесь давало гонку
     * видимости: watchdog мог не отмениться после успешного завершения.
     */
    private final AtomicReference<ScheduledFuture<?>> shutdownWatchdog = new AtomicReference<>();

    /**
     * Запускает завершение сессии в фоновом потоке {@code chat-llm-} (не в JavaFX Thread,
     * шаг 01-04, WF-2 §4.2). Результат отражается в UI через {@code Platform.runLater}.
     */
    public void requestSessionEnd(String endReason) {
        chatView.setBusy(true);
        executor.execute(() -> {
            try {
                Optional<SessionEndOutcome> outcomeOpt = sessionEndService.endActiveSession(endReason);
                GreetingAfterSession greeting = outcomeOpt
                        .map(greetingService::greetingAfterSession)
                        .orElseGet(GreetingAfterSession::withoutSummary);
                Platform.runLater(() -> {
                    chatView.endAssistant();
                    chatView.setBusy(false);
                    chatView.showInfo(formatGreeting(greeting));
                });
            } catch (RuntimeException ex) {
                log.error("Не удалось завершить сессию (endReason={}): {}", endReason, ex.getMessage(), ex);
                Platform.runLater(() -> {
                    chatView.endAssistant();
                    chatView.setBusy(false);
                    chatView.showSessionError(i18n.get("session.end.error"));
                });
            }
        });
    }

    /**
     * Форматирует приветствие после сессии (WF-2 §4.2, шаг 14).
     *
     * <p>Без проверки {@code !snippet.isEmpty()} — инвариант {@link GreetingAfterSession} это гарантирует.
     */
    private String formatGreeting(GreetingAfterSession greeting) {
        if (greeting.withSummary()) {
            return i18n.get("session.end.done.with.summary", greeting.summarySnippet());
        }
        return i18n.get("session.end.done");
    }

    /**
     * Завершает сессию при закрытии приложения (шаг 01-04, WF-2 §4.1,
     * {@code end_reason = shutdown}).
     *
     * <p><b>Асинхронно (05-audit-19).</b> Раньше {@code endActiveSession} выполнялся прямо
     * на FX-потоке, включая LLM-суммаризацию: окно замирало на десятки секунд, а JavaFX
     * не успевал закрыться — либо, наоборот, {@code context.close()} обрывал незавершённое
     * завершение (пулы демонические, без {@code awaitTermination}).
     *
     * <p>Теперь на FX-потоке остаётся только то, что обязано быть там: отмена стрима,
     * сохранение частичного ответа, индикация прогресса. Само завершение идёт на
     * {@code chatExecutor}, а признак готовности публикуется из его {@code finally},
     * то есть строго после записи. Жёсткого таймаута на суммаризацию нет; страховка —
     * watchdog {@value #SHUTDOWN_WATCHDOG_SECONDS} с на случай зависшего HTTP.
     *
     * <p><b>Что делает watchdog (05-audit-54).</b> Он не отменяет суммаризацию — отменить
     * уже отправленный HTTP-запрос к Ollama нельзя, — а <b>бросает</b> её: по истечении
     * срока публикуется {@link ShutdownCompletedEvent}, окно скрывается и приложение
     * выходит. Незавершённая транзакция откатывается при закрытии соединения writer-пула,
     * то есть в БД не остаётся наполовину записанного состояния. Потерять при этом можно только
     * <em>итоговое саммари</em> — реплики сохранены раньше, частичный ответ сохраняет
     * фоновое завершение сессии ({@link ChatStreamCoordinator#abortAndPersistPartial()}).
     * Сессия закрывается как {@code crash} при следующем старте (FR-RP-05) — штатный сценарий
     * восстановления. Это осознанный выбор в пользу «приложение закрылось», а не
     * «приложение висит вечно с невидимым окном».
     *
     * <p><b>FX-поток не ходит в БД (аудит 2026-11-20).</b> Раньше отмена стрима и запись
     * частичного ответа выполнялись прямо на FX-потоке, а запись брала writer-lock:
     * если лок держало другое завершение сессии (LLM-суммаризация под локом), окно
     * замирало, а watchdog не мог вызвать {@code Platform.exit()} — приложение не
     * завершалось. Теперь FX-поток только отменяет стрим ({@code abortStream()}), а
     * запись делает фоновое завершение.
     *
     * <p><b>Двухфазность (05-audit-44).</b> Метод принимает
     * {@link ApplicationShutdownEvent} (запрос) и по готовности публикует
     * {@link ShutdownCompletedEvent} (факт). Решение «скрыть окно и выйти» принимает
     * {@link MainWindow}, поэтому координатор не зависит от {@code Stage}.
     */
    @EventListener
    public void onShutdown(ApplicationShutdownEvent event) {
        if (!shutdownStarted.compareAndSet(false, true)) {
            log.warn("Завершение уже запущено — повторный ApplicationShutdownEvent проигнорирован");
            return;
        }
        // Отмена стрима — мгновенно и без БД: FX-поток не должен ждать writer-lock,
        // который в это время может держать другое завершение сессии (с LLM-суммаризацией).
        // Частичный ответ сохранит фоновое завершение (SessionEndService →
        // abortAndPersistPartial) — до снапшота сообщений.
        streamCoordinator.abortStream();
        chatView.showInfo(i18n.get("session.end.inprogress"));
        chatView.setBusy(true);

        shutdownWatchdog.set(scheduler.schedule(
                () -> {
                    log.error("Завершение сессии при закрытии не уложилось в {} с — принудительный выход",
                            SHUTDOWN_WATCHDOG_SECONDS);
                    completeShutdown();
                },
                Instant.now().plusSeconds(SHUTDOWN_WATCHDOG_SECONDS)));

        executor.execute(() -> {
            try {
                sessionEndService.endActiveSession("shutdown");
            } catch (RuntimeException ex) {
                log.error("Не удалось завершить сессию при shutdown: {}", ex.getMessage(), ex);
            } finally {
                completeShutdown();
            }
        });
    }

    /**
     * Сообщает о завершении — ровно один раз (05-audit-19, 05-audit-44).
     *
     * <p>Вызывается с {@code chatExecutor} (нормальный путь) или из планировщика
     * (watchdog). Публикует {@link ShutdownCompletedEvent}; JavaFX-часть — забота
     * слушателя ({@link MainWindow}), поэтому координатор не знает про {@code Stage}.
     */
    private void completeShutdown() {
        if (!shutdownCompleted.compareAndSet(false, true)) {
            return;
        }
        ScheduledFuture<?> watchdog = shutdownWatchdog.getAndSet(null);
        if (watchdog != null) {
            watchdog.cancel(false);
        }
        eventPublisher.publishEvent(new ShutdownCompletedEvent(this));
    }
}
