package kavalex.remembrancer.services;

import kavalex.remembrancer.storage.MessageRepository;
import kavalex.remembrancer.storage.MessageRow;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;

/**
 * Запись и чтение сырых реплик диалога (шаг 01-01, DATA_MODEL §3.1).
 *
 * <p>Фасад над {@link MessageRepository}: UI (оркестратор) не обращается к репозиториям
 * напрямую (ENGINEERING §1, ARCHITECTURE §748). Транзакционность пары
 * «{@code chat_memory} + {@code messages}» — {@code 01-03}.
 */
@Service
@RequiredArgsConstructor
public class MessageService {

    private final MessageRepository messageRepository;

    /**
     * Добавляет реплику с текущим временем (ISO-8601 UTC).
     *
     * @param role {@code user} или {@code assistant}
     */
    public void append(String sessionId, String role, String content) {
        messageRepository.append(sessionId, role, content, Instant.now());
    }

    /**
     * Реплики сессии в порядке записи.
     */
    public List<MessageRow> findBySessionId(String sessionId) {
        return messageRepository.findBySessionId(sessionId);
    }
}
