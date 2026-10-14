package kavalex.remembrancer.llm;

import kavalex.remembrancer.storage.WorkspaceInitializer;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.advisor.MessageChatMemoryAdvisor;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.DependsOn;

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
 * добавляются по фазам. Контекст диалога подключается через
 * {@link MessageChatMemoryAdvisor} (шаг 01-01, D-B3): {@code conversationId = session_id}
 * передаётся при вызове (см. {@code ChatController}).
 */
@Slf4j
@Configuration
public class ChatClientConfig {

    private static final String DEFAULT_SYSTEM_PROMPT =
            "Ты — Remembrancer, локальный ассистент. Отвечай по-русски, кратко и по делу.";

    @Bean
    @DependsOn("promptInitializer")
    public ChatClient dialogChatClient(ChatModel chatModel,
                                       WorkspaceInitializer workspaceInitializer,
                                       ChatMemory chatMemory) {
        return ChatClient.builder(chatModel)
                .defaultSystem(buildSystemPrompt(workspaceInitializer))
                .defaultAdvisors(MessageChatMemoryAdvisor.builder(chatMemory).build())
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
