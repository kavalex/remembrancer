package kavalex.remembrancer.llm;

import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.memory.MessageWindowChatMemory;
import org.springframework.ai.chat.memory.repository.jdbc.JdbcChatMemoryRepository;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import javax.sql.DataSource;

/**
 * Ручное создание бинов памяти диалога (шаг 01-01, D-B1/D-B3, ARCHITECTURE §17).
 *
 * <p>Автоконфигурация {@code JdbcChatMemoryRepositoryAutoConfiguration} отключена в
 * {@code application.yml} (шаг 00-02), поэтому оба бина создаются вручную. Схема
 * {@code SPRING_AI_CHAT_MEMORY} создана Flyway под Spring AI 2.0.1
 * (D-CHAT-MEMORY-SCHEMA-LOCK); {@code initialize-schema=never}.
 *
 * <p>{@link DataSource} — {@code @Primary} writer-pool (единственный писатель,
 * D-CONCURRENCY). {@code JdbcChatMemoryRepository} отфильтровывает tool-сообщения:
 * в {@code chat_memory} попадают только реплики (I-15).
 */
@Configuration
public class ChatMemoryConfig {

    /**
     * Окно контекста, подаваемого в модель (ориентир шага — 20–40). Усечение
     * затрагивает только подачу в модель; персистентность в {@code chat_memory}
     * от окна не зависит.
     */
    private static final int MAX_MESSAGES = 40;

    @Bean
    public JdbcChatMemoryRepository chatMemoryRepository(DataSource dataSource) {
        return JdbcChatMemoryRepository.builder()
                .dataSource(dataSource)
                .build();
    }

    @Bean
    public ChatMemory chatMemory(JdbcChatMemoryRepository chatMemoryRepository) {
        return MessageWindowChatMemory.builder()
                .chatMemoryRepository(chatMemoryRepository)
                .maxMessages(MAX_MESSAGES)
                .build();
    }
}
