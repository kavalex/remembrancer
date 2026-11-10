package kavalex.remembrancer.ui;

import kavalex.remembrancer.i18n.I18n;
import kavalex.remembrancer.services.RawPersistService;
import kavalex.remembrancer.services.SessionService;
import kavalex.remembrancer.services.TopicRouter;
import kavalex.remembrancer.services.TopicUiService;
import javafx.application.Platform;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.core.task.TaskExecutor;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Тесты связки {@link ChatController} (FX-10): контроллер только координирует
 * кооператоры. Разбор команд и детали стрима проверяются в их собственных тестах.
 */
@ExtendWith(MockitoExtension.class)
class ChatControllerTest {

    private static final AtomicBoolean TOOLKIT_STARTED = new AtomicBoolean(false);

    /**
     * Поднимаем JavaFX Toolkit один раз на JVM через {@link Platform#startup(Runnable)},
     * чтобы {@link Platform#runLater(Runnable)} был доступен при запуске {@code gradle test}
     * без графической оболочки.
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
    private ChatView chatView;

    @Mock
    private SessionService sessionService;

    @Mock
    private RawPersistService rawPersistService;

    @Mock
    private TopicRouter topicRouter;

    @Mock
    private TopicUiService topicUiService;

    @Mock
    private TopicPresenter topicPresenter;

    @Mock
    private ChatCommandHandler commandHandler;

    @Mock
    private ChatStreamCoordinator streamCoordinator;

    @Mock
    private SessionLifecycleCoordinator sessionLifecycle;

    @Mock
    private I18n i18n;

    @Mock
    private TaskExecutor executor;

    private ChatController controller;

    @BeforeEach
    void setUp() {
        // 05-audit-16: весь пайплайн отправки ушёл на chatExecutor — исполняем синхронно.
        lenient().doAnswer(invocation -> {
            Runnable runnable = invocation.getArgument(0);
            runnable.run();
            return null;
        }).when(executor).execute(any(Runnable.class));
        controller = new ChatController(
                chatView,
                sessionService,
                rawPersistService,
                topicRouter,
                topicUiService,
                topicPresenter,
                commandHandler,
                streamCoordinator,
                sessionLifecycle,
                i18n,
                executor);
    }

    @Test
    void submit_emptyText_doesNotCallLlm() {
        when(chatView.consumeInput()).thenReturn("");

        controller.send();

        verify(sessionService, never()).getOrCreateActiveAtomicId();
        verify(commandHandler, never()).handleCommand(anyString());
    }

    @Test
    void submit_commandHandled_doesNotPersistNorCallLlm() {
        when(chatView.consumeInput()).thenReturn("/end");
        when(commandHandler.handleCommand("/end")).thenReturn(true);

        controller.send();

        verify(sessionService, never()).getOrCreateActiveAtomicId();
        verify(rawPersistService, never()).persistUser(anyString(), anyString(), any(Instant.class));
        verify(executor, never()).execute(any(Runnable.class));
    }

    @Test
    void submit_validText_persistsUserMessage() {
        String text = "Привет";

        when(chatView.consumeInput()).thenReturn(text);
        when(commandHandler.handleCommand(text)).thenReturn(false);
        when(sessionService.getOrCreateActiveAtomicId()).thenReturn("session-test");

        controller.send();

        verify(rawPersistService).persistUser(anyString(), eq(text), any(Instant.class));
    }

    /**
     * 05-audit-16: «реплика пишется до вызова LLM» не означает «на потоке UI».
     * {@link ChatController#send()} обязан только отдать работу {@code chatExecutor}.
     */
    @Test
    void send_defersDatabaseWorkToExecutor() {
        String text = "Привет";
        when(chatView.consumeInput()).thenReturn(text);
        when(commandHandler.handleCommand(text)).thenReturn(false);

        List<Runnable> captured = new ArrayList<>();
        doAnswer(invocation -> {
            captured.add(invocation.getArgument(0));
            return null;
        }).when(executor).execute(any(Runnable.class));

        controller.send();

        verify(sessionService, never()).getOrCreateActiveAtomicId();
        verify(rawPersistService, never()).persistUser(anyString(), anyString(), any(Instant.class));
        verify(streamCoordinator, never()).startStream(anyString(), anyString(), any(StringBuffer.class));
        assertThat(captured).isNotEmpty();
    }
}
