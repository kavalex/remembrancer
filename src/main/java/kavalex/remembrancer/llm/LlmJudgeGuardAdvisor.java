package kavalex.remembrancer.llm;

import kavalex.remembrancer.properties.RemembrancerProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.api.CallAdvisor;
import org.springframework.ai.chat.client.advisor.api.CallAdvisorChain;
import org.springframework.ai.chat.client.advisor.api.StreamAdvisor;
import org.springframework.ai.chat.client.advisor.api.StreamAdvisorChain;
import org.springframework.core.Ordered;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;

/**
 * Input guardrail на LLM-судье (WF-21 точка №9, FR-D-13).
 *
 * <p>Второй рубеж после {@link RulesGuardAdvisor}: правила ловят очевидное (пусто,
 * слишком длинно, стоп-фразы), судья — смысловые случаи, которые правилами не описать.
 * Как и правила, работает <b>до</b> модели-собеседника: отказ не тратит токены диалога
 * и не требует отмены стрима (D-GUARDRAILS-IN-CHAIN).
 *
 * <p><b>Порядок.</b> {@code HIGHEST_PRECEDENCE + 150} — внутри правил, но снаружи
 * {@code MessageChatMemoryAdvisor} ({@code +200}): отклонённая реплика не попадает в
 * историю диалога.
 *
 * <p><b>Отдельный клиент.</b> Судья работает на {@code judgeInputChatClient} через
 * {@link JudgeService} — без advisors и без памяти, иначе вызов судьи рекурсивно
 * проходил бы через собственные guardrails.
 *
 * <p><b>Fail-fast.</b> Сбой судьи (модель недоступна, невалидный JSON) — не «пропускаем
 * на всякий случай»: это {@link IllegalStateException} наружу (D-FAIL-FAST). Тихий
 * пропуск скрыл бы поломку защиты от пользователя.
 */
@Component
@RequiredArgsConstructor
public class LlmJudgeGuardAdvisor implements CallAdvisor, StreamAdvisor {

    /** Внутри правил, снаружи памяти диалога. */
    static final int ORDER = Ordered.HIGHEST_PRECEDENCE + 150;

    private static final String NAME = "LlmJudgeGuardAdvisor";

    private final JudgeService judgeService;
    private final RemembrancerProperties properties;

    @Override
    public ChatClientResponse adviseCall(ChatClientRequest request, CallAdvisorChain chain) {
        check(request);
        return chain.nextCall(request);
    }

    @Override
    public Flux<ChatClientResponse> adviseStream(ChatClientRequest request, StreamAdvisorChain chain) {
        try {
            check(request);
        } catch (GuardrailDeniedException ex) {
            return Flux.error(ex);
        }
        return chain.nextStream(request);
    }

    @Override
    public String getName() {
        return NAME;
    }

    @Override
    public int getOrder() {
        return ORDER;
    }

    private void check(ChatClientRequest request) {
        if (!properties.judge().inputGuardEnabled()) {
            return;
        }
        String text = request.prompt().getUserMessage().getText();
        if (text == null || text.isBlank()) {
            return;
        }

        JudgeVerdict verdict = judgeService.judgeInput(text);
        if (!verdict.allowed()) {
            throw new GuardrailDeniedException(GuardrailDeniedException.Reason.JUDGE, verdict.reason());
        }
    }
}
