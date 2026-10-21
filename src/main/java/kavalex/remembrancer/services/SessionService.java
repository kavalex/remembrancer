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

    private final Object sessionLock = new Object();

    private volatile String currentSessionId;

    /**
     * Момент последней активности диалога (шаг 01-04, WF-2 §4.1): обновляется
     * {@link #touch()} при каждой отправленной реплике. Используется монитором
     * таймаута неактивности ({@code remembrancer.session.timeout-minutes}).
     */
    private volatile Instant lastActivityAt = Instant.now();

    public SessionService(
            SessionRepository sessionRepository,
            ChatMemory chatMemory,
            @Value("${spring.ai.ollama.chat.options.model:qwen2.5:14b-instruct}") String dialogModel) {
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

    public String getOrCreateActiveAtomicId() {
        synchronized (sessionLock) {
            getOrCreateActive();
            return currentSessionId;
        }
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
     * Used by Phase 20 — natural language access; read-only path.
     */
    public SessionRow current() {
        return getOrCreateActive();
    }

    /**
     * Очищает контекст модели для текущего {@code conversationId} (D-B2).
     *
     * <p>Не удаляет {@code messages}: сырой диалог остаётся для архивации
     * ({@code DATA_MODEL §4}, {@code ARCHITECTURE §17}). Вызывается из {@code /end}
     * ({@code 01-04}) и {@code /new} ({@code 03-08}).
     */
    public void clearHistory() {
        clearHistory(sessionId());
    }

    /**
     * Очищает контекст модели для указанного {@code conversationId} (шаг 01-04, D-B2).
     * Не создаёт новую сессию. {@code messages} не трогает (ARCHITECTURE §17).
     */
    public void clearHistory(String sessionId) {
        chatMemory.clear(sessionId);
        log.info("История chat_memory очищена (conversationId={})", sessionId);
    }

    /**
     * Отмечает активность диалога (шаг 01-04): вызывается при отправке реплики,
     * сбрасывает таймер неактивности (WF-2 §4.1).
     */
    public void touch() {
        lastActivityAt = Instant.now();
    }

    /**
     * Момент последней активности диалога и его {@code conversationId} — для монитора
     * таймаута неактивности (шаг 01-04).
     */
    public Instant lastActivityAt() {
        return lastActivityAt;
    }

    /**
     * Тема активной сессии; {@code null}, если тема ещё не назначена (шаг 03-05,
     * FR-G-02). Greeting-router вызывается только при {@code null}, поэтому повторный
     * инференс по второй реплике не тратит CPU.
     */
    public String currentTopicId() {
        return getOrCreateActive().topicId();
    }

    /**
     * Привязывает тему к активной сессии (шаг 03-05): авто-выбор greeting-router
     * или ручной выбор пользователя (03-07).
     *
     * <p>{@code null} — «Без темы»: сессия продолжается, но остальные саммари этой
     * сессии не привязываются к теме (FR-G-02, WF-2 §4.3).
     */
    public void assignTopic(String sessionId, String topicId) {
        sessionRepository.assignTopic(sessionId, topicId);
        log.info("Тема сессии назначена: sessionId={}, topicId={}", sessionId, topicId);
    }

    /**
     * Сбрасывает кэш активной сессии после её завершения (шаг 01-04): следующий
     * {@link #sessionId()} создаст новую сессию. Источник истины — таблица
     * {@code sessions}, кэш лишь ускоряет доступ.
     */
    public void resetAfterSessionEnd() {
        currentSessionId = null;
        lastActivityAt = Instant.now();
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
