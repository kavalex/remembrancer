package kavalex.remembrancer.services;

import kavalex.remembrancer.storage.MessageRepository;
import kavalex.remembrancer.storage.MessageRow;
import kavalex.remembrancer.storage.SummaryRepository;
import kavalex.remembrancer.storage.SummaryRow;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;

/**
 * Перегенерация содержимого саммари (шаг 04-02, FR-M-05, FR-M-06).
 *
 * <p>Новая ревизия вставляется отдельной строкой, старая помечается
 * {@code superseded_by} — история сохраняется (FR-M-05, «по умолчанию
 * {@code superseded_by}»). Обе записи выполняются в одной транзакции под writer-lock:
 * «старая помечена» и «новая создана» не могут разъехаться (D-CONCURRENCY).
 *
 * <p>Транскрипт читается только из {@code messages}: саммари не удаляются из
 * {@code messages} при завершении сессии (ARCHITECTURE §17), а читать ZIP
 * {@code SessionArchiveService} не умеет — там только {@code archive(...)}.
 *
 * <p>Сбой LLM пробрасывается наружу (D-FAIL-FAST): старое саммари остаётся
 * валидным, данные не теряются. Очередь {@code pending_operations} не используется —
 * она появится в Phase 6 (FR-S-08).
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class SummaryRegenerationService {

    private final SummaryRepository summaryRepository;
    private final SummaryService summaryService;
    private final SummarizationService summarizationService;
    private final MessageRepository messageRepository;
    private final EmbeddingService embeddingService;
    private final ConcurrencyGuard concurrencyGuard;
    private final TransactionTemplate transactionTemplate;

    /**
     * Перегенерирует саммари, создавая новую ревизию.
     *
     * @param summaryId идентификатор устаревающего саммари
     * @return {@code summary_id} новой ревизии
     * @throws EmptyResultDataAccessException если саммари нет
     * @throws IllegalArgumentException      для L3-саммари (уровень без сессии)
     * @throws IllegalStateException         если сессия не имеет реплик
     */
    public String regenerate(String summaryId) {
        SummaryRow old = summaryRepository.findById(summaryId)
                .orElseThrow(() -> new EmptyResultDataAccessException(
                        "Саммари не найдено: " + summaryId, 1));

        if (old.sessionId() == null) {
            throw new IllegalArgumentException(
                    "Перегенерация L3-саммари не поддерживается в этой фазе: " + summaryId);
        }

        List<MessageRow> transcript = messageRepository.findBySessionId(old.sessionId());
        if (transcript.isEmpty()) {
            throw new IllegalStateException(
                    "Нет реплик для сессии " + old.sessionId() + " — перегенерация невозможна");
        }

        SummaryContent content = summarizationService.summarize(transcript);

        SummaryRow revision = summaryService.prepareRevision(old, content);
        float[] vector = embeddingService.embed(revision.content());

        String newId = concurrencyGuard.withWriteLock(() -> transactionTemplate.execute(status -> {
            summaryService.persistRevision(revision, vector);
            summaryRepository.markSuperseded(old.summaryId(), revision.summaryId());
            return revision.summaryId();
        }));

        log.info("Саммари перегенерировано: old={}, new={}", old.summaryId(), newId);
        return newId;
    }
}
