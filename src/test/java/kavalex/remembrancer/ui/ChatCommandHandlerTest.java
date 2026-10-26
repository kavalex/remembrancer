package kavalex.remembrancer.ui;

import javafx.application.Platform;
import kavalex.remembrancer.i18n.I18n;
import kavalex.remembrancer.services.SessionService;
import kavalex.remembrancer.services.TopicSummary;
import kavalex.remembrancer.services.TopicUiService;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.core.task.TaskExecutor;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Тесты команд {@link ChatCommandHandler} (шаг 03-08, закрыто в FX-11): {@code /end},
 * {@code /topic <id>}, {@code /topic}, {@code /topics}, {@code /new}, неизвестная.
 *
 * <p>Проверяются: маршрутизация на кооператоры, неперсист команд (I-22), неизвестная
 * команда — ошибка ввода (не {@code statusBar.setLlmError}), парсинг аргументов.
 */
@ExtendWith(MockitoExtension.class)
class ChatCommandHandlerTest {

    private static final AtomicBoolean TOOLKIT_STARTED = new AtomicBoolean(false);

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
    private SessionService sessionService;

    @Mock
    private TopicUiService topicUiService;

    @Mock
    private SessionLifecycleCoordinator sessionLifecycle;

    @Mock
    private TopicPresenter topicPresenter;

    @Mock
    private ChatView chatView;

    @Mock
    private I18n i18n;

    @Mock
    private TaskExecutor executor;

    private ChatCommandHandler handler;

    @BeforeEach
    void setUp() {
        handler = new ChatCommandHandler(
                sessionService, topicUiService, sessionLifecycle,
                topicPresenter, chatView, i18n, executor);
    }

    /** Выполняет задачу executor синхронно и дожидается завершения runLater-обновлений. */
    private void executeInlineAndAwaitJfx() throws InterruptedException {
        CountDownLatch jfxLatch = new CountDownLatch(1);
        doAnswer(invocation -> {
            Runnable runnable = invocation.getArgument(0);
            runnable.run();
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
    void endCommand_endsSession() {
        assertTrue(handler.handleCommand("/end"));

        verify(sessionLifecycle).requestSessionEnd("user_command");
    }

    @Test
    void topicAssign_knownId_assignsAndShowsHeader() throws InterruptedException {
        when(i18n.get("topic.command.assigned")).thenReturn("assigned");
        when(topicUiService.findById("payments"))
                .thenReturn(Optional.of(new TopicSummary("payments", "Оплата счетов")));
        when(sessionService.getOrCreateActiveAtomicId()).thenReturn("session-1");
        executeInlineAndAwaitJfx();

        assertTrue(handler.handleCommand("/topic payments"));

        verify(topicUiService).assignTopic("session-1", "payments");
        verify(chatView).setTopicHeader("Оплата счетов");
        verify(topicPresenter).refreshTree();
        verify(chatView).showInfo("assigned");
    }

    @Test
    void topicAssign_unknownId_showsNotFound() throws InterruptedException {
        when(i18n.get("topic.command.notfound", "unknown")).thenReturn("notfound");
        when(topicUiService.findById("unknown")).thenReturn(Optional.empty());
        executeInlineAndAwaitJfx();

        assertTrue(handler.handleCommand("/topic unknown"));

        verify(chatView).showError("notfound");
        verify(topicUiService, never()).assignTopic(anyString(), anyString());
    }

    @Test
    void topicAssign_twoArgs_isUnknownCommand() {
        when(i18n.get("command.unknown", "/topic")).thenReturn("unknown");

        assertTrue(handler.handleCommand("/topic a b"));

        verify(chatView).showError("unknown");
        verify(executor, never()).execute(any(Runnable.class));
    }

    @Test
    void topicBare_showsChoice() throws InterruptedException {
        when(topicUiService.activeTopics()).thenReturn(List.of(
                new TopicSummary("payments", "Оплата счетов"),
                new TopicSummary("hr", "Сотрудники")));
        executeInlineAndAwaitJfx();

        assertTrue(handler.handleCommand("/topic"));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<TopicOption>> captor = ArgumentCaptor.forClass(List.class);
        verify(chatView).showTopicChoice(captor.capture());
        assertEquals(2, captor.getValue().size());
        assertEquals(new TopicOption("payments", "Оплата счетов"), captor.getValue().get(0));
    }

    @Test
    void topicBare_empty_showsEmpty() throws InterruptedException {
        when(i18n.get("topic.command.empty")).thenReturn("empty");
        when(topicUiService.activeTopics()).thenReturn(List.of());
        executeInlineAndAwaitJfx();

        assertTrue(handler.handleCommand("/topic"));

        verify(chatView).showInfo("empty");
        verify(chatView, never()).showTopicChoice(any());
    }

    @Test
    void topicsCommand_listsDisplayNames() throws InterruptedException {
        when(topicUiService.activeTopics()).thenReturn(List.of(
                new TopicSummary("payments", "Оплата счетов"),
                new TopicSummary("hr", "Сотрудники")));
        executeInlineAndAwaitJfx();

        assertTrue(handler.handleCommand("/topics"));

        verify(chatView).showInfo("Оплата счетов\nСотрудники");
    }

    @Test
    void topicsCommand_empty_showsEmpty() throws InterruptedException {
        when(i18n.get("topic.command.empty")).thenReturn("empty");
        when(topicUiService.activeTopics()).thenReturn(List.of());
        executeInlineAndAwaitJfx();

        assertTrue(handler.handleCommand("/topics"));

        verify(chatView).showInfo("empty");
    }

    @Test
    void newCommand_resetsHeaderAndEndsSession() {
        assertTrue(handler.handleCommand("/new"));

        verify(chatView).setTopicHeader(null);
        verify(chatView).hideTopicChoice();
        verify(sessionLifecycle).requestSessionEnd("user_command");
    }

    @Test
    void unknownCommand_isUserInputError_notLlmError() {
        when(i18n.get("command.unknown", "/x")).thenReturn("unknown");

        assertTrue(handler.handleCommand("/x"));

        verify(chatView).showError("unknown");
        verify(executor, never()).execute(any(Runnable.class));
    }

    @Test
    void whitespaceAround_isTrimmed() throws InterruptedException {
        when(i18n.get("topic.command.assigned")).thenReturn("assigned");
        when(topicUiService.findById("payments"))
                .thenReturn(Optional.of(new TopicSummary("payments", "Оплата счетов")));
        when(sessionService.getOrCreateActiveAtomicId()).thenReturn("session-1");
        executeInlineAndAwaitJfx();

        assertTrue(handler.handleCommand("  /topic   payments  "));

        verify(topicUiService).assignTopic("session-1", "payments");
    }

    @Test
    void nonCommand_isNotHandled() {
        org.junit.jupiter.api.Assertions.assertFalse(handler.handleCommand("привет"));
        org.junit.jupiter.api.Assertions.assertFalse(handler.handleCommand("   "));
        org.junit.jupiter.api.Assertions.assertFalse(handler.handleCommand((String) null));
    }
}
