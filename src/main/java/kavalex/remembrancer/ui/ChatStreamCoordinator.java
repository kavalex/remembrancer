package kavalex.remembrancer.ui;

import javafx.application.Platform;
import kavalex.remembrancer.i18n.I18n;
import kavalex.remembrancer.llm.GuardrailDeniedException;
import kavalex.remembrancer.services.ConfidenceService;
import kavalex.remembrancer.services.DialogStreamControl;
import kavalex.remembrancer.services.RawPersistService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.stereotype.Component;
import reactor.core.Disposable;
import reactor.core.publisher.Flux;

import java.time.Instant;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Координация LLM-стрима и персиста реплик (выделено из {@code ChatController}, FX-10):
 * запуск потока ответа, обработка отказа input guardrail, confidence gating,
 * терминальные события (успех/ошибка), отмена и сохранение частичного ответа.
 *
 * <p>Реализует порт {@link DialogStreamControl} (объявлен в {@code services}, реализация
 * в {@code ui} — ENGINEERING §1): {@code SessionEndService} вызывает
 * {@link #abortAndPersistPartial()} до снапшота сообщений при любом триггере закрытия
 * сессии (FR-RP-03, шаг 01-04, риск 5).
 *
 * <p><b>Input guardrail.</b> Проверка ввода выполняется в цепочке советников
 * {@code dialogChatClient} (<b>до</b> модели, D-GUARDRAILS-IN-CHAIN), поэтому здесь нет
 * отдельного шага «guardrail параллельно генерации»: отказ приходит сюда как
 * {@link GuardrailDeniedException} в терминальном callback'е подписки. Это исключает
 * гонку «отменить ещё не созданную подписку» и лишние ~400 мс задержки перед первым
 * токеном.
 *
 * <p>Обработка {@code Flux<String>} идёт в реактивных потоках; JavaFX обновляется только
 * через {@link Platform#runLater(Runnable)} — Application Thread не блокируется (FR-D-03).
 * При сбое LLM сообщение показывается в UI и <b>не</b> ставится в очередь
 * (D-DIALOG-NO-QUEUE, I-22).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ChatStreamCoordinator implements DialogStreamControl {

    @Qualifier("dialogChatClient")
    private final ChatClient dialogChatClient;
    private final ChatView chatView;
    private final StatusBar statusBar;
    private final RawPersistService rawPersistService;
    private final ConfidenceService confidenceService;
    private final I18n i18n;

    @Qualifier("chatExecutor")
    private final TaskExecutor executor;

    /**
     * Защита состояния активного стрима: подписка, буфер, ответ.
     *
     * <p><b>Правило (05-audit-42):</b> монитор защищает только поля состояния и
     * <b>никогда</b> не переживает блокирующий I/O. Запись реплики в SQLite идёт
     * вне {@code synchronized}: иначе поток LLM держал бы монитор на время записи,
     * а {@link #abortAndPersistPartial()} на FX-потоке (закрытие окна) ждал бы его —
     * остаточный фриз UI того же класса, что устранён в 05-audit-19.
     *
     * <p>Подписка создаётся внутри монитора (чтобы {@code abortAndPersistPartial} не
     * промахнулся мимо ещё не присвоенной подписки, 05-audit-20). Теоретически из этого
     * следует, что синхронно завершившийся поток выполнил бы терминальный callback на
     * удерживающем монитор потоке — но такие потоки приходят с пустым текстом (отказ
     * guardrail'а до модели, пустой ответ), а запись при пустом тексте не выполняется.
     * Для живого стрима чанки и терминальные события приходят с потоков Reactor.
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
    private Disposable activeSubscription;
    private StringBuffer activeAnswer;
    private String activeSessionId;

    /**
     * Поколение стрима: увеличивается при старте и при отмене. «Опоздавшая» подписка
     * сверяет своё поколение с текущим и отменяется, если сессия уже закрыта.
     */
    private long streamGeneration;

    /**
     * Право на единственную запись реплики ассистента (05-audit-42).
     *
     * <p>Заменяет {@code boolean} под {@code streamLock}: {@code CAS} даёт ту же
     * гарантию «ровно одна запись», но проверка не требует удерживать монитор на
     * время записи в SQLite. При сбое записи право возвращается
     * ({@link #persistAssistantSafely}), поэтому повтор в терминальном callback
     * сохраняется.
     */
    private final AtomicBoolean assistantPersisted = new AtomicBoolean();

    /**
     * Запускает поток ответа ({@code stream().content()}) и оформляет подписку.
     * Полный текст накапливается в {@code answer} реактивным потоком; реплика
     * ассистента записывается ровно один раз — в терминальном callback или в
     * {@link #abortAndPersistPartial()} (порт закрытия сессии).
     *
     * <p><b>Почему подписка вне монитора (05-audit-42).</b> Синхронный поток
     * ({@code Flux.just}, отказ guardrail'а до модели) доставляет чанки и терминальное
     * событие прямо внутри {@code subscribe()}. Если подписываться под монитором, запись
     * реплики в SQLite попадает внутрь {@code synchronized}, и FX-поток при закрытии окна
     * ждёт её в {@link #abortAndPersistPartial()}.
     *
     * <p>Гонка «подписка ещё не присвоена» (05-audit-20), из-за которой раньше подписка
     * создавалась под локом, закрывается поколением: {@link #abortAndPersistPartial()}
     * увеличивает {@code streamGeneration}, а «опоздавшая» подписка при присваивании
     * видит чужое поколение и сразу отменяется.
     */
    public void startStream(String sessionId, String text, StringBuffer answer) {
        log.debug("Старт генерации ответа (sessionId={})", sessionId);
        try {
            // Новый стрим — новое право на запись; busy-guard не допускает параллельных стримов.
            assistantPersisted.set(false);
            Flux<String> content = dialogChatClient.prompt()
                    .user(text)
                    .advisors(a -> a.param(ChatMemory.CONVERSATION_ID, sessionId))
                    .stream()
                    .content();

            long generation;
            synchronized (streamLock) {
                activeSessionId = sessionId;
                activeAnswer = answer;
                pendingChunks.setLength(0);
                flushScheduled = false;
                activeSubscription = null;
                generation = ++streamGeneration;
            }

            Disposable subscription = content.subscribe(
                    chunk -> {
                        answer.append(chunk);
                        enqueueChunk(chunk);
                    },
                    error -> {
                        String partial = answer.toString();
                        if (!partial.isEmpty() && claimPersist()) {
                            persistAssistantSafely(sessionId, partial);
                        }
                        String forUi = partial;
                        Platform.runLater(() -> onStreamError(error, forUi, sessionId));
                    },
                    () -> {
                        String full = answer.toString();
                        if (!full.isEmpty() && claimPersist()) {
                            persistAssistantSafely(sessionId, full);
                        }
                        Platform.runLater(() -> onStreamComplete(full, sessionId, text));
                    });

            synchronized (streamLock) {
                if (generation == streamGeneration) {
                    activeSubscription = subscription;
                } else {
                    // Пока подписывались, сессию закрыли: подписка не нужна (05-audit-20).
                    subscription.dispose();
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
     *         конкурирующих вызовов (терминальный callback, abort) получит {@code true}
     */
    private boolean claimPersist() {
        return assistantPersisted.compareAndSet(false, true);
    }

    /**
     * Сохраняет реплику ассистента; при сбое возвращает право на запись, чтобы
     * следующая точка (терминальный callback) повторила попытку — реплика не теряется.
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
     * Отменяет активную подписку стриминга и сохраняет накопленный частичный
     * ответ (шаг 01-04, риск 5: cancel-then-end для любого триггера закрытия
     * сессии). Вызывается из {@code SessionEndService} до снапшота сообщений
     * и при shutdown; работает на вызывающем потоке под writer-lock (реентерантно).
     *
     * <p>Запись выполняется <b>после</b> выхода из {@code synchronized} (05-audit-42):
     * вызывающий — FX-поток при закрытии окна, и держать монитор на время записи
     * в SQLite означало бы вернуть остаточный фриз UI.
     */
    @Override
    public void abortAndPersistPartial() {
        String partial = null;
        synchronized (streamLock) {
            // Инвалидируем «опоздавшую» подписку: она отменится при присваивании.
            streamGeneration++;
            Disposable subscription = activeSubscription;
            if (subscription != null && !subscription.isDisposed()) {
                subscription.dispose();
                log.info("Активная подписка стриминга отменена (закрытие сессии)");
            }
            if (activeAnswer != null && activeAnswer.length() > 0) {
                partial = activeAnswer.toString();
            }
        }
        if (partial != null && claimPersist()) {
            persistAssistantSafely(activeSessionId, partial);
        }
    }

    private void onStreamComplete(String full, String sessionId, String question) {
        flushPendingChunks();
        chatView.endAssistant();
        if (!full.isEmpty() && claimPersist()) {
            // Ретрай после сбоя в терминальном callback: запись вне монитора (05-audit-42).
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
}
