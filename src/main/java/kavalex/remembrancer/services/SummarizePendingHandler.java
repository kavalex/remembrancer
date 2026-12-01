package kavalex.remembrancer.services;

import kavalex.remembrancer.storage.MessageRepository;
import kavalex.remembrancer.storage.PendingOperationRow;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * Обработчик отложенной суммаризации (шаг 06-03).
 *
 * <p>Сценарий: сессия закрылась, но LLM была недоступна — саммари не создано. Сессия
 * уходит в очередь, и когда LLM вернётся, суммаризация повторяется по репликам сессии.
 *
 * <p><b>Идемпотентность.</b> Повтор возможен (сбой уже после вставки саммари), поэтому
 * обработчик идёт через {@link ArchiveProcessingService#createSummary(String)}: тот
 * сверяет {@code content_hash} и не создаёт дубликат (I-27).
 *
 * <p><b>Тема берётся из сессии</b>, а не из payload: тема сохраняется в строке
 * {@code sessions} и не меняется после закрытия сессии.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SummarizePendingHandler implements PendingOperationHandler {

    private final MessageRepository messageRepository;
    private final ArchiveProcessingService archiveProcessingService;

    @Override
    public PendingOperationType type() {
        return PendingOperationType.SUMMARIZE;
    }

    /**
     * Строит payload операции: идентификатор сессии.
     *
     * <p>Формат намеренно простой — однозначного идентификатора достаточно: остальное
     * (реплики, тема) сервис дочитывает из базы.
     */
    public String payload(String sessionId) {
        return sessionId;
    }

    @Override
    public void handle(PendingOperationRow operation) {
        String sessionId = operation.payload();
        if (sessionId == null || sessionId.isBlank()) {
            throw new PermanentOperationException(
                    "У операции " + operation.id() + " не указан идентификатор сессии");
        }
        if (messageRepository.findBySessionId(sessionId).isEmpty()) {
            throw new PermanentOperationException(
                    "У сессии " + sessionId + " нет реплик — суммарировать нечего");
        }
        String summaryId = archiveProcessingService.createSummary(sessionId);
        log.info("Саммари {} создано по отложенной операции {}", summaryId, operation.id());
    }
}
