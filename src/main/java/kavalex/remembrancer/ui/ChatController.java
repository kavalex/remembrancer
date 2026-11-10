package kavalex.remembrancer.ui;

import jakarta.annotation.PostConstruct;
import javafx.application.Platform;
import kavalex.remembrancer.i18n.I18n;
import kavalex.remembrancer.services.RawPersistService;
import kavalex.remembrancer.services.SessionService;
import kavalex.remembrancer.services.TopicDecision;
import kavalex.remembrancer.services.TopicRouter;
import kavalex.remembrancer.services.TopicSummary;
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
            // Заголовок читается из БД и обновляется уже здесь — на chatExecutor (C3).
            topicPresenter.showTopicHeader(topicId);
            topicPresenter.refreshTree();
        }));
        chatView.setTopicClearRequest(() -> executor.execute(() -> {
            String sessionId = sessionService.getOrCreateActiveAtomicId();
            topicUiService.assignTopic(sessionId, null);
        }));
        chatView.setTopicCreateRequest((name, onError) -> executor.execute(() -> {
            try {
                String sessionId = sessionService.getOrCreateActiveAtomicId();
                // Возвращается фактически привязанная тема: при совпадении имени это
                // существующая, и заголовок должен показать её displayName (05-audit-45).
                TopicSummary assigned = topicUiService.createAndAssign(name, sessionId);
                Platform.runLater(() -> {
                    chatView.hideTopicChoice();
                    chatView.setTopicHeader(assigned.displayName());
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

        chatView.clearError();
        chatView.appendUser(text);
        chatView.setBusy(true);

        // Весь пайплайн отправки — на chatExecutor (ENGINEERING §3.5): FX-поток не должен
        // ждать SQLite. Пул однопоточный, поэтому порядок «сессия → touch → persist →
        // роутер темы → стрим» сохраняется и после выноса с FX-потока.
        executor.execute(() -> sendOnWorker(text));
    }

    /**
     * Отправка реплики на фоновом потоке: сессия, запись реплики, маршрутизация темы и
     * запуск стрима — в исходном порядке.
     *
     * @param text текст реплики пользователя (уже добавлен в UI)
     */
    private void sendOnWorker(String text) {
        String sessionId;
        try {
            sessionId = sessionService.getOrCreateActiveAtomicId();
            sessionService.touch();

            // Реплика пользователя пишется до вызова LLM: при сбое LLM она остаётся
            // (I-22 / WF-1 §3.3). Ответ ассистента — после успешного завершения стрима.
            // Обе записи транзакционны и инкрементируют message_count (RawPersistService,
            // шаг 01-03). Ошибка записи → ERROR в UI, без очереди (WF-1 §3.3, D-FAIL-FAST).
            rawPersistService.persistUser(sessionId, text, Instant.now());
        } catch (RuntimeException ex) {
            log.error("Не удалось сохранить реплику пользователя: {}", ex.getMessage(), ex);
            Platform.runLater(() -> {
                chatView.showError(String.valueOf(ex.getMessage()));
                chatView.setBusy(false);
            });
            return;
        }

        topicPresenter.showTopicHeader(sessionService.currentTopicId());

        // Роутер первого сообщения (шаг 03-05): тема определяется по первому сообщению
        // сессии. Сбой роутера не блокирует генерацию — реплика уже сохранена,
        // пользователь получает сообщение об ошибке и обычный ответ ассистента
        // (FR-G-07 «не блокирует», FR-D-06 «ошибка не блокирует»).
        routeTopic(sessionId, text);

        // Input guardrails выполняются в цепочке советников dialogChatClient — до вызова
        // модели (D-GUARDRAILS-IN-CHAIN). При отказе стрим завершается
        // GuardrailDeniedException, и координатор показывает отказ вместо ответа.
        StringBuffer answer = new StringBuffer();
        streamCoordinator.startStream(sessionId, text, answer);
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
            TopicDecision decision = topicRouter.route(currentTopicId);
            // Решение применяется здесь же (фоновый поток); UI-обновления — внутри presenter'а.
            topicPresenter.applyTopicDecision(decision);
        } catch (RuntimeException ex) {
            log.error("Не удалось определить тему сессии (sessionId={}): {}",
                    sessionId, ex.getMessage(), ex);
            Platform.runLater(() -> chatView.showError(
                    i18n.get("topic.route.error", String.valueOf(ex.getMessage()))));
        }
    }
}
