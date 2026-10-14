package kavalex.remembrancer;

import kavalex.remembrancer.services.ConcurrencyGuard;
import kavalex.remembrancer.services.RawPersistService;
import kavalex.remembrancer.services.SessionService;
import kavalex.remembrancer.storage.MessageRepository;
import kavalex.remembrancer.storage.MessageRow;
import kavalex.remembrancer.storage.SessionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;

/**
 * Интеграционный тест шага 01-03: транзакционная запись реплик ({@code RawPersistService}).
 *
 * <p>Проверяет критерии завершения: пара «реплика + инкремент {@code message_count}»
 * пишется в одной транзакции; при сбое внутри транзакции откатываются <b>обе</b>
 * операции (ни строки в {@code messages}, ни инкремента счётчика).
 */
@SpringBootTest(classes = RemembrancerConfig.class,
        properties = "remembrancer.workspace=build/step-0103-workspace")
class RawPersistServiceIT {

    @Autowired
    private RawPersistService rawPersistService;

    @Autowired
    private SessionService sessionService;

    @Autowired
    private MessageRepository messageRepository;

    @Autowired
    private SessionRepository sessionRepository;

    @Autowired
    private ConcurrencyGuard concurrencyGuard;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private DataSource dataSource;

    private JdbcTemplate jdbc;

    @BeforeEach
    void setUp() {
        this.jdbc = new JdbcTemplate(this.dataSource);
        this.jdbc.update("DELETE FROM messages");
        this.jdbc.update("DELETE FROM sessions");
    }

    @Test
    void persistsPairAndCounterInOneTransaction() {
        String id = sessionService.getOrCreateActive().sessionId();

        rawPersistService.persistUser(id, "вопрос", Instant.now());
        rawPersistService.persistAssistant(id, "ответ", Instant.now());

        List<MessageRow> rows = messageRepository.findBySessionId(id);
        assertEquals(2, rows.size());
        assertEquals(List.of("user", "assistant"), rows.stream().map(MessageRow::role).toList());
        // message_count инкрементируется в той же транзакции, что и INSERT.
        assertEquals(2, sessionRepository.findById(id).orElseThrow().messageCount());
    }

    @Test
    void rollsBackBothOperationsWhenCounterFails() {
        String id = sessionService.getOrCreateActive().sessionId();

        // Сбой между append и инкрементом: транзакция должна откатить оба действия.
        SessionRepository failing = mock(SessionRepository.class);
        doThrow(new IllegalStateException("boom")).when(failing).incrementMessageCount(id);
        RawPersistService failingService =
                new RawPersistService(messageRepository, failing, concurrencyGuard, transactionTemplate);

        assertThrows(IllegalStateException.class,
                () -> failingService.persistUser(id, "не должно сохраниться", Instant.now()));

        assertEquals(0, messageRepository.findBySessionId(id).size(),
                "INSERT должен быть откатан");
        assertEquals(0, sessionRepository.findById(id).orElseThrow().messageCount(),
                "инкремент message_count должен быть откатан");
    }
}
