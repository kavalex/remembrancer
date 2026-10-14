package kavalex.remembrancer.storage;

import java.time.Instant;
import java.util.List;

/**
 * Порт записи и чтения сырых реплик диалога (шаг 01-01, DATA_MODEL §3.1).
 *
 * <p>Только {@code user}/{@code assistant} (I-15); {@code role} ограничен
 * {@code CHECK}-констрейнтом схемы. Транзакционность пары «{@code chat_memory} +
 * {@code messages}» — {@code 01-03}.
 */
public interface MessageRepository {

    /**
     * Добавляет реплику.
     *
     * @param role {@code user} или {@code assistant}
     */
    void append(String sessionId, String role, String content, Instant ts);

    /**
     * Реплики сессии в порядке записи ({@code ORDER BY ts, id}).
     */
    List<MessageRow> findBySessionId(String sessionId);
}
