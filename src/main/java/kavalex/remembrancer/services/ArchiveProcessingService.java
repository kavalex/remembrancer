package kavalex.remembrancer.services;

import kavalex.remembrancer.storage.MessageRepository;
import kavalex.remembrancer.storage.MessageRow;
import kavalex.remembrancer.storage.SessionRepository;
import kavalex.remembrancer.storage.SessionRow;
import kavalex.remembrancer.storage.SummaryRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Optional;

/**
 * Разбор архива сессии: просмотр/создание/перегенерация/удаление её саммари
 * (шаг 04-03, FR-M-06, WF-8).
 *
 * <p>Транскрипт читается только из {@code messages}: при завершении сессии реплики
 * не удаляются (ARCHITECTURE §17), а {@code SessionArchiveService} умеет только
 * писать ZIP, не читать.
 *
 * <p>Сбой LLM пробрасывается наружу (D-FAIL-FAST); очередь {@code pending_operations}
 * появится в Phase 6 (FR-S-08).
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class ArchiveProcessingService {

    private final SummaryRepository summaryRepository;
    private final MessageRepository messageRepository;
    private final SessionRepository sessionRepository;
    private final SummarizationService summarizationService;
    private final SummaryService summaryService;
    private final SummaryRegenerationService regenerationService;

    /**
     * Саммари сессии в порядке создания.
     */
    public List<SummaryRef> summariesOf(String sessionId) {
        List<SummaryRef> refs = summaryRepository.findBySession(sessionId).stream()
                .map(SummaryService::toRef)
                .toList();
        log.debug("Сессия {}: {} саммари", sessionId, refs.size());
        return refs;
    }

    /**
     * Создаёт новое саммари по репликам сессии.
     *
     * <p>Идемпотентность (шаг 04-audit-fixup/03, I-27): если у сессии уже есть актуальное
     * саммари с тем же содержимым ({@code content_hash}), возвращается его идентификатор без
     * вставки. Проверка идёт <b>по содержимому</b>, а не по факту наличия саммари, иначе
     * нарушился бы WF-8 шаг 4 («Добавить саммари» → новое рядом со старыми).
     *
     * @return {@code summary_id} нового (или уже существующего идентичного) саммари
     * @throws IllegalStateException если у сессии нет реплик
     */
    public String createSummary(String sessionId) {
        List<MessageRow> transcript = messageRepository.findBySessionId(sessionId);
        if (transcript.isEmpty()) {
            throw new IllegalStateException(
                    "Нет реплик для сессии " + sessionId + " — саммари создать нельзя");
        }
        SummaryContent content = summarizationService.summarize(transcript);
        String hash = SummaryService.sha256Hex(SummaryService.renderMarkdown(content));

        Optional<String> existing = summaryRepository
                .findBySessionAndHash(sessionId, hash)
                .map(row -> row.summaryId());
        if (existing.isPresent()) {
            log.info("Саммари с тем же содержимым уже есть: сессия {}, {}", sessionId, existing.get());
            return existing.get();
        }

        String topicId = sessionRepository.findById(sessionId)
                .map(SessionRow::topicId)
                .orElse(null);
        String summaryId = summaryService.persistSessionSummary(sessionId, topicId, content);
        log.info("Саммари создано вручную для сессии {}: {}", sessionId, summaryId);
        return summaryId;
    }

    /**
     * Удаляет саммари (делегирует {@link SummaryService#deleteSummary(String)}).
     */
    public void deleteSummary(String summaryId) {
        summaryService.deleteSummary(summaryId);
    }

    /**
     * Перегенерирует саммари (делегирует {@link SummaryRegenerationService#regenerate(String)}).
     *
     * @return {@code summary_id} новой ревизии
     */
    public String regenerate(String summaryId) {
        return regenerationService.regenerate(summaryId);
    }
}
