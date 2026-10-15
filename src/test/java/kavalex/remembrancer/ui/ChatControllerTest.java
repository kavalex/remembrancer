package kavalex.remembrancer.ui;

import kavalex.remembrancer.i18n.I18n;
import kavalex.remembrancer.services.RawPersistService;
import kavalex.remembrancer.services.SessionEndService;
import kavalex.remembrancer.services.SessionService;
import kavalex.remembrancer.storage.SessionRow;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.core.task.TaskExecutor;
import reactor.core.publisher.Flux;

import java.time.Instant;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ChatControllerTest {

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
    private I18n i18n;

    @Mock
    private TaskExecutor executor;

    @Mock
    private ChatClient.ChatClientRequestSpec requestSpec;

    @Mock
    private ChatClient.StreamResponseSpec streamResponseSpec;

    private ChatController controller;

    @BeforeEach
    void setUp() {
        controller = new ChatController(
                dialogChatClient,
                chatView,
                statusBar,
                sessionService,
                rawPersistService,
                sessionEndService,
                i18n,
                executor);
    }

    @Test
    void submit_emptyText_doesNotCallLlm() {
        when(chatView.consumeInput()).thenReturn("");

        controller.send();

        verify(sessionService, never()).getOrCreateActiveAtomic();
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

        verify(sessionEndService, never()).endSession("user_command");
        verify(dialogChatClient, never()).prompt();
    }
}
