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
 * Тесты {@link JudgeService} (05-audit-21, 05-audit-43).
 *
 * <p>Проверяется контракт structured output: вердикт запрашивается с
 * {@code useProviderStructuredOutput()} (схема уходит провайдеру, а не «в текст промпта»),
 * пустой ответ модели трактуется как fail-fast {@link IllegalStateException}, а каждая
 * задача идёт через свой клиент — у них разный резерв контекста.
 */
@ExtendWith(MockitoExtension.class)
class JudgeServiceTest {

    @Mock
    private ChatClient judgeInputChatClient;

    @Mock
    private ChatClient judgeAnswerChatClient;

    @Mock
    private ChatClient.ChatClientRequestSpec inputRequestSpec;

    @Mock
    private ChatClient.ChatClientRequestSpec answerRequestSpec;

    @Mock
    private ChatClient.CallResponseSpec inputCallSpec;

    @Mock
    private ChatClient.CallResponseSpec answerCallSpec;

    @Mock
    private ChatClient.EntityParamSpec entityParamSpec;

    private JudgeService service() {
        PromptLoader promptLoader = mock(PromptLoader.class);
        when(promptLoader.load(anyString(), anyString()))
                .thenAnswer(call -> call.getArgument(1));
        return new JudgeService(judgeInputChatClient, judgeAnswerChatClient, promptLoader);
    }

    private void stubInputChain() {
        when(judgeInputChatClient.prompt()).thenReturn(inputRequestSpec);
        when(inputRequestSpec.system(anyString())).thenReturn(inputRequestSpec);
        when(inputRequestSpec.user(anyString())).thenReturn(inputRequestSpec);
        when(inputRequestSpec.call()).thenReturn(inputCallSpec);
    }

    private void stubAnswerChain() {
        when(judgeAnswerChatClient.prompt()).thenReturn(answerRequestSpec);
        when(answerRequestSpec.system(anyString())).thenReturn(answerRequestSpec);
        when(answerRequestSpec.user(anyString())).thenReturn(answerRequestSpec);
        when(answerRequestSpec.call()).thenReturn(answerCallSpec);
    }

    @Test
    void judgeInput_usesProviderStructuredOutput() {
        stubInputChain();
        when(inputCallSpec.entity(eq(JudgeVerdict.class), any()))
                .thenReturn(new JudgeVerdict(true, "рабочий запрос"));

        JudgeVerdict verdict = service().judgeInput("Составь план на неделю");

        assertThat(verdict.allowed()).isTrue();
        assertProviderStructuredOutputRequested(inputCallSpec, JudgeVerdict.class);
    }

    @Test
    void judgeAnswer_usesProviderStructuredOutput() {
        stubAnswerChain();
        when(answerCallSpec.entity(eq(ConfidenceVerdict.class), any()))
                .thenReturn(new ConfidenceVerdict(0.9, "опирается на диалог"));

        ConfidenceVerdict verdict = service().judgeAnswer("Вопрос", "Ответ");

        assertThat(verdict.score()).isEqualTo(0.9);
        assertProviderStructuredOutputRequested(answerCallSpec, ConfidenceVerdict.class);
    }

    /**
     * 05-audit-43: входной фильтр и оценка уверенности идут через разные клиенты —
     * у них разный {@code num_ctx}, а делить один клиент значит либо жечь память,
     * либо молча обрезать длинный ответ.
     */
    @Test
    void judgeInput_doesNotUseAnswerClient() {
        stubInputChain();
        when(inputCallSpec.entity(eq(JudgeVerdict.class), any()))
                .thenReturn(new JudgeVerdict(true, "ок"));

        service().judgeInput("текст");

        verify(judgeInputChatClient).prompt();
        verify(judgeAnswerChatClient, org.mockito.Mockito.never()).prompt();
    }

    @Test
    void judgeAnswer_doesNotUseInputClient() {
        stubAnswerChain();
        when(answerCallSpec.entity(eq(ConfidenceVerdict.class), any()))
                .thenReturn(new ConfidenceVerdict(0.9, "ок"));

        service().judgeAnswer("вопрос", "ответ");

        verify(judgeAnswerChatClient).prompt();
        verify(judgeInputChatClient, org.mockito.Mockito.never()).prompt();
    }

    @Test
    void judgeInput_nullVerdict_failsFast() {
        stubInputChain();
        when(inputCallSpec.entity(eq(JudgeVerdict.class), any())).thenReturn(null);

        assertThatThrownBy(() -> service().judgeInput("текст"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("пустой вердикт");
    }

    @Test
    void judgeAnswer_nullVerdict_failsFast() {
        stubAnswerChain();
        when(answerCallSpec.entity(eq(ConfidenceVerdict.class), any())).thenReturn(null);

        assertThatThrownBy(() -> service().judgeAnswer("вопрос", "ответ"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("пустой вердикт");
    }

    @SuppressWarnings("unchecked")
    private void assertProviderStructuredOutputRequested(ChatClient.CallResponseSpec callSpec,
                                                         Class<?> verdictType) {
        ArgumentCaptor<Consumer<ChatClient.EntityParamSpec>> captor =
                ArgumentCaptor.forClass(Consumer.class);
        verify(callSpec).entity(eq(verdictType), captor.capture());
        captor.getValue().accept(entityParamSpec);
        verify(entityParamSpec).useProviderStructuredOutput();
    }
}
