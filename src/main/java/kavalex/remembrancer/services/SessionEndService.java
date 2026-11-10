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
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Оркестратор завершения сессии (шаг 01-04, WF-2 §4.2, шаги 02-02).
 *
 * <p>Порядок: под writer-lock (весь поток целиком, аудит фазы 01 — риск 3):
 * отменить активный стрим и сохранить частичный ответ (порт
 * {@link DialogStreamControl}, до снапшота сообщений — FR-RP-03), пометить
 * {@code processing=archive}, собрать ZIP из {@code messages} (только при непустой
 * сессии, D-SESSION-WITHOUT-MESSAGES), затем {@code closeSession} (одна транзакция),
 * суммаризация (шаг 02-02), очистить {@code chat_memory} по
 * {@code conversationId = session_id} (D-B2) и снять флаг {@code processing}.
 * {@code messages} не удаляются (ARCHITECTURE §17).
 *
 * <p>Второй одновременный триггер (кнопка/таймаут/shutdown) ждёт лок и находит
 * сессию уже закрытой — no-op. {@link ObjectProvider} разрывает конструкторный цикл
 * {@code ChatController ↔ SessionEndService} (порт живёт в UI-слое).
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

    /** Шаг «архивация сырого диалога» (I-23: правка заблокирована). */
    public static final String STEP_ARCHIVE = "archive";

    /** Шаг «суммаризация» (I-23: правка заблокирована). */
    public static final String STEP_SUMMARIZE = "summarize";

    /** Шаг «сохранение результата» (I-23: правка заблокирована). */
    public static final String STEP_PERSIST = "persist";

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
    private final ObjectProvider<DialogStreamControl> streamControlProvider;

    @Qualifier("sessionTimeoutScheduler")
    private final TaskScheduler sessionTimeoutScheduler;

    /**
     * Запускает периодическую проверку таймаута неактивности (WF-2 §4.1).
     *
     * <p><b>Почему с начальной задержкой (05-audit-58).</b> Перегрузка
     * {@code scheduleWithFixedDelay(task, Duration)} по контракту Spring стартует
     * «as soon as possible», то есть первый тик уходит <b>сразу при создании бина</b> —
     * а {@code @PostConstruct} выполняется до {@code ApplicationRunner}, где
     * {@code StartupInitializer} прогоняет Flyway. На чистом workspace монитор
     * обращался к ещё не созданной таблице {@code sessions} и писал ERROR в лог
     * при каждом первом старте. Проверка таймаута не имеет смысла раньше, чем через
     * период: активной сессии в этот момент быть не может.
     */
    @PostConstruct
    public void startTimeoutMonitor() {
        Duration period = Duration.ofSeconds(TIMEOUT_CHECK_PERIOD_SECONDS);
        sessionTimeoutScheduler.scheduleWithFixedDelay(
                this::checkIdleTimeout,
                Instant.now().plus(period),
                period);
    }

    /**
     * Завершает активную сессию. Нет активной сессии — no-op (повторный триггер безопасен).
     *
     * @param endReason {@code user_command|timeout|shutdown|crash} (I-2)
     * @return результат завершения или {@code Optional.empty()} при отсутствии активной сессии
     */
    public Optional<SessionEndOutcome> endActiveSession(String endReason) {
        return doEndActiveSession(endReason);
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
        log.warn("Обнаружена незакрытая сессия прошлого запуска {} — закрытие как crash",
                active.get().sessionId());
        try {
            doEndActiveSession("crash");
        } catch (RuntimeException ex) {
            log.error("Crash-recovery: не удалось закрыть сессию {}: {}",
                    active.get().sessionId(), ex.getMessage(), ex);
        }
    }

    /**
     * Основная логика завершения сессии под writer-lock целиком
     * (шаг 01-04, риск 3): отмена стрима → архивация → закрытие → суммаризация → очистка.
     * Активная сессия повторно выбирается уже под локом — второй триггер получает no-op.
     *
     * @param endReason причина завершения
     * @return результат завершения; {@code Optional.empty()} — активной сессии нет
     */
    private Optional<SessionEndOutcome> doEndActiveSession(String endReason) {
        return concurrencyGuard.withWriteLock(() -> {
            Optional<SessionRow> active = sessionRepository.findActive();
            if (active.isEmpty()) {
                log.info("Завершение сессии: активной сессии нет (endReason={}) — no-op", endReason);
                return Optional.<SessionEndOutcome>empty();
            }
            String sessionId = active.get().sessionId();

            // Любая причина закрытия сначала отменяет активный стрим и сохраняет
            // частичный ответ ассистента — до снапшота messages (FR-RP-03, риск 5).
            DialogStreamControl control = streamControlProvider.getIfAvailable();
            if (control != null) {
                control.abortAndPersistPartial();
            }

            processingRepository.setActive(STEP_ARCHIVE, sessionId);

            List<MessageRow> messages = messageRepository.findBySessionId(sessionId);
            Instant endedAt = Instant.now();
            String archivePath = messages.isEmpty()
                    ? null
                    : archiveService.archive(active.get(), messages, endReason, endedAt);

            // ZIP создан вне транзакции; закрытие строки — одной транзакцией
            // под тем же writer-lock.
            transactionTemplate.executeWithoutResult(status ->
                    sessionRepository.closeSession(
                            sessionId, endedAt, endReason, archivePath, messages.size()));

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
                    log.error("Не удалось очистить chat_memory сессии {}: {}",
                            sessionId, ex.getMessage(), ex);
                }
                sessionService.resetAfterSessionEnd();
                processingRepository.clear();
            }

            log.info("Сессия {} завершена (endReason={}, реплик={}, archivePath={})",
                    sessionId, endReason, messages.size(), archivePath);
            return Optional.of(new SessionEndOutcome(sessionId, summaryOpt));
        });
    }

    private void checkIdleTimeout() {
        try {
            if (sessionRepository.findActive().isEmpty()) {
                return;
            }
            Duration timeout = Duration.ofMinutes(properties.session().timeoutMinutes());
            Instant last = sessionService.lastActivityAt();
            if (Instant.now().isAfter(last.plus(timeout))) {
                log.info("Таймаут неактивности ({} мин) — завершение сессии",
                        properties.session().timeoutMinutes());
                endActiveSession("timeout");
            }
        } catch (RuntimeException ex) {
            log.error("Ошибка проверки таймаута неактивности: {}", ex.getMessage(), ex);
        }
    }
}
