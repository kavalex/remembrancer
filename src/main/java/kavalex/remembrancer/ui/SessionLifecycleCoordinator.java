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
import org.springframework.context.event.EventListener;
import org.springframework.core.task.TaskExecutor;
import org.springframework.stereotype.Component;

import java.util.Optional;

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

    @Qualifier("chatExecutor")
    private final TaskExecutor executor;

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
     * Отменяет активную подписку и завершает сессию при закрытии приложения
     * (шаг 01-04, WF-2 §4.1, {@code end_reason = shutdown}). Отмена стрима и
     * сохранение частичного ответа идут через порт {@link ChatStreamCoordinator#abortAndPersistPartial()};
     * {@code endActiveSession} вызовет его ещё раз (идемпотентно). Если процесс
     * будет убит — сессия закроется как {@code crash} при следующем старте (FR-RP-05).
     */
    @EventListener
    public void onShutdown(ApplicationShutdownEvent event) {
        streamCoordinator.abortAndPersistPartial();
        try {
            sessionEndService.endActiveSession("shutdown");
        } catch (RuntimeException ex) {
            log.error("Не удалось завершить сессию при shutdown: {}", ex.getMessage(), ex);
        }
    }
}
