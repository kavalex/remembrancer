package kavalex.remembrancer.ui;

import jakarta.annotation.PostConstruct;
import kavalex.remembrancer.services.MessageService;
import kavalex.remembrancer.services.SessionService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.stereotype.Component;

/**
 * Логика чат-формы (шаг 00-07, история — шаг 01-01): обрабатывает отправку сообщения,
 * ведёт сессию и сохраняет реплики, вызывает LLM в фоновом потоке, обновляет UI через
 * JavaFX Application Thread.
 *
 * <p>Контекст диалога — {@code chat_memory} под {@code conversationId = session_id}
 * (D-B3); сырые реплики — в {@code messages} через {@link MessageService}. UI не
 * обращается к хранилищу напрямую (ENGINEERING §1, ARCHITECTURE §748).
 *
 * <p>Стриминга нет — ответ приходит целиком (Phase 1, {@code 01-02}). Запись пары
 * «{@code chat_memory} + {@code messages}» вне явной транзакции — {@code 01-03}.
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
    private final MessageService messageService;

    @Qualifier("chatExecutor")
    private final TaskExecutor executor;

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

        // Реплика пользователя пишется до вызова LLM: при сбое LLM она остаётся
        // (I-22 / WF-1 §3.3). Ответ ассистента — после успешного ответа.
        messageService.append(sessionId, "user", text);
        sessionService.incrementMessageCount(sessionId);

        executor.execute(() -> {
            try {
                String answer = dialogChatClient.prompt()
                        .user(text)
                        .advisors(a -> a.param(ChatMemory.CONVERSATION_ID, sessionId))
                        .call()
                        .content();
                String reply = answer == null ? "" : answer;
                messageService.append(sessionId, "assistant", reply);
                sessionService.incrementMessageCount(sessionId);
                javafx.application.Platform.runLater(() -> {
                    chatView.appendAssistant(reply);
                    chatView.setBusy(false);
                });
            } catch (Exception ex) {
                log.error("Ошибка вызова LLM: {}", ex.getMessage(), ex);
                javafx.application.Platform.runLater(() -> {
                    chatView.showError(String.valueOf(ex.getMessage()));
                    chatView.setBusy(false);
                });
            }
        });
    }
}
