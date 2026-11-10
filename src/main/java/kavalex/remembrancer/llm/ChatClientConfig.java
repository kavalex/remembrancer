package kavalex.remembrancer.llm;

import kavalex.remembrancer.properties.RemembrancerProperties;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.advisor.MessageChatMemoryAdvisor;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.ollama.api.OllamaChatOptions;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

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
 *   <li>{@code judgeInputChatClient} — входной LLM-guardrail (короткий текст: длина
 *       ограничена {@code remembrancer.guardrails.max-length});</li>
 *   <li>{@code judgeAnswerChatClient} — оценка уверенности ответа (на вход идёт весь
 *       ответ ассистента, поэтому контекст больше).</li>
 * </ul>
 *
 * <p><b>Почему судья разведён на два клиента (05-audit-43).</b> Контекст Ollama
 * резервируется под {@code num_ctx} на каждый запрос, а у этих задач разный объём
 * входа. Один клиент с общим {@code num_ctx} либо жёг память под входной фильтр, либо
 * (при уменьшении) молча обрезал длинный ответ при оценке уверенности. Per-call
 * {@code .options(...)} здесь неприменим: {@code DefaultChatClient.options(...)}
 * <b>перезаписывает</b> {@code defaultOptions} целиком, теряя {@code model} и
 * {@code temperature} задачи (проверено по исходникам 2.0.1).
 *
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

    /**
     * Собеседник с памятью диалога, инструментами и guardrails в цепочке советников.
     *
     * <p>Порядок с инициализацией промптов обеспечивает {@link PromptLoader}: шаблоны
     * нужны ему самому, поэтому {@code @DependsOn} здесь не требуется (05-audit-49).
     */
    @Bean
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

    /** Суммаризация сессии (порядок с промптами — через {@link PromptLoader}). */
    @Bean
    public ChatClient summarizeChatClient(ChatModel chatModel,
                                          PromptLoader promptLoader,
                                          RemembrancerProperties properties) {
        var settings = properties.tasks().summarize();
        return ChatClient.builder(chatModel)
                .defaultSystem(promptLoader.load("summarize", DEFAULT_SUMMARIZE_PROMPT))
                // 05-audit-23: контекст под задачу, а не общий 16k на каждый вызов.
                .defaultOptions(options(settings.model(), settings.temperature(),
                        settings.contextTokens()))
                .build();
    }

    /**
     * Входной LLM-guardrail: без советников и памяти — его вызовы не должны проходить
     * через guardrails диалога (иначе рекурсия) и не должны засорять историю сессии.
     *
     * <p>Системный промпт задаётся при вызове ({@link JudgeService}), а не как
     * {@code defaultSystem}: у задач судьи разные промпты схемы.
     *
     * <p>Контекст — {@code remembrancer.judge.context-tokens}: вход ограничен
     * {@code remembrancer.guardrails.max-length}, поэтому запаса хватает.
     */
    @Bean
    public ChatClient judgeInputChatClient(ChatModel chatModel, RemembrancerProperties properties) {
        return judgeClient(chatModel, properties, properties.judge().contextTokens());
    }

    /**
     * Оценка уверенности ответа: на вход идёт весь ответ ассистента, поэтому контекст
     * из {@code remembrancer.judge.answer-context-tokens} (больше, чем у входного фильтра).
     *
     * <p>Прочие опции задачи (модель, температура) — те же, что у входного фильтра:
     * меняется только резерв контекста.
     */
    @Bean
    public ChatClient judgeAnswerChatClient(ChatModel chatModel, RemembrancerProperties properties) {
        return judgeClient(chatModel, properties, properties.judge().answerContextTokens());
    }

    private static ChatClient judgeClient(ChatModel chatModel, RemembrancerProperties properties,
                                          int contextTokens) {
        var settings = properties.judge();
        return ChatClient.builder(chatModel)
                .defaultOptions(options(settings.model(), settings.temperature(), contextTokens))
                .build();
    }

    /**
     * Опции модели для конкретной задачи.
     *
     * <p>{@code defaultOptions} принимает именно {@code ChatOptions.Builder}, поэтому
     * хелпер возвращает builder: собирать опции и тут же вызывать {@code .mutate()}
     * (build → mutate) — лишний round-trip без изменения смысла (05-audit-48).
     *
     * <p>Вынесено отдельным методом, чтобы контракт «модель и температура из секции,
     * контекст — от задачи» можно было проверить тестом без поднятия контекста Spring
     * и без сетевых вызовов.
     *
     * @param model         имя модели Ollama
     * @param temperature   температура генерации
     * @param contextTokens {@code num_ctx} для конкретной задачи
     * @return builder опций Ollama
     */
    static OllamaChatOptions.Builder options(String model, double temperature, int contextTokens) {
        return OllamaChatOptions.builder()
                .model(model)
                .temperature(temperature)
                .numCtx(contextTokens);
    }
}
