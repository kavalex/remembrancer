package kavalex.remembrancer.ui;

import javafx.application.Platform;
import kavalex.remembrancer.core.TopicRouter;
import kavalex.remembrancer.i18n.I18n;
import kavalex.remembrancer.services.GreetingService;
import kavalex.remembrancer.services.RawPersistService;
import kavalex.remembrancer.services.SessionEndOutcome;
import kavalex.remembrancer.services.SessionEndService;
import kavalex.remembrancer.services.SessionService;
import kavalex.remembrancer.storage.SessionRow;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.core.task.TaskExecutor;
import reactor.core.publisher.Flux;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ChatControllerTest {

    private static final AtomicBoolean TOOLKIT_STARTED = new AtomicBoolean(false);

    /**
     * Поднимаем JavaFX Toolkit один раз на JVM через {@link Platform#startup(Runnable)}
     * — после этого {@link Platform#runLater(Runnable)} можно вызывать из тестов
     * даже при запуске {@code gradle test} без графической оболочки.
     *
     * <p>Если тулkit уже поднят (повторный вход в тестовый класс) — пропускаем.
     */
    @BeforeAll
    static void initToolkit() {
        if (TOOLKIT_STARTED.compareAndSet(false, true)) {
            try {
                CountDownLatch latch = new CountDownLatch(1);
                Platform.startup(latch::countDown);
                latch.await(5, TimeUnit.SECONDS);
            } catch (IllegalStateException already) {
                // Уже инициализирован — ок.
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
            }
        }
    }

    @Mock
    private ChatClient dialogChatClient;

    @Mock
    private ChatView chatView;

    @Mock
    private StatusBar statusBar;

    @Mock
    private SessionService sessionService;

    @Mock
    private RawPersistService rawPersistService;

    @Mock
    private SessionEndService sessionEndService;

    @Mock
    private GreetingService greetingService;

    @Mock
    private TopicRouter topicRouter;

    @Mock
    private kavalex.remembrancer.core.DecisionService decisionService;

    @Mock
    private I18n i18n;

    @Mock
    private kavalex.remembrancer.properties.RemembrancerProperties properties;

    @Mock
    private kavalex.remembrancer.services.TopicUiService topicUiService;

    @Mock
    private kavalex.remembrancer.ui.TopicTreeView topicTreeView;

    @Mock
    private TaskExecutor executor;

    @Mock
    private ChatClient.ChatClientRequestSpec requestSpec;

    @Mock
    private ChatClient.StreamResponseSpec streamResponseSpec;

    private ChatController controller;

    @BeforeEach
    void setUp() {
        lenient().when(properties.getConfidence()).thenReturn(new kavalex.remembrancer.properties.RemembrancerProperties.Confidence());
        controller = new ChatController(
                dialogChatClient,
                chatView,
                statusBar,
                sessionService,
                rawPersistService,
                sessionEndService,
                greetingService,
                topicRouter,
                decisionService,
                i18n,
                properties,
                topicUiService,
                topicTreeView,
                executor);
    }

    /**
     * Выполнить {@code Runnable}, переданный в executor.execute(...), синхронно
     * и дождаться завершения всех последующих {@code Platform.runLater(...)}-вызовов.
     */
    private void executeInlineAndAwaitJfx() throws InterruptedException {
        CountDownLatch jfxLatch = new CountDownLatch(1);
        doAnswer(invocation -> {
            Runnable runnable = invocation.getArgument(0);
            runnable.run();
            // Ждём, пока все Platform.runLater-задачи внутри runnable завершатся.
            try {
                Platform.runLater(jfxLatch::countDown);
                assertTrue(jfxLatch.await(5, TimeUnit.SECONDS),
                        "Platform.runLater не отработал в отведённое время");
            } catch (IllegalStateException ignored) {
                // Тулkit не поднялся — упавший verify() сообщит о причине.
            }
            return null;
        }).when(executor).execute(any(Runnable.class));
    }

    @Test
    void submit_emptyText_doesNotCallLlm() {
        when(chatView.consumeInput()).thenReturn("");

        controller.send();

        verify(sessionService, never()).getOrCreateActiveAtomicId();
        verify(dialogChatClient, never()).prompt();
    }

    @Test
    void submit_validText_persistsUserMessage() {
        String text = "Привет";
        SessionRow session = new SessionRow("session-test", Instant.now(), null, null,
                "qwen2.5:14b-instruct", 0, null, null, false);

        when(chatView.consumeInput()).thenReturn(text);
        when(sessionService.getOrCreateActiveAtomicId()).thenReturn("session-test");
        when(dialogChatClient.prompt()).thenReturn(requestSpec);
        when(requestSpec.user(text)).thenReturn(requestSpec);
        when(requestSpec.advisors(any(java.util.function.Consumer.class))).thenReturn(requestSpec);
        when(requestSpec.stream()).thenReturn(streamResponseSpec);
        when(streamResponseSpec.content()).thenReturn(Flux.just("Ответ"));

        doAnswer(invocation -> {
            Runnable runnable = invocation.getArgument(0);
            runnable.run();
            return null;
        }).when(executor).execute(any(Runnable.class));

        controller.send();

        verify(rawPersistService).persistUser(anyString(), anyString(), any(Instant.class));
    }

    @Test
    void submit_endCommand_endsSession() {
        when(chatView.consumeInput()).thenReturn("/end");

        controller.send();

        verify(executor).execute(any(Runnable.class));
        verify(dialogChatClient, never()).prompt();
    }

    /**
     * Шаг 02-04: завершение сессии без активной (endActiveSession → Optional.empty)
     * → приветствие без саммари.
     */
    @Test
    void endSession_emptyOutcome_showsGreetingWithoutSummary() throws InterruptedException {
        when(chatView.consumeInput()).thenReturn("/end");
        when(sessionEndService.endActiveSession("user_command")).thenReturn(Optional.empty());
        when(i18n.get("session.end.done")).thenReturn("session.end.done");
        executeInlineAndAwaitJfx();

        controller.send();

        verify(sessionEndService).endActiveSession("user_command");
        verify(greetingService, never()).greetingAfterSession(any());
        verify(chatView).endAssistant();
        verify(chatView).setBusy(false);
        verify(chatView).showInfo("session.end.done");
        // Параметризованная ветка «session.end.done.with.summary» НЕ должна была сработать.
        verify(i18n, never()).get(eq("session.end.done.with.summary"), anyString());
    }

    /**
     * Шаг 02-04: завершение непустой сессии с саммари → приветствие с фрагментом
     * (вызов {@code showInfo} с параметризованной i18n-строкой).
     */
    @Test
    void endSession_nonEmptyOutcome_showsGreetingWithSummary() throws InterruptedException {
        SessionEndOutcome outcome = new SessionEndOutcome("session-test",
                Optional.of(new kavalex.remembrancer.services.SummaryContent(
                        "Итог сессии", List.of(), List.of(), List.of())));
        when(chatView.consumeInput()).thenReturn("/end");
        when(sessionEndService.endActiveSession("user_command")).thenReturn(Optional.of(outcome));
        when(greetingService.greetingAfterSession(outcome))
                .thenReturn(kavalex.remembrancer.services.GreetingAfterSession.withSummary("Итог сессии"));
        when(i18n.get("session.end.done.with.summary", "Итог сессии"))
                .thenReturn("Сессия завершена. Итог: Итог сессии");
        executeInlineAndAwaitJfx();

        controller.send();

        verify(sessionEndService).endActiveSession("user_command");
        verify(greetingService).greetingAfterSession(outcome);
        verify(chatView).showInfo("Сессия завершена. Итог: Итог сессии");
    }

    /**
     * Аудит фазы 01 (риск 5): порт {@code abortAndPersistPartial} отменяет активную
     * подписку и сохраняет накопленный частичный ответ — до закрытия сессии.
     * Стрим не завершается (Flux.never) — терминальный callback не пишет реплику второй раз.
     */
    @Test
    void abortActiveStream_disposesAndPersistsPartial() {
        SessionRow session = new SessionRow("session-test", Instant.now(), null, null,
                "qwen2.5:14b-instruct", 0, null, null, false);

        when(chatView.consumeInput()).thenReturn("Вопрос");
        when(sessionService.getOrCreateActiveAtomicId()).thenReturn("session-test");
        when(dialogChatClient.prompt()).thenReturn(requestSpec);
        when(requestSpec.user("Вопрос")).thenReturn(requestSpec);
        when(requestSpec.advisors(any(java.util.function.Consumer.class))).thenReturn(requestSpec);
        when(requestSpec.stream()).thenReturn(streamResponseSpec);
        when(streamResponseSpec.content())
                .thenReturn(Flux.just("Частич").concatWith(Flux.never()));

        doAnswer(invocation -> {
            Runnable runnable = invocation.getArgument(0);
            runnable.run();
            return null;
        }).when(executor).execute(any(Runnable.class));

        controller.send();

        // Стрим активен: assistant-реплика ещё НЕ сохранена (нет терминала).
        verify(rawPersistService, never()).persistAssistant(anyString(), anyString(), any(Instant.class));

        // Порт закрытия сессии — как его вызывает SessionEndService до снапшота сообщений.
        controller.abortAndPersistPartial();

        verify(rawPersistService).persistAssistant(eq("session-test"), eq("Частич"), any(Instant.class));
    }
}
