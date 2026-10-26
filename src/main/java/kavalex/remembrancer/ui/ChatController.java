package kavalex.remembrancer.ui;

import jakarta.annotation.PostConstruct;
import javafx.application.Platform;
import kavalex.remembrancer.i18n.I18n;
import kavalex.remembrancer.services.RawPersistService;
import kavalex.remembrancer.services.SessionService;
import kavalex.remembrancer.services.TopicDecision;
import kavalex.remembrancer.services.TopicRouter;
import kavalex.remembrancer.services.TopicUiService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.stereotype.Component;

import java.time.Instant;

/**
 * Точка входов чат-формы: связывает UI-события с кооператорами (FX-10).
 *
 * <p>Разделение ответственностей: разбор команд — {@link ChatCommandHandler},
 * координация LLM-стрима/персиста/guardrails — {@link ChatStreamCoordinator},
 * применение решения о теме — {@link TopicPresenter}, завершение сессии —
 * {@link SessionLifecycleCoordinator}. Контроллер только связывает их и реализует
 * поток отправки реплики {@link #send()}.
 *
 * <p>Контекст диалога — {@code chat_memory} под {@code conversationId = session_id}
 * (D-B3); сырые реплики — транзакционно через {@link RawPersistService} (шаг 01-03).
 * UI не обращается к хранилищу напрямую (ENGINEERING §1, ARCHITECTURE §748).
 * При сбое LLM сообщение показывается в UI и <b>не</b> ставится в очередь
 * (D-DIALOG-NO-QUEUE, I-22).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ChatController {

    private final ChatView chatView;
    private final SessionService sessionService;
    private final RawPersistService rawPersistService;
    private final TopicRouter topicRouter;
    private final TopicUiService topicUiService;
    private final TopicPresenter topicPresenter;
    private final ChatCommandHandler commandHandler;
    private final ChatStreamCoordinator streamCoordinator;
    private final SessionLifecycleCoordinator sessionLifecycle;
    private final I18n i18n;

    @Qualifier("chatExecutor")
    private final TaskExecutor executor;

    @PostConstruct
    void registerSendHandler() {
        chatView.onSend(this::send);
        chatView.onEndSession(() -> sessionLifecycle.requestSessionEnd("user_command"));
        chatView.setTopicAssignRequest(topicId -> executor.execute(() -> {
            String sessionId = sessionService.getOrCreateActiveAtomicId();
            topicUiService.assignTopic(sessionId, topicId);
            Platform.runLater(() -> {
                topicPresenter.showTopicHeader(topicId);
                topicPresenter.refreshTree();
            });
        }));
        chatView.setTopicClearRequest(() -> executor.execute(() -> {
            String sessionId = sessionService.getOrCreateActiveAtomicId();
            topicUiService.assignTopic(sessionId, null);
        }));
        chatView.setTopicCreateRequest((name, onError) -> executor.execute(() -> {
            try {
                String sessionId = sessionService.getOrCreateActiveAtomicId();
                topicUiService.createAndAssign(name, sessionId);
                Platform.runLater(() -> {
                    chatView.hideTopicChoice();
                    chatView.setTopicHeader(name.trim());
                    topicPresenter.refreshTree();
                });
            } catch (RuntimeException ex) {
                log.error("Не удалось создать тему: {}", ex.getMessage());
                if (onError != null) {
                    onError.run();
                }
            }
        }));
    }

    void send() {
        String text = chatView.consumeInput();
        if (text.isEmpty()) {
            return;
        }

        chatView.clearError();
        if (commandHandler.handleCommand(text)) {
            return;
        }

        String sessionId = sessionService.getOrCreateActiveAtomicId();
        sessionService.touch();
        Platform.runLater(() -> topicPresenter.showTopicHeader(sessionService.currentTopicId()));

        chatView.clearError();
        chatView.appendUser(text);
        chatView.setBusy(true);

        try {
            // Реплика пользователя пишется до вызова LLM: при сбое LLM она остаётся
            // (I-22 / WF-1 §3.3). Ответ ассистента — после успешного завершения стрима.
            // Обе записи транзакционны и инкрементируют message_count (RawPersistService,
            // шаг 01-03). Ошибка записи → ERROR в UI, без очереди (WF-1 §3.3, D-FAIL-FAST).
            rawPersistService.persistUser(sessionId, text, Instant.now());
        } catch (RuntimeException ex) {
            log.error("Не удалось сохранить реплику пользователя (sessionId={}): {}",
                    sessionId, ex.getMessage(), ex);
            chatView.showError(String.valueOf(ex.getMessage()));
            chatView.setBusy(false);
            return;
        }

        // Greeting-router (шаг 03-05): тема определяется по первому сообщению сессии.
        // Выполняется на executor, а не на FX-потоке: инференс GLiNER занимает ~300–500 мс CPU
        // (spike 00/08). Сбой Decision-слоя не блокирует генерацию — реплика уже сохранена,
        // а пользователь получает сообщение об ошибке и обычный ответ ассистента
        // (FR-G-07 «не блокирует», FR-D-06 «ошибка не блокирует»).
        executor.execute(() -> routeTopic(sessionId, text));

        StringBuffer answer = new StringBuffer();
        // Input guardrails (шаг 03-06, D-GLINER-PARALLEL-GUARDRAILS, FR-D-13):
        // Noul вызывается параллельно генерации на том же executor-потоке. При DENY
        // генерация прерывается, пользователь видит отказ (не реплика). При ALLOW
        // или исключении модельного слоя поведение — fail-fast без подмены (D-FAIL-FAST).
        executor.execute(() -> streamCoordinator.runInputGuardrail(sessionId, text, answer));
        executor.execute(() -> streamCoordinator.startStream(sessionId, text, answer));
    }

    /**
     * Определяет тему сессии по первому сообщению (шаг 03-05, FR-D-06, FR-G-02).
     *
     * <p>Вызывается с {@code chatExecutor}. Ошибка маршрутизации ловится и показывается
     * в UI, но <b>не отменяет генерацию</b>: тема — улучшение ответа, а не условие его получения.
     */
    private void routeTopic(String sessionId, String firstMessage) {
        try {
            String currentTopicId = sessionService.currentTopicId();
            TopicDecision decision = topicRouter.route(firstMessage, currentTopicId);
            Platform.runLater(() -> topicPresenter.applyTopicDecision(sessionId, decision));
        } catch (RuntimeException ex) {
            log.error("Не удалось определить тему сессии (sessionId={}): {}",
                    sessionId, ex.getMessage(), ex);
            Platform.runLater(() -> chatView.showError(
                    i18n.get("topic.route.error", String.valueOf(ex.getMessage()))));
        }
    }
}
