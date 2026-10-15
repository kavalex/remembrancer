package kavalex.remembrancer.services;

import kavalex.remembrancer.storage.MessageRepository;
import kavalex.remembrancer.storage.MessageRow;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * Чтение сырых реплик диалога (шаги 01-01, 01-03, DATA_MODEL §3.1).
 *
 * <p>Фасад над {@link MessageRepository}: UI (оркестратор) не обращается к репозиториям
 * напрямую (ENGINEERING §1, ARCHITECTURE §748). <b>Запись</b> реплик — только через
 * {@link RawPersistService} (единственная точка транзакционной записи, шаг 01-03);
 * этот сервис — read-only.
 *
 * <p>Used by Phase 2 — on-demand summarization.
 */
@Service
@RequiredArgsConstructor
public class MessageService {

    private final MessageRepository messageRepository;

    /**
     * Реплики сессии в порядке записи.
     */
    public List<MessageRow> findBySessionId(String sessionId) {
        return messageRepository.findBySessionId(sessionId);
    }
}
