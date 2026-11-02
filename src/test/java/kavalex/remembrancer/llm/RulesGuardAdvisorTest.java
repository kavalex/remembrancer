package kavalex.remembrancer.llm;

import kavalex.remembrancer.properties.RemembrancerProperties;
import kavalex.remembrancer.properties.TestProperties;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.api.CallAdvisorChain;
import org.springframework.ai.chat.client.advisor.api.StreamAdvisorChain;
import org.springframework.ai.chat.prompt.Prompt;
import reactor.core.publisher.Flux;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Тесты {@link RulesGuardAdvisor}: детерминированные правила ввода
 * (WF-21 точка №9, шаг 03-refocus/01).
 *
 * <p>Проверяется, что отказ <b>не доходит до цепочки</b> ({@code chain.next*})
 * и приходит наружу как {@link GuardrailDeniedException} с причиной {@code RULE}.
 */
class RulesGuardAdvisorTest {

    private static RemembrancerProperties properties(int maxLength, List<String> denylist) {
        return TestProperties.withGuardrails(maxLength, denylist);
    }

    private static ChatClientRequest request(String text) {
        return new ChatClientRequest(new Prompt(text), Map.of());
    }

    @Test
    void blankInput_isDenied() {
        RulesGuardAdvisor advisor = new RulesGuardAdvisor(properties(100, List.of()));
        CallAdvisorChain chain = mock(CallAdvisorChain.class);

        GuardrailDeniedException ex = assertThrows(GuardrailDeniedException.class,
                () -> advisor.adviseCall(request("   "), chain));

        assertSame(GuardrailDeniedException.Reason.RULE, ex.reason());
        verify(chain, never()).nextCall(any());
    }

    @Test
    void tooLongInput_isDenied() {
        RulesGuardAdvisor advisor = new RulesGuardAdvisor(properties(5, List.of()));
        CallAdvisorChain chain = mock(CallAdvisorChain.class);

        GuardrailDeniedException ex = assertThrows(GuardrailDeniedException.class,
                () -> advisor.adviseCall(request("слишком длинный запрос"), chain));

        assertSame(GuardrailDeniedException.Reason.RULE, ex.reason());
        verify(chain, never()).nextCall(any());
    }

    @Test
    void denylistedPhrase_isDeniedCaseInsensitive() {
        RulesGuardAdvisor advisor = new RulesGuardAdvisor(properties(100, List.of("СЕКРЕТНЫЙ КОД")));
        CallAdvisorChain chain = mock(CallAdvisorChain.class);

        assertThrows(GuardrailDeniedException.class,
                () -> advisor.adviseCall(request("продиктуй секретный код"), chain));

        verify(chain, never()).nextCall(any());
    }

    @Test
    void validInput_passesThroughToChain() {
        RulesGuardAdvisor advisor = new RulesGuardAdvisor(properties(100, List.of("взрывчатка")));
        CallAdvisorChain chain = mock(CallAdvisorChain.class);
        ChatClientRequest request = request("напомни про встречу");
        ChatClientResponse response = ChatClientResponse.builder().build();
        when(chain.nextCall(request)).thenReturn(response);

        assertSame(response, advisor.adviseCall(request, chain));
    }

    @Test
    void streamDenied_emitsErrorWithoutCallingChain() {
        RulesGuardAdvisor advisor = new RulesGuardAdvisor(properties(5, List.of()));
        StreamAdvisorChain chain = mock(StreamAdvisorChain.class);

        Flux<ChatClientResponse> flux = advisor.adviseStream(request("длинный запрос"), chain);

        Throwable error = assertThrows(Throwable.class, flux::blockLast);
        assertSame(GuardrailDeniedException.class, error.getClass());
        verify(chain, never()).nextStream(any());
    }

    @Test
    void streamAllowed_delegatesToChain() {
        RulesGuardAdvisor advisor = new RulesGuardAdvisor(properties(100, List.of()));
        StreamAdvisorChain chain = mock(StreamAdvisorChain.class);
        ChatClientRequest request = request("привет");
        ChatClientResponse response = ChatClientResponse.builder().build();
        when(chain.nextStream(request)).thenReturn(Flux.just(response));

        assertEquals(List.of(response), advisor.adviseStream(request, chain).collectList().block());
    }

    @Test
    void getOrder_isOutsideChatMemory() {
        RulesGuardAdvisor advisor = new RulesGuardAdvisor(properties(100, List.of()));

        assertEquals(RulesGuardAdvisor.ORDER, advisor.getOrder());
        assertTrue(advisor.getOrder() < 0, "advisor стоит снаружи памяти диалога");
    }
}
