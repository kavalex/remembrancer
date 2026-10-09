package kavalex.remembrancer.core;

import kavalex.remembrancer.storage.WorkspaceInitializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Ручное создание {@link ChatClient}-бинов (шаг 00-06, D-A6, ARCHITECTURE §4).
 *
 * <p>Автоконфигурация {@code ChatClient} отключена ({@code spring.ai.chat.client.enabled=false}),
 * так как приложению нужны отдельные клиенты на задачу. На этом шаге создаётся
 * единственный бин {@code dialogChatClient} без {@code @Tool}; наборы инструментов
 * добавляются по фазам.
 */
@Configuration
public class ChatClientConfig {

    private static final Logger log = LoggerFactory.getLogger(ChatClientConfig.class);

    private static final String DEFAULT_SYSTEM_PROMPT =
            "Ты — Remembrancer, локальный ассистент. Отвечай по-русски, кратко и по делу.";

    @Bean
    public ChatClient dialogChatClient(ChatModel chatModel, WorkspaceInitializer workspaceInitializer) {
        return ChatClient.builder(chatModel)
                .defaultSystem(buildSystemPrompt(workspaceInitializer))
                .build();
    }

    /**
     * Системный промпт из {@code workspace/prompts/dialog.md}; при отсутствии файла
     * используется заготовка в коде. Полный промпт (душа + профиль) — Phase 1+.
     */
    private String buildSystemPrompt(WorkspaceInitializer workspaceInitializer) {
        Path promptPath = workspaceInitializer.getWorkspaceRoot().resolve("prompts").resolve("dialog.md");
        if (Files.isRegularFile(promptPath)) {
            try {
                return Files.readString(promptPath, StandardCharsets.UTF_8);
            } catch (IOException e) {
                log.warn("Не удалось прочитать системный промпт {}: {}", promptPath, e.getMessage());
            }
        }
        log.warn("Промпт {} не найден, используется встроенный дефолт", promptPath);
        return DEFAULT_SYSTEM_PROMPT;
    }
}
