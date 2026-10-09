package kavalex.remembrancer.ui;

import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.stereotype.Component;

/**
 * Логика чат-формы (шаг 00-07): обрабатывает отправку сообщения, вызывает LLM
 * в фоновом потоке и обновляет UI через JavaFX Application Thread.
 *
 * <p>Стриминга нет — ответ приходит целиком. Истории в БД нет: контекст между
 * сообщениями не сохраняется (Phase 1). При сбое LLM сообщение показывается в
 * UI и <b>не</b> ставится в очередь (D-DIALOG-NO-QUEUE, I-22).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ChatController {

    private final ChatClient dialogChatClient;
    private final ChatView chatView;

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

        chatView.clearError();
        chatView.appendUser(text);
        chatView.setBusy(true);

        executor.execute(() -> {
            try {
                String answer = dialogChatClient.prompt()
                        .user(text)
                        .call()
                        .content();
                javafx.application.Platform.runLater(() -> {
                    chatView.appendAssistant(answer == null ? "" : answer);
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
