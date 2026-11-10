package kavalex.remembrancer;

import kavalex.remembrancer.services.RawPersistService;
import kavalex.remembrancer.services.SessionService;
import kavalex.remembrancer.storage.MessageRepository;
import kavalex.remembrancer.storage.MessageRow;
import kavalex.remembrancer.storage.SessionRepository;
import kavalex.remembrancer.storage.SessionRow;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Интеграционный тест шага 01-01: сессия, история в {@code chat_memory} и {@code messages}.
 *
 * <p>Проверяет критерии завершения: активная сессия {@code session-<hex>} с
 * {@code ended_at IS NULL} / {@code end_reason IS NULL}; {@code conversationId = session_id};
 * в {@code chat_memory} только {@code USER}/{@code ASSISTANT} (I-15); реплики в
 * {@code messages}; {@code clearHistory()} чистит {@code chat_memory}, но не {@code messages}.
 */
@SpringBootTest(classes = RemembrancerConfig.class,
        properties = "remembrancer.workspace=build/step-0101-workspace")
class SessionPersistenceIT {

    @Autowired
    private SessionService sessionService;

    @Autowired
    private MessageRepository messageRepository;

    @Autowired
    private RawPersistService rawPersistService;

    @Autowired
    private SessionRepository sessionRepository;

    @Autowired
    private ChatMemory chatMemory;

    @Autowired
    private DataSource dataSource;

    private JdbcTemplate jdbc;

    @BeforeEach
    void setUp() {
        this.jdbc = new JdbcTemplate(this.dataSource);
        this.jdbc.update("DELETE FROM SPRING_AI_CHAT_MEMORY");
        this.jdbc.update("DELETE FROM messages");
        this.jdbc.update("DELETE FROM sessions");
    }

    @Test
    void createsActiveSessionWithExpectedShape() {
        SessionRow session = sessionService.getOrCreateActive();

        assertTrue(session.sessionId().matches("session-[0-9a-f]{16}"), session.sessionId());
        assertNull(session.endedAt());
        assertNull(session.endReason());
        assertEquals(0, session.messageCount());
        assertEquals(session.sessionId(), sessionService.sessionId());

        SessionRow active = sessionRepository.findActive().orElseThrow();
        assertEquals(session.sessionId(), active.sessionId());
        assertNull(active.endedAt());
        assertNull(active.endReason());
        assertEquals(session.sessionId(),
                sessionRepository.findById(session.sessionId()).orElseThrow().sessionId());
    }

    @Test
    void reusesExistingActiveSessionAcrossCalls() {
        SessionRow first = sessionService.getOrCreateActive();
        SessionRow second = sessionService.getOrCreateActive();

        assertEquals(first.sessionId(), second.sessionId());
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM sessions", Integer.class));
    }

    @Test
    void persistsMessagesAndSharesConversationIdWithChatMemory() {
        String id = sessionService.getOrCreateActive().sessionId();

        // Advisor сохраняет те же реплики в chat_memory; здесь эмулируем его вызов.
        chatMemory.add(id, List.of(
                new UserMessage("Меня зовут Алекс"),
                new AssistantMessage("Привет, Алекс!")));
        rawPersistService.persistUser(id, "Меня зовут Алекс", Instant.now());
        rawPersistService.persistAssistant(id, "Привет, Алекс!", Instant.now());

        List<MessageRow> rows = messageRepository.findBySessionId(id);
        assertEquals(2, rows.size());
        assertEquals(List.of("user", "assistant"), rows.stream().map(MessageRow::role).toList());
        assertEquals(id, rows.get(0).sessionId());

        List<String> types = jdbc.queryForList(
                "SELECT type FROM SPRING_AI_CHAT_MEMORY WHERE conversation_id = ? ORDER BY sequence_id",
                String.class, id);
        assertEquals(List.of("USER", "ASSISTANT"), types);
        // Все строки chat_memory принадлежат этой сессии (conversationId = session_id).
        assertEquals(0, jdbc.queryForObject(
                "SELECT COUNT(*) FROM SPRING_AI_CHAT_MEMORY WHERE conversation_id <> ?",
                Integer.class, id));

        assertEquals(2, sessionRepository.findById(id).orElseThrow().messageCount());
    }

    @Test
    void clearHistoryDropsChatMemoryButKeepsMessages() {
        String id = sessionService.getOrCreateActive().sessionId();
        chatMemory.add(id, List.of(new UserMessage("привет")));
        rawPersistService.persistUser(id, "привет", Instant.now());

        sessionService.clearHistory();

        assertEquals(0, jdbc.queryForObject(
                "SELECT COUNT(*) FROM SPRING_AI_CHAT_MEMORY WHERE conversation_id = ?",
                Integer.class, id));
        assertEquals(1, messageRepository.findBySessionId(id).size());
    }
}
