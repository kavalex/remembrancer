package kavalex.remembrancer.services;

import kavalex.remembrancer.storage.SessionRepository;
import kavalex.remembrancer.storage.SessionRow;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.Optional;

/**
 * Жизненный цикл сессии диалога (шаг 01-01, ARCHITECTURE §4, WF-1).
 *
 * <p>Идентичность диалога — активная строка {@code sessions}
 * ({@code ended_at IS NULL}, {@code end_reason IS NULL}, D-SESSION-ACTIVE-NULLABLE).
 * Контекст модели живёт в {@code chat_memory} под {@code conversationId = session_id}
 * (D-B3); очистка — при {@code /end} и {@code /new} (D-B2, примитив {@link #clearHistory()}).
 *
 * <p>{@code currentSessionId} — только кэш; источник истины — таблица {@code sessions}.
 */
@Slf4j
@Service
public class SessionService {

    /** Длина hex-идентификатора сессии (шаг требует ≥ 12). */
    private static final int SESSION_HEX_LENGTH = 16;

    private static final SecureRandom RANDOM = new SecureRandom();

    private final SessionRepository sessionRepository;
    private final ChatMemory chatMemory;
    private final String dialogModel;

    private volatile String currentSessionId;

    public SessionService(
            SessionRepository sessionRepository,
            ChatMemory chatMemory,
            @Value("${spring.ai.ollama.chat.options.model:}") String dialogModel) {
        this.sessionRepository = sessionRepository;
        this.chatMemory = chatMemory;
        this.dialogModel = dialogModel;
    }

    /**
     * Активная сессия текущего запуска: существующая ({@code ended_at IS NULL}) либо
     * только что созданная. Активная строка появляется до записи реплик.
     */
    public SessionRow getOrCreateActive() {
        Optional<SessionRow> active = sessionRepository.findActive();
        if (active.isPresent()) {
            currentSessionId = active.get().sessionId();
            return active.get();
        }
        SessionRow created = createActiveSession();
        sessionRepository.insert(created);
        currentSessionId = created.sessionId();
        log.info("Начата сессия {} (model={})", created.sessionId(), created.model());
        return created;
    }

    /**
     * Идентификатор активной сессии (создаёт при отсутствии).
     */
    public String sessionId() {
        String cached = currentSessionId;
        return cached != null ? cached : getOrCreateActive().sessionId();
    }

    /**
     * Активная сессия текущего запуска.
     */
    public SessionRow current() {
        return getOrCreateActive();
    }

    /**
     * Увеличивает {@code message_count} после записи реплики.
     */
    public void incrementMessageCount(String sessionId) {
        sessionRepository.incrementMessageCount(sessionId);
    }

    /**
     * Очищает контекст модели для текущего {@code conversationId} (D-B2).
     *
     * <p>Не удаляет {@code messages}: сырой диалог остаётся для архивации
     * ({@code DATA_MODEL §4}, {@code ARCHITECTURE §17}). Вызывается из {@code /end}
     * ({@code 01-04}) и {@code /new} ({@code 03-08}).
     */
    public void clearHistory() {
        String id = sessionId();
        chatMemory.clear(id);
        log.info("История chat_memory очищена (conversationId={})", id);
    }

    private SessionRow createActiveSession() {
        return new SessionRow(
                "session-" + randomHex(),
                Instant.now(),
                null,
                null,
                dialogModel,
                0,
                null,
                null,
                false);
    }

    private static String randomHex() {
        byte[] bytes = new byte[(SESSION_HEX_LENGTH + 1) / 2];
        RANDOM.nextBytes(bytes);
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(Character.forDigit((b >> 4) & 0xF, 16));
            sb.append(Character.forDigit(b & 0xF, 16));
        }
        return sb.substring(0, SESSION_HEX_LENGTH);
    }
}
