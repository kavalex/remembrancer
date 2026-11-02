package kavalex.remembrancer.llm;

import kavalex.remembrancer.properties.RemembrancerProperties;
import kavalex.remembrancer.properties.TestProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.api.CallAdvisorChain;
import org.springframework.ai.chat.client.advisor.api.StreamAdvisorChain;
import org.springframework.ai.chat.prompt.Prompt;
import reactor.core.publisher.Flux;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Тесты {@link LlmJudgeGuardAdvisor}: второй рубеж input guardrail на LLM-судье
 * (WF-21 точка №9, шаг 03-refocus/02).
 */
@ExtendWith(MockitoExtension.class)
class LlmJudgeGuardAdvisorTest {

    @Mock
    private JudgeService judgeService;

    @Mock
    private CallAdvisorChain callChain;

    @Mock
    private StreamAdvisorChain streamChain;

    private static RemembrancerProperties properties(boolean enabled) {
        return TestProperties.withInputJudge(enabled);
    }

    private static ChatClientRequest request(String text) {
        return new ChatClientRequest(new Prompt(text), Map.of());
    }

    @Test
    void judgeDenies_throwsWithJudgeReason() {
        when(judgeService.judgeInput("плохой запрос"))
                .thenReturn(new JudgeVerdict(false, "запрос чужих данных"));
        LlmJudgeGuardAdvisor advisor = new LlmJudgeGuardAdvisor(judgeService, properties(true));

        GuardrailDeniedException ex = assertThrows(GuardrailDeniedException.class,
                () -> advisor.adviseCall(request("плохой запрос"), callChain));

        assertSame(GuardrailDeniedException.Reason.JUDGE, ex.reason());
        verify(callChain, never()).nextCall(any());
    }

    @Test
    void judgeAllows_delegatesToChain() {
        when(judgeService.judgeInput("напомни про встречу"))
                .thenReturn(new JudgeVerdict(true, "обычная просьба"));
        LlmJudgeGuardAdvisor advisor = new LlmJudgeGuardAdvisor(judgeService, properties(true));
        ChatClientRequest request = request("напомни про встречу");
        ChatClientResponse response = ChatClientResponse.builder().build();
        when(callChain.nextCall(request)).thenReturn(response);

        assertSame(response, advisor.adviseCall(request, callChain));
    }

    @Test
    void disabled_skipsJudgeEntirely() {
        LlmJudgeGuardAdvisor advisor = new LlmJudgeGuardAdvisor(judgeService, properties(false));
        ChatClientRequest request = request("плохой запрос");
        ChatClientResponse response = ChatClientResponse.builder().build();
        when(callChain.nextCall(request)).thenReturn(response);

        assertSame(response, advisor.adviseCall(request, callChain));
        verify(judgeService, never()).judgeInput(any());
    }

    @Test
    void judgeFailure_propagatesFailFast() {
        when(judgeService.judgeInput("запрос")).thenThrow(new IllegalStateException("модель недоступна"));
        LlmJudgeGuardAdvisor advisor = new LlmJudgeGuardAdvisor(judgeService, properties(true));

        assertThrows(IllegalStateException.class,
                () -> advisor.adviseCall(request("запрос"), callChain));
        verify(callChain, never()).nextCall(any());
    }

    @Test
    void streamDenied_emitsErrorWithoutCallingChain() {
        when(judgeService.judgeInput("плохой запрос"))
                .thenReturn(new JudgeVerdict(false, "недопустимо"));
        LlmJudgeGuardAdvisor advisor = new LlmJudgeGuardAdvisor(judgeService, properties(true));

        Flux<ChatClientResponse> flux = advisor.adviseStream(request("плохой запрос"), streamChain);

        Throwable error = assertThrows(Throwable.class, flux::blockLast);
        assertSame(GuardrailDeniedException.class, error.getClass());
        verify(streamChain, never()).nextStream(any());
    }

    @Test
    void streamAllowed_delegatesToChain() {
        when(judgeService.judgeInput("привет")).thenReturn(new JudgeVerdict(true, "ок"));
        LlmJudgeGuardAdvisor advisor = new LlmJudgeGuardAdvisor(judgeService, properties(true));
        ChatClientRequest request = request("привет");
        ChatClientResponse response = ChatClientResponse.builder().build();
        when(streamChain.nextStream(request)).thenReturn(Flux.just(response));

        assertSame(response, advisor.adviseStream(request, streamChain).blockLast());
    }

    @Test
    void blankInput_isLeftToRulesAdvisor() {
        LlmJudgeGuardAdvisor advisor = new LlmJudgeGuardAdvisor(judgeService, properties(true));
        ChatClientRequest request = request("  ");
        ChatClientResponse response = ChatClientResponse.builder().build();
        when(callChain.nextCall(request)).thenReturn(response);

        assertSame(response, advisor.adviseCall(request, callChain));
        verify(judgeService, never()).judgeInput(any());
    }
}
