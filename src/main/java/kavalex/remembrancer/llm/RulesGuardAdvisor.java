package kavalex.remembrancer.llm;

import kavalex.remembrancer.properties.RemembrancerProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.api.CallAdvisor;
import org.springframework.ai.chat.client.advisor.api.CallAdvisorChain;
import org.springframework.ai.chat.client.advisor.api.StreamAdvisor;
import org.springframework.ai.chat.client.advisor.api.StreamAdvisorChain;
import org.springframework.core.Ordered;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;

import java.util.List;
import java.util.Locale;

/**
 * Детерминированный input guardrail (WF-21 точка №9, FR-D-13): пустой ввод,
 * превышение длины, стоп-фразы.
 *
 * <p><b>Почему advisor, а не вызов из контроллера.</b> Советник живёт внутри цепочки
 * {@code ChatClient} и срабатывает <b>до</b> модели: отклонённый запрос не тратит токены
 * и не требует отменять уже запущенный стрим (D-GUARDRAILS-IN-CHAIN). Это же снимает
 * гонку «guardrail против подписки», которая была в прежней схеме с параллельными задачами
 * на одном executor-потоке.
 *
 * <p><b>Порядок.</b> {@code HIGHEST_PRECEDENCE + 100} — снаружи
 * {@code MessageChatMemoryAdvisor} ({@code HIGHEST_PRECEDENCE + 200}): отклонённая реплика
 * не попадает в историю диалога и не уходит в LLM. Ниже по цепочке — LLM-судья
 * ({@link LlmJudgeGuardAdvisor}), который видит только запросы, прошедшие правила.
 *
 * <p><b>Реализация интерфейсов напрямую.</b> {@code BaseAdvisor} не умеет прерывать
 * цепочку: его {@code before} обязан вернуть запрос, а исключение в потоке он оборачивает
 * в {@code IllegalStateException}. Поэтому {@link CallAdvisor} и {@link StreamAdvisor}
 * реализованы явно (как в {@code SafeGuardAdvisor}), и отказ — это
 * {@link GuardrailDeniedException} без вызова {@code chain.next*()}.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RulesGuardAdvisor implements CallAdvisor, StreamAdvisor {

    /** Снаружи advisor'а памяти: отказ не должен оседать в истории диалога. */
    static final int ORDER = Ordered.HIGHEST_PRECEDENCE + 100;

    private static final String NAME = "RulesGuardAdvisor";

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
        String text = request.prompt().getUserMessage().getText();
        if (text == null || text.isBlank()) {
            throw deny("пустой запрос");
        }

        var rules = properties.guardrails();
        if (text.length() > rules.maxLength()) {
            throw deny("длина " + text.length() + " > " + rules.maxLength());
        }

        String lower = text.toLowerCase(Locale.ROOT);
        List<String> denylist = rules.denylist();
        for (String phrase : denylist) {
            if (!phrase.isBlank() && lower.contains(phrase.toLowerCase(Locale.ROOT))) {
                throw deny("стоп-фраза");
            }
        }
    }

    private GuardrailDeniedException deny(String detail) {
        log.debug("Input guardrail (правила): отказ, {}", detail);
        return new GuardrailDeniedException(GuardrailDeniedException.Reason.RULE, detail);
    }
}
