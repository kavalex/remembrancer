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

import java.time.Instant;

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

    /** Защита состояния активного стрима: подписка, буфер, флаг сохранения. */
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
    private boolean assistantPersisted;

    /**
     * Запускает поток ответа ({@code stream().content()}) и оформляет подписку.
     * Полный текст накапливается в {@code answer} реактивным потоком; реплика
     * ассистента записывается ровно один раз — в терминальном callback или в
     * {@link #abortAndPersistPartial()} (порт закрытия сессии).
     */
    public void startStream(String sessionId, String text, StringBuffer answer) {
        log.debug("Старт генерации ответа (sessionId={})", sessionId);
        try {
            // Подписка создаётся и присваивается под одним локом: иначе abortAndPersistPartial()
            // в микро-окне между subscribe() и присваиванием не увидит подписку и не отменит её
            // (05-audit-20). Лок реентрантный, поэтому синхронная доставка чанков тем же
            // потоком не блокирует.
            synchronized (streamLock) {
                activeSessionId = sessionId;
                activeAnswer = answer;
                assistantPersisted = false;
                pendingChunks.setLength(0);
                flushScheduled = false;
                activeSubscription = dialogChatClient.prompt()
                        .user(text)
                        .advisors(a -> a.param(ChatMemory.CONVERSATION_ID, sessionId))
                        .stream()
                        .content()
                        .subscribe(
                                chunk -> {
                                    answer.append(chunk);
                                    enqueueChunk(chunk);
                                },
                                error -> {
                                    String partial = answer.toString();
                                    synchronized (streamLock) {
                                        if (!assistantPersisted && !partial.isEmpty()) {
                                            persistAssistantSafely(sessionId, partial);
                                        }
                                    }
                                    String forUi = partial;
                                    Platform.runLater(() -> onStreamError(error, forUi, sessionId));
                                },
                                () -> {
                                    String full = answer.toString();
                                    synchronized (streamLock) {
                                        if (!assistantPersisted && !full.isEmpty()) {
                                            persistAssistantSafely(sessionId, full);
                                        }
                                    }
                                    Platform.runLater(() -> onStreamComplete(full, sessionId, text));
                                });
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

    private void persistAssistantSafely(String sessionId, String content) {
        try {
            rawPersistService.persistAssistant(sessionId, content, Instant.now());
            assistantPersisted = true;
        } catch (RuntimeException ex) {
            log.error("Не удалось сохранить ответ ассистента (sessionId={}): {}",
                    sessionId, ex.getMessage(), ex);
        }
    }

    /**
     * Отменяет активную подписку стриминга и сохраняет накопленный частичный
     * ответ (шаг 01-04, риск 5: cancel-then-end для любого триггера закрытия
     * сессии). Вызывается из {@code SessionEndService} до снапшота сообщений
     * и при shutdown; работает на вызывающем потоке под writer-lock (реентерантно).
     */
    @Override
    public void abortAndPersistPartial() {
        synchronized (streamLock) {
            Disposable subscription = activeSubscription;
            if (subscription != null && !subscription.isDisposed()) {
                subscription.dispose();
                log.info("Активная подписка стриминга отменена (закрытие сессии)");
            }
            if (!assistantPersisted && activeAnswer != null && activeAnswer.length() > 0) {
                persistAssistantSafely(activeSessionId, activeAnswer.toString());
            }
        }
    }

    private void onStreamComplete(String full, String sessionId, String question) {
        flushPendingChunks();
        chatView.endAssistant();
        if (!full.isEmpty() && !assistantPersisted) {
            synchronized (streamLock) {
                if (!assistantPersisted) {
                    persistAssistantSafely(sessionId, full);
                }
            }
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
        if (!partial.isEmpty() && !assistantPersisted) {
            synchronized (streamLock) {
                if (!assistantPersisted) {
                    // WF-1 §3.3: при обрыве сохраняем частичный ответ.
                    persistAssistantSafely(sessionId, partial);
                }
            }
        }
        chatView.endAssistant();
        chatView.showError(String.valueOf(error.getMessage()));
        statusBar.setLlmError(error.getMessage());
        chatView.setBusy(false);
    }
}
