package kavalex.remembrancer.services;

import jakarta.annotation.PostConstruct;
import kavalex.remembrancer.properties.RemembrancerProperties;
import kavalex.remembrancer.storage.MessageRepository;
import kavalex.remembrancer.storage.MessageRow;
import kavalex.remembrancer.storage.ProcessingRepository;
import kavalex.remembrancer.storage.SessionRepository;
import kavalex.remembrancer.storage.SessionRow;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Оркестратор завершения сессии (шаг 01-04, WF-2 §4.2, шаги 02-02).
 *
 * <p>Порядок: пометить {@code processing=archive}, собрать ZIP из {@code messages}
 * (только при непустой сессии, D-SESSION-WITHOUT-MESSAGES), затем {@code closeSession}
 * (одна транзакция под writer-lock, D-CONCURRENCY), суммаризация (шаг 02-02),
 * очистить {@code chat_memory} по {@code conversationId = session_id} (D-B2) и снять
 * флаг {@code processing}. {@code messages} не удаляются (ARCHITECTURE §17).
 *
 * <p>Сбой суммаризации не ломает закрытие сессии: очистка — в {@code finally};
 * исключение пробрасывается наружу (D-FAIL-FAST). Сбой на архивации/{@code closeSession} —
 * {@code processing} не очищается (маркер для crash-recovery).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SessionEndService {

    /** Период проверки таймаута неактивности (WF-2 §4.1). */
    private static final long TIMEOUT_CHECK_PERIOD_SECONDS = 60;

    private static final String STEP_ARCHIVE = "archive";
    private static final String STEP_SUMMARIZE = "summarize";

    private final SessionRepository sessionRepository;
    private final SessionService sessionService;
    private final SessionArchiveService archiveService;
    private final MessageRepository messageRepository;
    private final ProcessingRepository processingRepository;
    private final ConcurrencyGuard concurrencyGuard;
    private final TransactionTemplate transactionTemplate;
    private final RemembrancerProperties properties;
    private final SummarizationService summarizationService;
    private final SummaryService summaryService;

    @Qualifier("sessionTimeoutScheduler")
    private final ScheduledExecutorService sessionTimeoutScheduler;

    /**
     * Запускает периодическую проверку таймаута неактивности (WF-2 §4.1).
     */
    @PostConstruct
    public void startTimeoutMonitor() {
        sessionTimeoutScheduler.scheduleWithFixedDelay(
                this::checkIdleTimeout,
                TIMEOUT_CHECK_PERIOD_SECONDS,
                TIMEOUT_CHECK_PERIOD_SECONDS,
                TimeUnit.SECONDS);
    }

    /**
     * Завершает активную сессию. Нет активной сессии — no-op (повторный триггер безопасен).
     *
     * @param endReason {@code user_command|timeout|shutdown|crash} (I-2)
     * @return результат завершения или {@code Optional.empty()} при отсутствии активной сессии
     */
    public Optional<SessionEndOutcome> endActiveSession(String endReason) {
        Optional<SessionRow> active = sessionRepository.findActive();
        if (active.isEmpty()) {
            log.info("Завершение сессии: активной сессии нет (endReason={}) — no-op", endReason);
            return Optional.empty();
        }
        return Optional.of(doEndActiveSession(active.get(), endReason));
    }

    /**
     * Закрывает сессию, оставшуюся активной с прошлого запуска, как {@code crash}
     * (шаг 01-04, FR-RP-05, WF-2 §4.5). Вызывается при старте до первого
     * {@code getOrCreateActive()} (см. {@code StartupInitializer}).
     *
     * <p>Ошибка восстановления не прерывает запуск: логируется {@code ERROR}, сессия
     * остаётся активной и будет закрыта при следующем старте.
     */
    public void recoverCrashedSession() {
        Optional<SessionRow> active = sessionRepository.findActive();
        if (active.isEmpty()) {
            return;
        }
        SessionRow session = active.get();
        log.warn("Обнаружена незакрытая сессия прошлого запуска {} — закрытие как crash",
                session.sessionId());
        try {
            doEndActiveSession(session, "crash");
        } catch (RuntimeException ex) {
            log.error("Crash-recovery: не удалось закрыть сессию {}: {}",
                    session.sessionId(), ex.getMessage(), ex);
        }
    }

    /**
     * Основная логика завершения сессии: архивация → закрытие → суммаризация → очистка.
     *
     * @param session   активная сессия
     * @param endReason причина завершения
     * @return результат завершения с саммари (или без — для пустой сессии)
     */
    private SessionEndOutcome doEndActiveSession(SessionRow session, String endReason) {
        String sessionId = session.sessionId();
        processingRepository.setActive(STEP_ARCHIVE, sessionId);

        List<MessageRow> messages = messageRepository.findBySessionId(sessionId);
        Instant endedAt = Instant.now();
        String archivePath = messages.isEmpty()
                ? null
                : archiveService.archive(session, messages, endReason, endedAt);

        // ZIP создан вне транзакции; закрытие строки — одной транзакцией под writer-lock.
        concurrencyGuard.withWriteLock(() ->
                transactionTemplate.executeWithoutResult(status ->
                        sessionRepository.closeSession(
                                sessionId, endedAt, endReason, archivePath, messages.size())));

        Optional<SummaryContent> summaryOpt = Optional.empty();
        try {
            if (!messages.isEmpty()) {
                processingRepository.setActive(STEP_SUMMARIZE, sessionId);
                SummaryContent c = summarizationService.summarize(messages);
                String id = summaryService.persistSessionSummary(sessionId, c);
                summaryOpt = Optional.of(c);
                log.info("Саммари сессии {} создано (summaryId={})", sessionId, id);
            } else {
                log.info("Сессия {} без реплик — саммари не создаётся", sessionId);
            }
        } finally {
            // chat_memory: очистка по conversationId (D-B2); сессия уже закрыта, сбой не блокирует.
            try {
                sessionService.clearHistory(sessionId);
            } catch (RuntimeException ex) {
                log.error("Не удалось очистить chat_memory сессии {}: {}", sessionId, ex.getMessage(), ex);
            }
            sessionService.resetAfterSessionEnd();
            processingRepository.clear();
        }

        log.info("Сессия {} завершена (endReason={}, реплик={}, archivePath={})",
                sessionId, endReason, messages.size(), archivePath);
        return new SessionEndOutcome(sessionId, summaryOpt);
    }

    private void checkIdleTimeout() {
        try {
            if (sessionRepository.findActive().isEmpty()) {
                return;
            }
            Duration timeout = Duration.ofMinutes(properties.getSession().getTimeoutMinutes());
            Instant last = sessionService.lastActivityAt();
            if (Instant.now().isAfter(last.plus(timeout))) {
                log.info("Таймаут неактивности ({} мин) — завершение сессии",
                        properties.getSession().getTimeoutMinutes());
                endActiveSession("timeout");
            }
        } catch (RuntimeException ex) {
            log.error("Ошибка проверки таймаута неактивности: {}", ex.getMessage(), ex);
        }
    }
}
