package kavalex.remembrancer.services;

import kavalex.remembrancer.storage.MessageRepository;
import kavalex.remembrancer.storage.SessionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class RawPersistServiceTest {

    @Mock
    private MessageRepository messageRepository;

    @Mock
    private SessionRepository sessionRepository;

    @Mock
    private ConcurrencyGuard concurrencyGuard;

    private RawPersistService service;

    @BeforeEach
    void setUp() {
        TransactionTemplate transactionTemplate = new TransactionTemplate() {
            @Override
            public <T> T execute(TransactionCallback<T> action) {
                return action.doInTransaction(null);
            }
        };
        service = new RawPersistService(messageRepository, sessionRepository, concurrencyGuard, transactionTemplate);

        doAnswer(invocation -> {
            Runnable runnable = invocation.getArgument(0);
            runnable.run();
            return null;
        }).when(concurrencyGuard).withWriteLock(any(Runnable.class));
    }

    @Test
    void persistUser_writesMessageAndIncrementsCounter() {
        String sessionId = "session-test";
        Instant now = Instant.now();

        service.persistUser(sessionId, "Привет", now);

        verify(messageRepository).append(sessionId, RawPersistService.ROLE_USER, "Привет", now);
        verify(sessionRepository).incrementMessageCount(sessionId);
    }

    @Test
    void persistAssistant_writesMessageAndIncrementsCounter() {
        String sessionId = "session-test";
        Instant now = Instant.now();

        service.persistAssistant(sessionId, "Ответ", now);

        verify(messageRepository).append(sessionId, RawPersistService.ROLE_ASSISTANT, "Ответ", now);
        verify(sessionRepository).incrementMessageCount(sessionId);
    }

    @Test
    void persist_usesConcurrencyGuard() {
        String sessionId = "session-test";

        service.persistUser(sessionId, "Тест", Instant.now());

        verify(concurrencyGuard).withWriteLock(any(Runnable.class));
    }
}
