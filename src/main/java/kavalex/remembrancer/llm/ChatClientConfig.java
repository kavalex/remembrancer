package kavalex.remembrancer.llm;

import kavalex.remembrancer.properties.RemembrancerProperties;
import kavalex.remembrancer.storage.PromptInitializer;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.advisor.MessageChatMemoryAdvisor;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.ollama.api.OllamaChatOptions;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.DependsOn;

import java.util.List;

/**
 * Ручное создание {@link ChatClient}-бинов (шаг 00-06, D-A6, ARCHITECTURE §4).
 *
 * <p>Автоконфигурация {@code ChatClient} отключена ({@code spring.ai.chat.client.enabled=false}),
 * так как приложению нужны отдельные клиенты на задачу:
 * <ul>
 *   <li>{@code dialogChatClient} — собеседник, с памятью диалога, инструментами и
 *       input guardrails в цепочке советников;</li>
 *   <li>{@code summarizeChatClient} — суммаризация сессии (структурированный вывод);</li>
 *   <li>{@code judgeChatClient} — LLM-судья (input guardrail и confidence gating),
 *       без памяти и без инструментов: вызов судьи не должен проходить через
 *       советники диалога.</li>
 * </ul>
 *
 * <p>Порядок советников задаётся их {@code getOrder()} (меньше — снаружи). Guardrails
 * стоят снаружи {@link MessageChatMemoryAdvisor}: отклонённая реплика не попадает в
 * историю диалога (D-GUARDRAILS-IN-CHAIN).
 */
@Configuration
public class ChatClientConfig {

    private static final String DEFAULT_DIALOG_PROMPT =
            "Ты — Remembrancer, локальный ассистент. Отвечай по-русски, кратко и по делу.";

    private static final String DEFAULT_SUMMARIZE_PROMPT =
            "Ты — суммаризатор диалогов. Выдели summary (1 абзац), facts, decisions, open_questions.";

    @Bean
    @DependsOn(PromptInitializer.BEAN_NAME)
    public ChatClient dialogChatClient(ChatModel chatModel,
                                       ChatMemory chatMemory,
                                       PromptLoader promptLoader,
                                       List<DialogToolProvider> toolProviders,
                                       RulesGuardAdvisor rulesGuardAdvisor,
                                       LlmJudgeGuardAdvisor llmJudgeGuardAdvisor) {
        return ChatClient.builder(chatModel)
                .defaultSystem(promptLoader.load("dialog", DEFAULT_DIALOG_PROMPT))
                .defaultAdvisors(rulesGuardAdvisor, llmJudgeGuardAdvisor,
                        MessageChatMemoryAdvisor.builder(chatMemory).build())
                .defaultTools(toolProviders.toArray())
                .build();
    }

    @Bean
    @DependsOn(PromptInitializer.BEAN_NAME)
    public ChatClient summarizeChatClient(ChatModel chatModel,
                                          PromptLoader promptLoader,
                                          RemembrancerProperties properties) {
        var settings = properties.tasks().summarize();
        OllamaChatOptions.Builder options = OllamaChatOptions.builder()
                .model(settings.model())
                .temperature(settings.temperature())
                // 05-audit-23: контекст под задачу, а не общий 16k на каждый вызов.
                .numCtx(settings.contextTokens());
        return ChatClient.builder(chatModel)
                .defaultSystem(promptLoader.load("summarize", DEFAULT_SUMMARIZE_PROMPT))
                .defaultOptions(options)
                .build();
    }

    /**
     * Судья без советников и памяти: его вызовы не должны проходить через guardrails
     * диалога (иначе рекурсия) и не должны засорять историю сессии.
     *
     * <p>Системный промпт задаётся при вызове ({@link JudgeService}), а не как
     * {@code defaultSystem}: один клиент обслуживает две задачи — входной фильтр и
     * оценку уверенности.
     */
    @Bean
    @DependsOn(PromptInitializer.BEAN_NAME)
    public ChatClient judgeChatClient(ChatModel chatModel, RemembrancerProperties properties) {
        var settings = properties.judge();
        OllamaChatOptions.Builder options = OllamaChatOptions.builder()
                .model(settings.model())
                .temperature(settings.temperature())
                .numCtx(settings.contextTokens());
        return ChatClient.builder(chatModel)
                .defaultOptions(options)
                .build();
    }
}
