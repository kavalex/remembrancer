package kavalex.remembrancer.llm;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.ai.chat.client.ChatClient;
import reactor.core.publisher.Flux;

import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Тесты {@link AssistantStreamer} (05-audit-52).
 *
 * <p>Проверяется контракт, который слой {@code ui} больше не видит напрямую:
 * накопление текста, терминальные события и отмена — всё внутри {@code llm}.
 */
@ExtendWith(MockitoExtension.class)
class AssistantStreamerTest {

    @Mock
    private ChatClient chatClient;

    @Mock
    private ChatClient.ChatClientRequestSpec requestSpec;

    @Mock
    private ChatClient.StreamResponseSpec streamSpec;

    @Mock
    private AssistantStreamListener listener;

    private AssistantStreamer streamer() {
        when(chatClient.prompt()).thenReturn(requestSpec);
        when(requestSpec.user(anyString())).thenReturn(requestSpec);
        //noinspection unchecked
        when(requestSpec.advisors(any(Consumer.class))).thenReturn(requestSpec);
        when(requestSpec.stream()).thenReturn(streamSpec);
        return new AssistantStreamer(chatClient);
    }

    @Test
    void start_deliversChunksAndAccumulatesText() {
        when(streamSpec.content()).thenReturn(Flux.just("При", "вет"));

        AssistantStream stream = streamer().start("s1", "привет", listener);

        verify(listener).onChunk("При");
        verify(listener).onChunk("вет");
        verify(listener).onComplete("Привет");
        assertThat(stream.accumulated()).isEqualTo("Привет");
    }

    @Test
    void start_onError_passesPartialText() {
        when(streamSpec.content()).thenReturn(
                Flux.concat(Flux.just("Половина"), Flux.error(new IllegalStateException("обрыв"))));

        streamer().start("s1", "вопрос", listener);

        verify(listener).onError(any(IllegalStateException.class), org.mockito.ArgumentMatchers.eq("Половина"));
        verify(listener, never()).onComplete(anyString());
    }

    @Test
    void start_guardrailDenial_arrivesAsErrorWithoutChunks() {
        GuardrailDeniedException denied =
                new GuardrailDeniedException(GuardrailDeniedException.Reason.JUDGE, "недопустимо");
        when(streamSpec.content()).thenReturn(Flux.error(denied));

        streamer().start("s1", "плохой запрос", listener);

        verify(listener).onError(denied, "");
        verify(listener, never()).onChunk(anyString());
    }

    @Test
    void accumulated_survivesCancel() {
        when(streamSpec.content()).thenReturn(Flux.just("частичный").concatWith(Flux.never()));

        AssistantStream stream = streamer().start("s1", "вопрос", listener);
        stream.cancel();

        assertThat(stream.accumulated()).isEqualTo("частичный");
    }

    @Test
    void cancel_isIdempotent() {
        when(streamSpec.content()).thenReturn(Flux.never());

        AssistantStream stream = streamer().start("s1", "вопрос", listener);
        stream.cancel();
        stream.cancel();

        assertThat(stream.accumulated()).isEmpty();
    }

    @Test
    void start_passesConversationIdToMemoryAdvisor() {
        when(streamSpec.content()).thenReturn(Flux.empty());

        streamer().start("session-42", "вопрос", listener);

        ArgumentCaptor<Consumer<ChatClient.AdvisorSpec>> captor = ArgumentCaptor.forClass(Consumer.class);
        verify(requestSpec).advisors(captor.capture());

        ChatClient.AdvisorSpec spec = org.mockito.Mockito.mock(ChatClient.AdvisorSpec.class);
        captor.getValue().accept(spec);
        verify(spec).param(org.springframework.ai.chat.memory.ChatMemory.CONVERSATION_ID, "session-42");
    }
}
