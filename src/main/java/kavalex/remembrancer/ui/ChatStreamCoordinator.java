package kavalex.remembrancer.ui;

import javafx.application.Platform;
import kavalex.remembrancer.i18n.I18n;
import kavalex.remembrancer.llm.AssistantStream;
import kavalex.remembrancer.llm.AssistantStreamListener;
import kavalex.remembrancer.llm.AssistantStreamer;
import kavalex.remembrancer.llm.GuardrailDeniedException;
import kavalex.remembrancer.services.ConfidenceService;
import kavalex.remembrancer.services.DialogStreamControl;
import kavalex.remembrancer.services.RawPersistService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Координация LLM-стрима и персиста реплик (выделено из {@code ChatController}, FX-10):
 * запуск потока ответа, обработка отказа input guardrail, confidence gating,
 * терминальные события (успех/ошибка), отмена и сохранение частичного ответа.
 *
 * <p><b>Границы (05-audit-52).</b> Этот класс не знает Spring AI и Reactor: поток
 * запускается через {@link AssistantStreamer}, события приходят в
 * {@link AssistantStreamListener}. Здесь остаётся только то, что действительно
 * принадлежит слою {@code ui}: коалесирование токенов, отрисовка, статус-бар и
 * право на единственную запись реплики.
 *
 * <p>Реализует порт {@link DialogStreamControl} (объявлен в {@code services}, реализация
 * в {@code ui} — ENGINEERING §1): {@code SessionEndService} вызывает
 * {@link #abortAndPersistPartial()} до снапшота сообщений при любом триггере закрытия
 * сессии (FR-RP-03, шаг 01-04, риск 5).
 *
 * <p><b>Input guardrail.</b> Проверка ввода выполняется в цепочке советников
 * {@code dialogChatClient} (<b>до</b> модели, D-GUARDRAILS-IN-CHAIN), поэтому здесь нет
 * отдельного шага «guardrail параллельно генерации»: отказ приходит сюда как
 * {@link GuardrailDeniedException} в терминальном событии. Это исключает
 * гонку «отменить ещё не созданную подписку» и лишние ~400 мс задержки перед первым
 * токеном.
 *
 * <p>События стрима приходят с реактивных потоков; JavaFX обновляется только
 * через {@link Platform#runLater(Runnable)} — Application Thread не блокируется (FR-D-03).
 * При сбое LLM сообщение показывается в UI и <b>не</b> ставится в очередь
 * (D-DIALOG-NO-QUEUE, I-22).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ChatStreamCoordinator implements DialogStreamControl {

    private final AssistantStreamer assistantStreamer;
    private final ChatView chatView;
    private final StatusBar statusBar;
    private final RawPersistService rawPersistService;
    private final ConfidenceService confidenceService;
    private final I18n i18n;

    @Qualifier("chatExecutor")
    private final TaskExecutor executor;

    /**
     * Защита состояния активного стрима: поток, буфер, поколение.
     *
     * <p><b>Правило (05-audit-42):</b> монитор защищает только поля состояния и
     * <b>никогда</b> не переживает блокирующий I/O. Запись реплики в SQLite идёт
     * вне {@code synchronized}: иначе поток LLM держал бы монитор на время записи,
     * а {@link #abortAndPersistPartial()} на FX-потоке (закрытие окна) ждал бы его —
     * остаточный фриз UI того же класса, что устранён в 05-audit-19.
     */
    private final Object streamLock = new Object();

    /**
     * Буфер чанков для коалесирования (05-audit-20): модель отдаёт десятки токенов в
     * секунду, и по одному {@code Platform.runLater} на токен очередь FX-потока
     * захлёбывается микрозадачами. Чанки накапливаются здесь и сбрасываются в
     * {@code ChatView} раз на FX-пульс (~16 мс).
     */
    private final StringBuilder pendingChunks = new StringBuilder();

    private boolean flushScheduled;
    private AssistantStream activeStream;
    private String activeSessionId;

    /**
     * Поколение стрима: увеличивается при старте и при отмене. «Опоздавшая» подписка
     * сверяет своё поколение с текущим и отменяется, если сессия уже закрыта.
     */
    private long streamGeneration;

    /**
     * Право на единственную запись реплики ассистента (05-audit-42).
     *
     * <p>{@code CAS} даёт гарантию «ровно одна запись», не требуя удерживать монитор
     * на время записи в SQLite. При сбое записи право возвращается
     * ({@link #persistAssistantSafely}), поэтому повтор в терминальном событии
     * сохраняется.
     */
    private final AtomicBoolean assistantPersisted = new AtomicBoolean();

    /**
     * Запускает поток ответа и оформляет подписку.
     *
     * <p>Подписка создаётся <b>вне</b> монитора (05-audit-42): синхронно завершившийся
     * поток доставляет чанки и терминальное событие прямо внутри
     * {@link AssistantStreamer#start}, и запись реплики не должна попадать в
     * {@code synchronized}. Гонка «подписка ещё не присвоена» (05-audit-20) закрывается
     * поколением: {@link #abortAndPersistPartial()} увеличивает {@code streamGeneration},
     * а «опоздавшая» подписка видит чужое поколение и сразу отменяется.
     *
     * @param sessionId идентификатор сессии (= идентификатор диалога для памяти)
     * @param text      текст реплики пользователя
     */
    public void startStream(String sessionId, String text) {
        log.debug("Старт генерации ответа (sessionId={})", sessionId);
        try {
            // Новый стрим — новое право на запись; busy-guard не допускает параллельных стримов.
            assistantPersisted.set(false);

            long generation;
            synchronized (streamLock) {
                activeSessionId = sessionId;
                pendingChunks.setLength(0);
                flushScheduled = false;
                activeStream = null;
                generation = ++streamGeneration;
            }

            AssistantStream stream = assistantStreamer.start(sessionId, text,
                    new DialogListener(sessionId, text));

            boolean cancelledBeforeAssignment = false;
            synchronized (streamLock) {
                if (generation == streamGeneration) {
                    activeStream = stream;
                } else {
                    // Пока подписывались, сессию закрыли: подписка не нужна (05-audit-20).
                    cancelledBeforeAssignment = true;
                }
            }
            if (cancelledBeforeAssignment) {
                // Порядок важен (05-audit-54): abort уже прошёл и видел activeStream == null,
                // поэтому текст, успевший накопиться за время подписки, сохраняем здесь.
                // CAS в claimPersist() исключает дубль, если abort всё же успел записать.
                stream.cancel();
                String partial = stream.accumulated();
                if (!partial.isEmpty() && claimPersist()) {
                    persistAssistantSafely(sessionId, partial);
                }
            }
        } catch (RuntimeException ex) {
            log.error("Ошибка запуска стриминга LLM: {}", ex.getMessage(), ex);
            Platform.runLater(() -> {
                chatView.endAssistant();
                chatView.showError(String.valueOf(ex.getMessage()));
                statusBar.setLlmError(ex.getMessage());
                chatView.setBusy(false);
            });
        }
    }

    /**
     * Кладёт чанк в буфер и просит один сброс на FX-пульс (коалесирование, 05-audit-20).
     */
    private void enqueueChunk(String chunk) {
        boolean schedule;
        synchronized (streamLock) {
            pendingChunks.append(chunk);
            schedule = !flushScheduled;
            flushScheduled = true;
        }
        if (schedule) {
            Platform.runLater(this::flushPendingChunks);
        }
    }

    /**
     * Переносит накопленные чанки в {@code ChatView} одним вызовом. Вызывается на FX-потоке
     * и дополнительно — перед терминальными событиями, чтобы последние токены не потерялись.
     */
    private void flushPendingChunks() {
        String chunk;
        synchronized (streamLock) {
            chunk = pendingChunks.toString();
            pendingChunks.setLength(0);
            flushScheduled = false;
        }
        if (!chunk.isEmpty()) {
            chatView.appendAssistantChunk(chunk);
        }
    }

    /**
     * Берёт право на запись реплики ассистента.
     *
     * @return {@code true}, если вызывающий обязан выполнить запись; ровно один из
     *         конкурирующих вызовов (терминальное событие, abort) получит {@code true}
     */
    private boolean claimPersist() {
        return assistantPersisted.compareAndSet(false, true);
    }

    /**
     * Сохраняет реплику ассистента; при сбое возвращает право на запись, чтобы
     * следующая точка (терминальное событие) повторила попытку — реплика не теряется.
     */
    private void persistAssistantSafely(String sessionId, String content) {
        try {
            rawPersistService.persistAssistant(sessionId, content, Instant.now());
        } catch (RuntimeException ex) {
            assistantPersisted.set(false);
            log.error("Не удалось сохранить ответ ассистента (sessionId={}): {}",
                    sessionId, ex.getMessage(), ex);
        }
    }

    /**
     * Отменяет активный поток стрима <b>без записи в БД</b>.
     *
     * <p>Вызывается на FX-потоке при закрытии окна. Отмена не требует ни
     * writer-lock, ни соединения с SQLite, поэтому FX-поток не встаёт в очередь за
     * локом, который может удерживать завершение сессии с LLM-суммаризацией.
     *
     * <p>Частичный ответ сохраняет фоновое завершение сессии:
     * {@link SessionEndService} вызывает {@link #abortAndPersistPartial()} перед
     * снапшотом сообщений (тот же порядок, что и при завершении по кнопке).
     *
     * @see #abortAndPersistPartial()
     */
    public void abortStream() {
        synchronized (streamLock) {
            // Инвалидируем «опоздавшую» подписку: она отменится при присваивании.
            streamGeneration++;
            if (activeStream != null) {
                activeStream.cancel();
                log.info("Активный поток стриминга отменён (закрытие сессии)");
            }
        }
    }

    /**
     * Отменяет активный поток и сохраняет накопленный частичный ответ (шаг 01-04,
     * риск 5: cancel-then-end для любого триггера закрытия сессии). Вызывается из
     * {@code SessionEndService} до снапшота сообщений и при shutdown; работает на
     * вызывающем потоке под writer-lock (реентерантно).
     *
     * <p>Запись выполняется <b>после</b> выхода из {@code synchronized} (05-audit-42):
     * держать монитор на время записи в SQLite означало бы вернуть остаточный
     * фриз UI.
     */
    @Override
    public void abortAndPersistPartial() {
        String partial = null;
        String sessionId;
        synchronized (streamLock) {
            // Инвалидируем «опоздавшую» подписку: она отменится при присваивании.
            streamGeneration++;
            sessionId = activeSessionId;
            if (activeStream != null) {
                activeStream.cancel();
                log.info("Активный поток стриминга отменён (закрытие сессии)");
                partial = activeStream.accumulated();
            }
        }
        if (partial != null && !partial.isEmpty() && claimPersist()) {
            persistAssistantSafely(sessionId, partial);
        }
    }

    private void onStreamComplete(String full, String sessionId, String question) {
        flushPendingChunks();
        chatView.endAssistant();
        if (!full.isEmpty() && claimPersist()) {
            // Ретрай после сбоя в терминальном событии: запись вне монитора (05-audit-42).
            persistAssistantSafely(sessionId, full);
        }
        if (!full.isEmpty()) {
            executor.execute(() -> applyConfidenceGating(question, full));
        }
        statusBar.setLlmOk();
        chatView.setBusy(false);
        log.debug("Генерация завершена (sessionId={}, длина={})", sessionId, full.length());
    }

    /**
     * Confidence gating (WF-21 точка №10). Пост-обработка: при оценке ниже порога
     * добавляет пометку в UI, ответ не блокируется и не удаляется. Ошибка судьи не
     * разрушает UX — только логируется (ответ уже показан и сохранён).
     */
    private void applyConfidenceGating(String question, String answer) {
        try {
            if (confidenceService.isLowConfidence(question, answer)) {
                Platform.runLater(() -> chatView.showInfo(i18n.get("confidence.low")));
            }
        } catch (RuntimeException ex) {
            log.error("Ошибка confidence gating: {}", ex.getMessage(), ex);
        }
    }

    private void onStreamError(Throwable error, String partial, String sessionId) {
        flushPendingChunks();
        if (error instanceof GuardrailDeniedException denied) {
            log.info("Запрос отклонён input guardrail ({}): {}", denied.reason(), denied.getMessage());
            chatView.endAssistant();
            chatView.showInfo(i18n.get("guard.deny"));
            chatView.setBusy(false);
            return;
        }
        log.error("Ошибка стриминга LLM (sessionId={}): {}", sessionId, error.getMessage(), error);
        if (!partial.isEmpty() && claimPersist()) {
            // WF-1 §3.3: при обрыве сохраняем частичный ответ (вне монитора, 05-audit-42).
            persistAssistantSafely(sessionId, partial);
        }
        chatView.endAssistant();
        chatView.showError(String.valueOf(error.getMessage()));
        statusBar.setLlmError(error.getMessage());
        chatView.setBusy(false);
    }

    /**
     * Мост между событиями стрима (реактивные потоки) и UI-логикой координатора.
     *
     * <p>Запись реплики выполняется здесь, до маршалинга в FX: она не касается UI и
     * не должна ждать очереди Application Thread.
     */
    private final class DialogListener implements AssistantStreamListener {

        private final String sessionId;
        private final String question;

        private DialogListener(String sessionId, String question) {
            this.sessionId = sessionId;
            this.question = question;
        }

        @Override
        public void onChunk(String chunk) {
            enqueueChunk(chunk);
        }

        @Override
        public void onComplete(String fullText) {
            if (!fullText.isEmpty() && claimPersist()) {
                persistAssistantSafely(sessionId, fullText);
            }
            Platform.runLater(() -> onStreamComplete(fullText, sessionId, question));
        }

        @Override
        public void onError(Throwable error, String partialText) {
            if (!partialText.isEmpty() && claimPersist()) {
                persistAssistantSafely(sessionId, partialText);
            }
            Platform.runLater(() -> onStreamError(error, partialText, sessionId));
        }
    }
}
