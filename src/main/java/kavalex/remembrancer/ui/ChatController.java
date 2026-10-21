package kavalex.remembrancer.ui;

import jakarta.annotation.PostConstruct;
import javafx.application.Platform;
import kavalex.remembrancer.core.TopicDecision;
import kavalex.remembrancer.core.TopicRouter;
import kavalex.remembrancer.i18n.I18n;
import kavalex.remembrancer.services.GreetingAfterSession;
import kavalex.remembrancer.services.GreetingService;
import kavalex.remembrancer.services.DialogStreamControl;
import kavalex.remembrancer.services.RawPersistService;
import kavalex.remembrancer.services.SessionEndOutcome;
import kavalex.remembrancer.services.SessionEndService;
import kavalex.remembrancer.services.SessionService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.event.EventListener;
import org.springframework.core.task.TaskExecutor;
import org.springframework.stereotype.Component;
import reactor.core.Disposable;

import java.time.Instant;
import java.util.Optional;

/**
 * Логика чат-формы (шаги 00-07, 01-01, 01-02, 01-04): обрабатывает отправку сообщения,
 * ведёт сессию и сохраняет реплики, стримит ответ LLM в UI через
 * {@link Platform#runLater(Runnable)}, завершает сессию по кнопке, {@code /end},
 * таймауту и при закрытии окна.
 *
 * <p>Контекст диалога — {@code chat_memory} под {@code conversationId = session_id}
 * (D-B3); сырые реплики — транзакционно через {@link RawPersistService} (шаг 01-03);
 * закрытие сессии — через {@link SessionEndService} (шаг 01-04). UI не обращается к
 * хранилищу напрямую (ENGINEERING §1, ARCHITECTURE §748).
 *
 * <p>Обработка {@code Flux<String>} идёт в реактивных потоках; JavaFX обновляется
 * только через {@code Platform.runLater} — Application Thread не блокируется (FR-D-03).
 * При сбое LLM сообщение показывается в UI и <b>не</b> ставится в очередь
 * (D-DIALOG-NO-QUEUE, I-22).
 *
 * <p>Реализует порт {@code DialogStreamControl}: при закрытии сессии (любой триггер)
 * {@code SessionEndService} отменяет активную подписку и сохраняет частичный
 * ответ до снапшота сообщений (FR-RP-03, шаг 01-04 риск 5).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ChatController implements DialogStreamControl {

    /** Примитивная команда завершения сессии (полноценный {@code CommandHandler} — шаг 03-08). */
    private static final String END_COMMAND = "/end";

    @Qualifier("dialogChatClient")
    private final ChatClient dialogChatClient;
    private final ChatView chatView;
    private final StatusBar statusBar;
    private final SessionService sessionService;
    private final RawPersistService rawPersistService;
    private final SessionEndService sessionEndService;
    private final GreetingService greetingService;
    private final TopicRouter topicRouter;
    private final I18n i18n;

    @Qualifier("chatExecutor")
    private final TaskExecutor executor;

    /** Защита состояния активного стрима: подписка, буфер, флаг сохранения. */
    private final Object streamLock = new Object();

    private Disposable activeSubscription;
    private StringBuffer activeAnswer;
    private String activeSessionId;
    private boolean assistantPersisted;

    @PostConstruct
    void registerSendHandler() {
        chatView.onSend(this::send);
        chatView.onEndSession(() -> requestSessionEnd("user_command"));
    }

    void send() {
        String text = chatView.consumeInput();
        if (text.isEmpty()) {
            return;
        }

        // Примитив /end (шаг 01-04): не уходит в LLM, закрывает сессию.
        if (END_COMMAND.equals(text)) {
            chatView.clearError();
            requestSessionEnd("user_command");
            return;
        }

        String sessionId = sessionService.getOrCreateActiveAtomicId();
        sessionService.touch();

        chatView.clearError();
        chatView.appendUser(text);
        chatView.setBusy(true);

        try {
            // Реплика пользователя пишется до вызова LLM: при сбое LLM она остаётся
            // (I-22 / WF-1 §3.3). Ответ ассистента — после успешного завершения стрима.
            // Обе записи транзакционны и инкрементируют message_count (RawPersistService,
            // шаг 01-03). Ошибка записи → ERROR в UI, без очереди (WF-1 §3.3, D-FAIL-FAST).
            rawPersistService.persistUser(sessionId, text, Instant.now());
        } catch (RuntimeException ex) {
            log.error("Не удалось сохранить реплику пользователя (sessionId={}): {}",
                    sessionId, ex.getMessage(), ex);
            chatView.showError(String.valueOf(ex.getMessage()));
            chatView.setBusy(false);
            return;
        }

        // Greeting-router (шаг 03-05): тема определяется по первому сообщению сессии.
        // Выполняется на executor, а не на FX-потоке: инференс GLiNER занимает ~300–500 мс CPU
        // (spike 00/08). Сбой Decision-слоя не блокирует генерацию — реплика уже сохранена,
        // а пользователь получает сообщение об ошибке и обычный ответ ассистента
        // (FR-G-07 «не блокирует», FR-D-06 «ошибка не блокирует»).
        executor.execute(() -> routeTopic(sessionId, text));

        StringBuffer answer = new StringBuffer();
        executor.execute(() -> startStream(sessionId, text, answer));
    }

    /**
     * Определяет тему сессии по первому сообщению (шаг 03-05, FR-D-06, FR-G-02).
     *
     * <p>Вызывается с {@code chatExecutor}. Ошибка маршрутизации ловится и показывается
     * в UI, но <b>не отменяет генерацию</b>: тема — улучшение ответа, а не условие его получения.
     */
    private void routeTopic(String sessionId, String firstMessage) {
        try {
            String currentTopicId = sessionService.currentTopicId();
            TopicDecision decision = topicRouter.route(firstMessage, currentTopicId);
            Platform.runLater(() -> applyTopicDecision(sessionId, decision));
        } catch (RuntimeException ex) {
            log.error("Не удалось определить тему сессии (sessionId={}): {}",
                    sessionId, ex.getMessage(), ex);
            Platform.runLater(() -> chatView.showError(
                    i18n.get("topic.route.error", String.valueOf(ex.getMessage()))));
        }
    }

    /** Применяет решение маршрутизатора: привязка темы и/или показ выбора темы. */
    private void applyTopicDecision(String sessionId, TopicDecision decision) {
        switch (decision) {
            case TopicDecision.KeepExisting ignored -> {
                // Тема уже назначена ранее — ничего не делаем.
            }
            case TopicDecision.AutoAssign auto -> {
                sessionService.assignTopic(sessionId, auto.topicId());
                chatView.setTopic(auto.topicId());
            }
            case TopicDecision.NeedsSelection needs -> chatView.offerTopicSelection(needs.options());
        }
    }

    /**
     * Запускает поток ответа ({@code stream().content()}) и оформляет подписку.
     * Полный текст накапливается в {@code answer} реактивным потоком; реплика
     * ассистента записывается ровно один раз — в терминальном callback или в
     * {@link #abortAndPersistPartial()} (порт закрытия сессии).
     */
    private void startStream(String sessionId, String text, StringBuffer answer) {
        log.info("Старт генерации ответа (sessionId={})", sessionId);
        try {
            synchronized (streamLock) {
                activeSessionId = sessionId;
                activeAnswer = answer;
                assistantPersisted = false;
            }
            Disposable subscription = dialogChatClient.prompt()
                    .user(text)
                    .advisors(a -> a.param(ChatMemory.CONVERSATION_ID, sessionId))
                    .stream()
                    .content()
                    .subscribe(
                            chunk -> {
                                answer.append(chunk);
                                Platform.runLater(() -> chatView.appendAssistantChunk(chunk));
                            },
                            error -> {
                                String partial = answer.toString();
                                synchronized (streamLock) {
                                    if (!assistantPersisted && !partial.isEmpty()) {
                                        persistAssistantSafely(sessionId, partial);
                                    }
                                }
                                String forUi = partial;
                                Platform.runLater(() -> onStreamError(error, forUi, sessionId));
                            },
                            () -> {
                                String full = answer.toString();
                                synchronized (streamLock) {
                                    if (!assistantPersisted && !full.isEmpty()) {
                                        persistAssistantSafely(sessionId, full);
                                    }
                                }
                                Platform.runLater(() -> onStreamComplete(full, sessionId));
                            });
            synchronized (streamLock) {
                activeSubscription = subscription;
            }
        } catch (Exception ex) {
            log.error("Ошибка запуска стриминга LLM: {}", ex.getMessage(), ex);
            Platform.runLater(() -> {
                chatView.endAssistant();
                chatView.showError(String.valueOf(ex.getMessage()));
                statusBar.setLlmError(ex.getMessage());
                chatView.setBusy(false);
            });
        }
    }

    private void persistAssistantSafely(String sessionId, String content) {
        try {
            rawPersistService.persistAssistant(sessionId, content, Instant.now());
            assistantPersisted = true;
        } catch (RuntimeException ex) {
            log.error("Не удалось сохранить ответ ассистента (sessionId={}): {}",
                    sessionId, ex.getMessage(), ex);
        }
    }

    /**
     * Отменяет активную подписку стриминга и сохраняет накопленный частичный
     * ответ (шаг 01-04, риск 5: cancel-then-end для любого триггера закрытия
     * сессии). Вызывается из {@code SessionEndService} до снапшота сообщений
     * и при shutdown; писется на вызывающем потоке под writer-lock (реентерантно).
     */
    @Override
    public void abortAndPersistPartial() {
        synchronized (streamLock) {
            Disposable subscription = activeSubscription;
            if (subscription != null && !subscription.isDisposed()) {
                subscription.dispose();
                log.info("Активная подписка стриминга отменена (закрытие сессии)");
            }
            if (!assistantPersisted && activeAnswer != null && activeAnswer.length() > 0) {
                persistAssistantSafely(activeSessionId, activeAnswer.toString());
            }
        }
    }

    private void onStreamComplete(String full, String sessionId) {
        chatView.endAssistant();
        if (!full.isEmpty() && !assistantPersisted) {
            synchronized (streamLock) {
                if (!assistantPersisted) {
                    persistAssistantSafely(sessionId, full);
                }
            }
        }
        statusBar.setLlmOk();
        chatView.setBusy(false);
        log.info("Генерация завершена (sessionId={}, длина={})", sessionId, full.length());
    }

    private void onStreamError(Throwable error, String partial, String sessionId) {
        log.error("Ошибка стриминга LLM (sessionId={}): {}", sessionId, error.getMessage(), error);
        if (!partial.isEmpty() && !assistantPersisted) {
            synchronized (streamLock) {
                if (!assistantPersisted) {
                    // WF-1 §3.3: при обрыве сохраняем частичный ответ.
                    persistAssistantSafely(sessionId, partial);
                }
            }
        }
        chatView.endAssistant();
        chatView.showError(String.valueOf(error.getMessage()));
        statusBar.setLlmError(error.getMessage());
        chatView.setBusy(false);
    }

    /**
     * Запускает завершение сессии в фоновом потоке {@code chat-llm-} (не в JavaFX Thread,
     * шаг 01-04, WF-2 §4.2). Результат отражается в UI через {@code Platform.runLater}.
     */
    private void requestSessionEnd(String endReason) {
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
     * сохранение частичного ответа идут через порт {@link #abortAndPersistPartial()};
     * {@code endActiveSession} вызовет его ещё раз (идемпотентно). Если процесс
     * будет убит — сессия закроется как {@code crash} при следующем старте (FR-RP-05).
     */
    @EventListener
    public void onShutdown(ApplicationShutdownEvent event) {
        abortAndPersistPartial();
        try {
            sessionEndService.endActiveSession("shutdown");
        } catch (RuntimeException ex) {
            log.error("Не удалось завершить сессию при shutdown: {}", ex.getMessage(), ex);
        }
    }
}
