package kavalex.remembrancer.ui;

import jakarta.annotation.PostConstruct;
import javafx.application.Platform;
import kavalex.remembrancer.services.RawPersistService;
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

/**
 * Логика чат-формы (шаги 00-07, 01-01, 01-02): обрабатывает отправку сообщения,
 * ведёт сессию и сохраняет реплики, стримит ответ LLM в UI через
 * {@link Platform#runLater(Runnable)}.
 *
 * <p>Контекст диалога — {@code chat_memory} под {@code conversationId = session_id}
 * (D-B3); сырые реплики — транзакционно через {@link RawPersistService} (шаг 01-03).
 * UI не обращается к хранилищу напрямую (ENGINEERING §1, ARCHITECTURE §748).
 *
 * <p>Обработка {@code Flux<String>} идёт в реактивных потоках; JavaFX обновляется
 * только через {@code Platform.runLater} — Application Thread не блокируется (FR-D-03).
 * При сбое LLM сообщение показывается в UI и <b>не</b> ставится в очередь
 * (D-DIALOG-NO-QUEUE, I-22).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ChatController {

    private final ChatClient dialogChatClient;
    private final ChatView chatView;
    private final SessionService sessionService;
    private final RawPersistService rawPersistService;

    @Qualifier("chatExecutor")
    private final TaskExecutor executor;

    private volatile Disposable activeSubscription;

    @PostConstruct
    void registerSendHandler() {
        chatView.onSend(this::send);
    }

    private void send() {
        String text = chatView.consumeInput();
        if (text.isEmpty()) {
            return;
        }

        String sessionId = sessionService.sessionId();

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

        StringBuilder answer = new StringBuilder();
        executor.execute(() -> startStream(sessionId, text, answer));
    }

    /**
     * Запускает поток ответа ({@code stream().content()}) и оформляет подписку.
     * Полный текст накапливается в {@code answer} реактивным потоком; реплика
     * ассистента записывается ровно один раз — в терминальном callback.
     */
    private void startStream(String sessionId, String text, StringBuilder answer) {
        log.info("Старт генерации ответа (sessionId={})", sessionId);
        try {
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
                                Platform.runLater(() -> onStreamError(error, partial, sessionId));
                            },
                            () -> {
                                String full = answer.toString();
                                Platform.runLater(() -> onStreamComplete(full, sessionId));
                            });
            activeSubscription = subscription;
        } catch (Exception ex) {
            log.error("Ошибка запуска стриминга LLM: {}", ex.getMessage(), ex);
            Platform.runLater(() -> {
                chatView.endAssistant();
                chatView.showError(String.valueOf(ex.getMessage()));
                chatView.setBusy(false);
            });
        }
    }

    private void onStreamComplete(String full, String sessionId) {
        chatView.endAssistant();
        if (!full.isEmpty()) {
            try {
                rawPersistService.persistAssistant(sessionId, full, Instant.now());
            } catch (RuntimeException ex) {
                log.error("Не удалось сохранить ответ ассистента (sessionId={}): {}",
                        sessionId, ex.getMessage(), ex);
                chatView.showError(String.valueOf(ex.getMessage()));
            }
        }
        chatView.setBusy(false);
        log.info("Генерация завершена (sessionId={}, длина={})", sessionId, full.length());
    }

    private void onStreamError(Throwable error, String partial, String sessionId) {
        log.error("Ошибка стриминга LLM (sessionId={}): {}", sessionId, error.getMessage(), error);
        if (!partial.isEmpty()) {
            try {
                // WF-1 §3.3: при обрыве сохраняем частичный ответ.
                rawPersistService.persistAssistant(sessionId, partial, Instant.now());
            } catch (RuntimeException ex) {
                log.error("Не удалось сохранить частичный ответ (sessionId={}): {}",
                        sessionId, ex.getMessage(), ex);
            }
        }
        chatView.endAssistant();
        chatView.showError(String.valueOf(error.getMessage()));
        chatView.setBusy(false);
    }

    /**
     * Отменяет активную подписку при завершении приложения, чтобы оборвать поток к LLM.
     */
    @EventListener
    public void onShutdown(ApplicationShutdownEvent event) {
        Disposable subscription = activeSubscription;
        if (subscription != null && !subscription.isDisposed()) {
            subscription.dispose();
            log.info("Активная подписка стриминга отменена при завершении приложения");
        }
    }
}
