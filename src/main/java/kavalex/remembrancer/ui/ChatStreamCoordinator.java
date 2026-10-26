package kavalex.remembrancer.ui;

import javafx.application.Platform;
import kavalex.remembrancer.i18n.I18n;
import kavalex.remembrancer.services.DialogStreamControl;
import kavalex.remembrancer.services.GuardrailService;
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
 * запуск потока ответа, параллельные input guardrails, confidence gating, обработка
 * терминальных событий (успех/ошибка), отмена и сохранение частичного ответа.
 *
 * <p>Реализует порт {@link DialogStreamControl} (объявлен в {@code services}, реализация
 * в {@code ui} — ENGINEERING §1): {@code SessionEndService} вызывает
 * {@link #abortAndPersistPartial()} до снапшота сообщений при любом триггере закрытия
 * сессии (FR-RP-03, шаг 01-04, риск 5).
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
    private final GuardrailService guardrailService;
    private final I18n i18n;

    @Qualifier("chatExecutor")
    private final TaskExecutor executor;

    /** Защита состояния активного стрима: подписка, буфер, флаг сохранения. */
    private final Object streamLock = new Object();

    private Disposable activeSubscription;
    private StringBuffer activeAnswer;
    private String activeSessionId;
    private boolean assistantPersisted;

    /**
     * Input guardrails (шаг 03-06, D-GLINER-PARALLEL-GUARDRAILS, FR-D-13).
     * Вызывается параллельно с генерацией LLM на {@code chatExecutor}.
     * При отказе guardrail ({@link GuardrailService#isAllowed} == {@code false}) отменяет
     * активную подписку и показывает отказ — ответ не персистится как реплика ассистента.
     * Исключение модельного слоя пробрасывается наружу (fail-fast, без fallback).
     */
    public void runInputGuardrail(String sessionId, String text, StringBuffer answer) {
        try {
            if (!guardrailService.isAllowed(text)) {
                synchronized (streamLock) {
                    if (!activeSessionId.equals(sessionId)) {
                        return;
                    }
                    Disposable subscription = activeSubscription;
                    if (subscription != null && !subscription.isDisposed()) {
                        subscription.dispose();
                        log.info("Генерация прервана input guardrail (Noul=DENY), sessionId={}", sessionId);
                    }
                    assistantPersisted = true;
                }
                Platform.runLater(() -> {
                    chatView.endAssistant();
                    chatView.showInfo(i18n.get("guard.deny"));
                    chatView.setBusy(false);
                });
            }
        } catch (RuntimeException ex) {
            log.error("Ошибка input guardrail (Noul), sessionId={}: {}", sessionId, ex.getMessage(), ex);
            synchronized (streamLock) {
                if (!activeSessionId.equals(sessionId)) {
                    throw ex;
                }
                Disposable subscription = activeSubscription;
                if (subscription != null && !subscription.isDisposed()) {
                    subscription.dispose();
                }
                assistantPersisted = true;
            }
            Platform.runLater(() -> {
                chatView.endAssistant();
                chatView.showError(String.valueOf(ex.getMessage()));
                chatView.setBusy(false);
            });
            throw ex;
        }
    }

    /**
     * Запускает поток ответа ({@code stream().content()}) и оформляет подписку.
     * Полный текст накапливается в {@code answer} реактивным потоком; реплика
     * ассистента записывается ровно один раз — в терминальном callback или в
     * {@link #abortAndPersistPartial()} (порт закрытия сессии).
     */
    public void startStream(String sessionId, String text, StringBuffer answer) {
        log.info("Старт генерации ответа (sessionId={})", sessionId);
        try {
            synchronized (streamLock) {
                activeSessionId = sessionId;
                activeAnswer = answer;
                assistantPersisted = false;
            }
            Disposable subscription = dialogChatClient.prompt()
                    .user(text)
                    .advisors(a -> a.param(ChatMemory.CONVERSATION_ID, sessionId))
                    .stream()
                    .content()
                    .subscribe(
                            chunk -> {
                                answer.append(chunk);
                                Platform.runLater(() -> chatView.appendAssistantChunk(chunk));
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
                                Platform.runLater(() -> onStreamComplete(full, sessionId));
                            });
            synchronized (streamLock) {
                activeSubscription = subscription;
            }
        } catch (Exception ex) {
            log.error("Ошибка запуска стриминга LLM: {}", ex.getMessage(), ex);
            Platform.runLater(() -> {
                chatView.endAssistant();
                chatView.showError(String.valueOf(ex.getMessage()));
                statusBar.setLlmError(ex.getMessage());
                chatView.setBusy(false);
            });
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
     * и при shutdown; писется на вызывающем потоке под writer-lock (реентерантно).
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

    private void onStreamComplete(String full, String sessionId) {
        chatView.endAssistant();
        if (!full.isEmpty() && !assistantPersisted) {
            synchronized (streamLock) {
                if (!assistantPersisted) {
                    persistAssistantSafely(sessionId, full);
                }
            }
        }
        if (!full.isEmpty()) {
            executor.execute(() -> applyConfidenceGating(full));
        }
        statusBar.setLlmOk();
        chatView.setBusy(false);
        log.info("Генерация завершена (sessionId={}, длина={})", sessionId, full.length());
    }

    /**
     * Confidence gating (шаг 03-06, WF-21 точка №10). Пост-обработка: при
     * {@code score < threshold} добавляет пометку в UI, ответ не блокируется и не
     * удаляется. Ошибка инференса не разрушает UX — только логируется.
     */
    private void applyConfidenceGating(String answer) {
        try {
            if (guardrailService.isLowConfidence(answer)) {
                Platform.runLater(() -> chatView.showInfo(i18n.get("confidence.low")));
            }
        } catch (RuntimeException ex) {
            log.error("Ошибка confidence gating (score): {}", ex.getMessage(), ex);
        }
    }

    private void onStreamError(Throwable error, String partial, String sessionId) {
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
