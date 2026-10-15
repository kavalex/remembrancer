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
 * Оркестратор завершения сессии (шаг 01-04, WF-2 §4.2, шаги 1–2 и 11–13).
 *
 * <p>Порядок: пометить {@code processing=archive}, собрать ZIP из {@code messages}
 * (только при непустой сессии, D-SESSION-WITHOUT-MESSAGES), затем {@code closeSession}
 * (одна транзакция под writer-lock, D-CONCURRENCY), очистить {@code chat_memory} по
 * {@code conversationId = session_id} (D-B2) и снять флаг {@code processing}.
 * {@code messages} не удаляются (ARCHITECTURE §17).
 *
 * <p>Идемпотентность — на уровне {@code closeSession} ({@code WHERE ended_at IS NULL},
 * FR-RP-04): повторный триггер для закрытой сессии — no-op. Очередь
 * ({@code pending_operations}) не используется: диалог в очередь не ставится
 * (D-DIALOG-NO-QUEUE, I-22).
 *
 * <p>Сбои архивации/закрытия — {@code ERROR} (D-FAIL-FAST): сессия остаётся активной,
 * {@code processing} не очищается; повтор — при следующем триггере или при старте
 * (crash-recovery).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SessionEndService {

    /** Период проверки таймаута неактивности (WF-2 §4.1). */
    private static final long TIMEOUT_CHECK_PERIOD_SECONDS = 60;

    private static final String STEP_ARCHIVE = "archive";

    private final SessionRepository sessionRepository;
    private final SessionService sessionService;
    private final SessionArchiveService archiveService;
    private final MessageRepository messageRepository;
    private final ProcessingRepository processingRepository;
    private final ConcurrencyGuard concurrencyGuard;
    private final TransactionTemplate transactionTemplate;
    private final RemembrancerProperties properties;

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
     */
    public void endSession(String endReason) {
        Optional<SessionRow> active = sessionRepository.findActive();
        if (active.isEmpty()) {
            log.info("Завершение сессии: активной сессии нет (endReason={}) — no-op", endReason);
            return;
        }
        endActiveSession(active.get(), endReason);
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
            endActiveSession(session, "crash");
        } catch (RuntimeException ex) {
            log.error("Crash-recovery: не удалось закрыть сессию {}: {}",
                    session.sessionId(), ex.getMessage(), ex);
        }
    }

    private void endActiveSession(SessionRow session, String endReason) {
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

        // chat_memory: очистка по conversationId (D-B2); сессия уже закрыта, сбой не блокирует.
        try {
            sessionService.clearHistory(sessionId);
        } catch (RuntimeException ex) {
            log.error("Не удалось очистить chat_memory сессии {}: {}", sessionId, ex.getMessage(), ex);
        }
        sessionService.resetAfterSessionEnd();

        processingRepository.clear();
        log.info("Сессия {} завершена (endReason={}, реплик={}, archivePath={})",
                sessionId, endReason, messages.size(), archivePath);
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
                endSession("timeout");
            }
        } catch (RuntimeException ex) {
            log.error("Ошибка проверки таймаута неактивности: {}", ex.getMessage(), ex);
        }
    }
}
