package kavalex.remembrancer.llm;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.ai.chat.client.ChatClient;

import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Тесты {@link JudgeService} (05-audit-21).
 *
 * <p>Проверяется контракт structured output: вердикт запрашивается с
 * {@code useProviderStructuredOutput()} (схема уходит провайдеру, а не «в текст промпта»),
 * и пустой ответ модели трактуется как fail-fast {@link IllegalStateException}.
 */
@ExtendWith(MockitoExtension.class)
class JudgeServiceTest {

    @Mock
    private ChatClient judgeChatClient;

    @Mock
    private ChatClient.ChatClientRequestSpec requestSpec;

    @Mock
    private ChatClient.CallResponseSpec callSpec;

    @Mock
    private ChatClient.EntityParamSpec entityParamSpec;

    private JudgeService service() {
        PromptLoader promptLoader = mock(PromptLoader.class);
        when(promptLoader.load(anyString(), anyString()))
                .thenAnswer(call -> call.getArgument(1));
        return new JudgeService(judgeChatClient, promptLoader);
    }

    private void stubChain() {
        when(judgeChatClient.prompt()).thenReturn(requestSpec);
        when(requestSpec.system(anyString())).thenReturn(requestSpec);
        when(requestSpec.user(anyString())).thenReturn(requestSpec);
        when(requestSpec.call()).thenReturn(callSpec);
    }

    @Test
    void judgeInput_usesProviderStructuredOutput() {
        stubChain();
        when(callSpec.entity(eq(JudgeVerdict.class), any()))
                .thenReturn(new JudgeVerdict(true, "рабочий запрос"));

        JudgeVerdict verdict = service().judgeInput("Составь план на неделю");

        assertThat(verdict.allowed()).isTrue();
        assertProviderStructuredOutputRequested(JudgeVerdict.class);
    }

    @Test
    void judgeAnswer_usesProviderStructuredOutput() {
        stubChain();
        when(callSpec.entity(eq(ConfidenceVerdict.class), any()))
                .thenReturn(new ConfidenceVerdict(0.9, "опирается на диалог"));

        ConfidenceVerdict verdict = service().judgeAnswer("Вопрос", "Ответ");

        assertThat(verdict.score()).isEqualTo(0.9);
        assertProviderStructuredOutputRequested(ConfidenceVerdict.class);
    }

    @Test
    void judgeInput_nullVerdict_failsFast() {
        stubChain();
        when(callSpec.entity(eq(JudgeVerdict.class), any())).thenReturn(null);

        assertThatThrownBy(() -> service().judgeInput("текст"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("пустой вердикт");
    }

    @Test
    void judgeAnswer_nullVerdict_failsFast() {
        stubChain();
        when(callSpec.entity(eq(ConfidenceVerdict.class), any())).thenReturn(null);

        assertThatThrownBy(() -> service().judgeAnswer("вопрос", "ответ"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("пустой вердикт");
    }

    @SuppressWarnings("unchecked")
    private void assertProviderStructuredOutputRequested(Class<?> verdictType) {
        ArgumentCaptor<Consumer<ChatClient.EntityParamSpec>> captor =
                ArgumentCaptor.forClass(Consumer.class);
        verify(callSpec).entity(eq(verdictType), captor.capture());
        captor.getValue().accept(entityParamSpec);
        verify(entityParamSpec).useProviderStructuredOutput();
    }
}
