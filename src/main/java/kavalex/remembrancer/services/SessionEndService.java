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
import org.springframework.context.ApplicationEventPublisher;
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
 * <p>Порядок: под writer-lock (транзакционные шаги — аудит 2026-11-20):
 * отменить активный стрим и сохранить частичный ответ (порт
 * {@link DialogStreamControl}, до снапшота сообщений — FR-RP-03), пометить
 * {@code processing=archive}, собрать ZIP из {@code messages} (только при непустой
 * сессии, D-SESSION-WITHOUT-MESSAGES), затем {@code closeSession} (одна транзакция).
 * Суммаризация (шаг 02-02) идёт <b>вне лока</b> — это HTTP-вызов к локальной модели,
 * и держать единственное соединение writer-пула десятки секунд нельзя. Затем очищается
 * {@code chat_memory} по {@code conversationId = session_id} (D-B2) и снимается флаг
 * {@code processing}. {@code messages} не удаляются (ARCHITECTURE §17).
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
    public static final String STEP_ARCHIVE = ProcessingSteps.ARCHIVE;

    /** Шаг «суммаризация» (I-23: правка заблокирована). */
    public static final String STEP_SUMMARIZE = ProcessingSteps.SUMMARIZE;

    /** Шаг «сохранение результата» (I-23: правка заблокирована). */
    public static final String STEP_PERSIST = ProcessingSteps.PERSIST;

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
    private final PendingOperationsService pendingOperationsService;
    private final SummarizePendingHandler summarizePendingHandler;
    private final ObjectProvider<DialogStreamControl> streamControlProvider;
    private final ApplicationEventPublisher eventPublisher;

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
     * Основная логика завершения сессии.
     *
     * <p><b>Две фазы (аудит 2026-11-20).</b> Раньше весь поток целиком шёл под
     * writer-lock, включая LLM-вызов суммаризации и HTTP-вызов эмбеддинга. Writer-pool
     * имеет одно соединение, поэтому на время суммаризации (десятки секунд на локальной
     * модели) <b>все</b> записи приложения вставали в очередь — включая сохранение
     * реплик диалога. Теперь лок держится только на транзакционных шагах:
     *
     * <ol>
     *   <li><b>под локом</b> — выбор активной сессии, отмена стрима, архив, закрытие
     *       сессии; второй одновременный триггер после этого находит сессию закрытой и
     *       получает no-op;</li>
     *   <li><b>вне лока</b> — LLM-суммаризация и запись саммари: HTTP-вызовы не должны
     *       держать единственное соединение writer-пула. Правка при этом остаётся
     *       заблокированной: {@code processing} переводится в шаг {@code summarize}
     *       (I-23), а {@link EditingGuard} смотрит именно на активный шаг.</li>
     * </ol>
     *
     * @param endReason причина завершения
     * @return результат завершения; {@code Optional.empty()} — активной сессии нет
     */
    private Optional<SessionEndOutcome> doEndActiveSession(String endReason) {
        EndedSession ended = concurrencyGuard.withWriteLock(() -> closeActiveSession(endReason));
        if (ended == null) {
            return Optional.empty();
        }

        Optional<SummaryContent> summaryOpt = Optional.empty();
        try {
            if (!ended.messages().isEmpty()) {
                // Маркер шага — под локом (быстрая запись), сам LLM-вызов — вне лока.
                concurrencyGuard.withWriteLock(
                        () -> processingRepository.setActive(STEP_SUMMARIZE, ended.sessionId()));
                eventPublisher.publishEvent(new ProcessingStepChanged(STEP_SUMMARIZE));
                SummaryContent c;
                try {
                    c = summarizationService.summarize(ended.messages());
                } catch (RuntimeException e) {
                    // LLM недоступна: операция уходит в очередь и повторится сама
                    // (шаг 06-03, FR-S-08). Ошибка по-прежнему пробрасывается наружу —
                    // пользователь видит, что саммари не создано (D-FAIL-FAST).
                    pendingOperationsService.enqueue(
                            PendingOperationType.SUMMARIZE,
                            ended.sessionId(),
                            summarizePendingHandler.payload(ended.sessionId()));
                    throw e;
                }
                // Последний критичный шаг — запись саммари (I-23): блокировка снимается
                // только в finally, когда processing очищен.
                concurrencyGuard.withWriteLock(
                        () -> processingRepository.setActive(STEP_PERSIST, ended.sessionId()));
                eventPublisher.publishEvent(new ProcessingStepChanged(STEP_PERSIST));
                String id = summaryService.persistSessionSummary(
                        ended.sessionId(), ended.topicId(), c);
                summaryOpt = Optional.of(c);
                log.info("Саммари сессии {} создано (summaryId={})", ended.sessionId(), id);
            } else {
                log.info("Сессия {} без реплик — саммари не создаётся", ended.sessionId());
            }
        } finally {
            // chat_memory: очистка по conversationId (D-B2); сессия уже закрыта, сбой не блокирует.
            try {
                concurrencyGuard.withWriteLock(() -> sessionService.clearHistory(ended.sessionId()));
            } catch (RuntimeException ex) {
                log.error("Не удалось очистить chat_memory сессии {}: {}",
                        ended.sessionId(), ex.getMessage(), ex);
            }
            sessionService.resetAfterSessionEnd();
            concurrencyGuard.withWriteLock(() -> processingRepository.clear());
            eventPublisher.publishEvent(ProcessingStepChanged.idle());
        }

        log.info("Сессия {} завершена (endReason={}, реплик={}, archivePath={})",
                ended.sessionId(), endReason, ended.messages().size(), ended.archivePath());
        return Optional.of(new SessionEndOutcome(ended.sessionId(), summaryOpt));
    }

    /**
     * Первая фаза завершения — целиком под writer-lock: выбор сессии, отмена стрима,
     * архив и закрытие сессии (одна транзакция).
     *
     * @return закрытая сессия или {@code null}, если активной сессии не было
     */
    private EndedSession closeActiveSession(String endReason) {
        Optional<SessionRow> active = sessionRepository.findActive();
        if (active.isEmpty()) {
            log.info("Завершение сессии: активной сессии нет (endReason={}) — no-op", endReason);
            return null;
        }
        String sessionId = active.get().sessionId();

        // Любая причина закрытия сначала отменяет активный стрим и сохраняет
        // частичный ответ ассистента — до снапшота messages (FR-RP-03, риск 5).
        DialogStreamControl control = streamControlProvider.getIfAvailable();
        if (control != null) {
            control.abortAndPersistPartial();
        }

        processingRepository.setActive(STEP_ARCHIVE, sessionId);
        eventPublisher.publishEvent(new ProcessingStepChanged(STEP_ARCHIVE));

        List<MessageRow> messages = messageRepository.findBySessionId(sessionId);
        Instant endedAt = Instant.now();
        String archivePath = messages.isEmpty()
                ? null
                : archiveService.archive(active.get(), messages, endReason, endedAt);

        // ZIP создан вне транзакции; закрытие строки — одной транзакцией.
        transactionTemplate.executeWithoutResult(status ->
                sessionRepository.closeSession(
                        sessionId, endedAt, endReason, archivePath, messages.size()));

        return new EndedSession(sessionId, active.get().topicId(), messages, archivePath);
    }

    /**
     * Закрытая сессия: всё, что нужно для второй фазы (суммаризация).
     *
     * @param sessionId   идентификатор сессии
     * @param topicId     тема сессии на момент закрытия (может быть {@code null})
     * @param messages    снимок реплик диалога
     * @param archivePath путь к ZIP-архиву (может быть {@code null})
     */
    private record EndedSession(String sessionId, String topicId, List<MessageRow> messages,
                                String archivePath) {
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
