package kavalex.remembrancer.services;

import kavalex.remembrancer.storage.MessageRepository;
import kavalex.remembrancer.storage.SessionRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;

/**
 * Единственная точка транзакционной записи диалоговых реплик в {@code messages}
 * (шаг 01-03, FR-RP-01, D-NO-TMP, D-CONCURRENCY).
 *
 * <p>Каждая реплика пишется вместе с инкрементом {@code sessions.message_count} в одной
 * транзакции на writer-pool ({@code @Primary}, {@code maximumPoolSize=1}); операция
 * дополнительно сериализуется {@link ConcurrencyGuard} — writer-pool сериализует
 * соединения, но не логические транзакции. При исключении откатываются обе операции.
 *
 * <p>Промежуточных файлов не создаётся: сырое хранилище диалога — только таблица
 * {@code messages} (D-NO-TMP). {@code chat_memory} этим сервисом не затрагивается —
 * его наполняет {@code MessageChatMemoryAdvisor} внутри {@code dialogChatClient} (D-B3, I-15).
 *
 * <p>FAIL-FAST (D-FAIL-FAST, D-ERROR-NOT-WARN): исключение записи не глотается, лог —
 * {@code ERROR} с {@code session_id}/{@code role} без содержимого реплики (приватность).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RawPersistService {

    static final String ROLE_USER = "user";
    static final String ROLE_ASSISTANT = "assistant";

    private final MessageRepository messageRepository;
    private final SessionRepository sessionRepository;
    private final ConcurrencyGuard concurrencyGuard;
    private final TransactionTemplate transactionTemplate;

    /**
     * Реплика пользователя (вызывается ДО обращения к LLM, I-22).
     */
    public void persistUser(String sessionId, String content, Instant ts) {
        persist(sessionId, ROLE_USER, content, ts);
    }

    /**
     * Реплика ассистента (после успешного ответа либо частичного при обрыве, WF-1 §3.3).
     */
    public void persistAssistant(String sessionId, String content, Instant ts) {
        persist(sessionId, ROLE_ASSISTANT, content, ts);
    }

    private void persist(String sessionId, String role, String content, Instant ts) {
        try {
            concurrencyGuard.withWriteLock(() ->
                    transactionTemplate.executeWithoutResult(status -> {
                        messageRepository.append(sessionId, role, content, ts);
                        sessionRepository.incrementMessageCount(sessionId);
                    }));
            log.debug("Реплика сохранена (session_id={}, role={})", sessionId, role);
        } catch (RuntimeException ex) {
            log.error("Ошибка записи реплики (session_id={}, role={}): {}",
                    sessionId, role, ex.getMessage(), ex);
            throw ex;
        }
    }
}
