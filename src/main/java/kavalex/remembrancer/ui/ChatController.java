package kavalex.remembrancer.ui;

import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.stereotype.Component;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Логика чат-формы (шаг 00-07): обрабатывает отправку сообщения, вызывает LLM
 * в фоновом потоке и обновляет UI через JavaFX Application Thread.
 *
 * <p>Стриминга нет — ответ приходит целиком. Истории в БД нет: контекст между
 * сообщениями не сохраняется (Phase 1). При сбое LLM сообщение показывается в
 * UI и <b>не</b> ставится в очередь (D-DIALOG-NO-QUEUE, I-22).
 */
@Component
public class ChatController {

    private static final Logger log = LoggerFactory.getLogger(ChatController.class);

    private final ChatClient dialogChatClient;
    private final ChatView chatView;
    private final ExecutorService executor;

    public ChatController(ChatClient dialogChatClient, ChatView chatView) {
        this.dialogChatClient = dialogChatClient;
        this.chatView = chatView;
        this.executor = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "chat-llm");
            t.setDaemon(true);
            return t;
        });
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

        executor.submit(() -> {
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

    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
    }
}
