package kavalex.remembrancer;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.memory.repository.jdbc.JdbcChatMemoryRepository;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.MessageType;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Spike 00-08 / Spike 7 — интеграционный тест схемы {@code SPRING_AI_CHAT_MEMORY}
 * с зафиксированной версией Spring AI (2.0.1).
 *
 * <p>Проверяет контракт {@link JdbcChatMemoryRepository} поверх схемы, созданной Flyway
 * (шаг {@code 00-04}): запись/чтение реплик user/assistant в правильном порядке,
 * фильтрацию tool-сообщений (I-15) и CHECK-ограничение по типу сообщения.
 */
@SpringBootTest(classes = RemembrancerConfig.class,
        properties = "remembrancer.workspace=build/step-0008-workspace")
class ChatMemoryIT {

    private static final String CONVERSATION = "conv-spike-7";

    @Autowired
    private DataSource dataSource;

    private JdbcTemplate jdbc;
    private JdbcChatMemoryRepository repository;

    @BeforeEach
    void setUp() {
        this.jdbc = new JdbcTemplate(this.dataSource);
        this.repository = JdbcChatMemoryRepository.builder().dataSource(this.dataSource).build();
        this.jdbc.update("DELETE FROM SPRING_AI_CHAT_MEMORY");
    }

    @Test
    void schemaMatchesSpringAiSqliteDialect() {
        List<String> columns = this.jdbc.queryForList(
                "SELECT name FROM pragma_table_info('SPRING_AI_CHAT_MEMORY')", String.class);
        assertEquals(List.of("conversation_id", "content", "type", "timestamp", "sequence_id"), columns);

        // CHECK(type IN ('USER','ASSISTANT','SYSTEM','TOOL')) должен отвергать прочие значения.
        DataAccessException ex = assertThrows(DataAccessException.class, () -> this.jdbc.update(
                "INSERT INTO SPRING_AI_CHAT_MEMORY(conversation_id, content, type, timestamp, sequence_id) "
                        + "VALUES ('x', 'y', 'BOGUS', 0, 0)"));
        assertTrue(ex.getMostSpecificCause().getMessage().toLowerCase().contains("check"),
                ex.getMostSpecificCause().getMessage());
    }

    @Test
    void writesAndReadsUserAndAssistantInOrder() {
        this.repository.saveAll(CONVERSATION, List.of(
                new UserMessage("Привет"),
                new AssistantMessage("Здравствуйте! Чем помочь?")));

        Integer count = this.jdbc.queryForObject(
                "SELECT COUNT(*) FROM SPRING_AI_CHAT_MEMORY WHERE conversation_id = ?", Integer.class, CONVERSATION);
        assertEquals(2, count);

        List<String> types = this.jdbc.queryForList(
                "SELECT type FROM SPRING_AI_CHAT_MEMORY WHERE conversation_id = ? ORDER BY sequence_id",
                String.class, CONVERSATION);
        assertEquals(List.of("USER", "ASSISTANT"), types);

        assertTrue(this.repository.findConversationIds().contains(CONVERSATION));

        List<Message> messages = this.repository.findByConversationId(CONVERSATION);
        assertEquals(2, messages.size());
        assertEquals(MessageType.USER, messages.get(0).getMessageType());
        assertEquals("Привет", messages.get(0).getText());
        assertEquals(MessageType.ASSISTANT, messages.get(1).getMessageType());
        assertEquals("Здравствуйте! Чем помочь?", messages.get(1).getText());
    }

    @Test
    void toolMessagesAreNotPersisted() {
        AssistantMessage assistantWithToolCall = AssistantMessage.builder()
                .content("")
                .toolCalls(List.of(new AssistantMessage.ToolCall("call-1", "function", "getWeather", "{}")))
                .build();
        ToolResponseMessage toolResponse = ToolResponseMessage.builder()
                .responses(List.of(new ToolResponseMessage.ToolResponse("call-1", "getWeather", "sunny")))
                .build();

        this.repository.saveAll(CONVERSATION, List.of(
                new UserMessage("Какая погода?"),
                assistantWithToolCall,
                toolResponse,
                new AssistantMessage("Сегодня солнечно.")));

        List<String> types = this.jdbc.queryForList(
                "SELECT type FROM SPRING_AI_CHAT_MEMORY WHERE conversation_id = ? ORDER BY sequence_id",
                String.class, CONVERSATION);
        // JdbcChatMemoryRepository отфильтровывает ToolResponseMessage и AssistantMessage
        // с tool-calls -> в chat_memory попадают только реплики (I-15).
        assertEquals(List.of("USER", "ASSISTANT"), types);

        List<Message> messages = this.repository.findByConversationId(CONVERSATION);
        assertEquals(2, messages.size());
        assertEquals("Какая погода?", messages.get(0).getText());
        assertEquals("Сегодня солнечно.", messages.get(1).getText());
    }

    @Test
    void saveAllReplacesPreviousConversation() {
        this.repository.saveAll(CONVERSATION, List.of(new UserMessage("первое")));
        this.repository.saveAll(CONVERSATION, List.of(new UserMessage("второе")));

        List<Message> messages = this.repository.findByConversationId(CONVERSATION);
        assertEquals(1, messages.size());
        assertEquals("второе", messages.get(0).getText());

        this.repository.deleteByConversationId(CONVERSATION);
        assertEquals(0, this.repository.findByConversationId(CONVERSATION).size());
    }

}
