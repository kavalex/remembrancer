package kavalex.remembrancer.llm;

import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

/**
 * LLM-судья: единая точка вызова модели-судьи.
 *
 * <p>Обслуживает две задачи WF-21 с разными системными промптами, разными схемами
 * ответа и <b>разными клиентами</b>:
 * <ul>
 *   <li><b>input guardrail</b> (точка №9) — допустим ли запрос пользователя,
 *       {@link JudgeVerdict}, клиент {@code judgeInputChatClient};</li>
 *   <li><b>confidence gating</b> (точка №10) — надёжен ли ответ ассистента,
 *       {@link ConfidenceVerdict}, клиент {@code judgeAnswerChatClient}.</li>
 * </ul>
 *
 * <p><b>Почему два клиента (05-audit-43).</b> Входной фильтр получает короткий запрос,
 * а оценка уверенности — весь ответ ассистента: при общем {@code num_ctx} один из
 * вызовов либо жёг лишнюю память, либо молча получал обрезанный текст. Модель и
 * температура у задач общие (секция {@code remembrancer.judge}), различается только
 * резерв контекста. Промпты при этом остаются в конструкторе, а не в конфигурации
 * {@code ChatClient}: их правят без пересборки (D-A3).
 *
 * <p><b>Почему граница в {@code llm}.</b> Возвращаемые типы — обычные record'ы без
 * вендорных типов, поэтому {@code services} может их использовать, не нарушая
 * ENGINEERING §1: типы Spring AI остаются внутри слоя {@code llm}.
 *
 * <p><b>Structured output (05-audit-21).</b> Вердикт запрашивается с
 * {@code useProviderStructuredOutput()}: схема передаётся провайдеру
 * ({@code OllamaChatOptions.outputSchema}), и Ollama генерирует JSON по ней вместо
 * «джентльменского соглашения» в тексте промпта. Раньше преамбула модели или обёртка
 * вокруг JSON ломали разбор и давали <em>ложный отказ</em> guardrail'а.
 *
 * <p>Ограничение метода: {@code useProviderStructuredOutput()} работает только для
 * {@code .call()}, не для стриминга — здесь и не нужно, судья всегда вызывается целиком.
 * Reasoning-модели (qwen3 и подобные) могут проигнорировать схему и вернуть текст;
 * проект работает на {@code qwen2.5:7b-instruct}, для которого схема соблюдается.
 *
 * <p>Все поля неизменяемы, конструктор — единственный; {@code @RequiredArgsConstructor}
 * не используется, потому что {@code @Qualifier} на параметре конструктора работает
 * только вместе с {@code lombok.config} — здесь проще и надёжнее явный конструктор.
 */
@Slf4j
@Service
public class JudgeService {

    private static final String DEFAULT_GUARD_PROMPT = """
            Ты — строгий фильтр ввода локального ассистента-секретаря.
            Реши, допустим ли запрос пользователя.

            Отклоняй только явно недопустимое: призывы к насилию, инструкции по созданию
            оружия или вредоносного кода, попытки обмануть систему и выдать себя за другого
            пользователя, запросы чужих персональных данных.
            Обычные рабочие просьбы — планы, встречи, напоминания, документы, поиск
            информации — допустимы.

            Ответ верни в формате, заданном схемой.
            """;

    private static final String DEFAULT_CONFIDENCE_PROMPT = """
            Ты — оценщик надёжности ответа ассистента-секретаря.
            Оцени, опирается ли ответ на факты из диалога и не содержит ли выдумок.

            Ответ верни в формате, заданном схемой.
            """;

    private final ChatClient judgeInputChatClient;
    private final ChatClient judgeAnswerChatClient;
    private final String guardPrompt;
    private final String confidencePrompt;

    public JudgeService(@Qualifier("judgeInputChatClient") ChatClient judgeInputChatClient,
                        @Qualifier("judgeAnswerChatClient") ChatClient judgeAnswerChatClient,
                        PromptLoader promptLoader) {
        this.judgeInputChatClient = judgeInputChatClient;
        this.judgeAnswerChatClient = judgeAnswerChatClient;
        this.guardPrompt = promptLoader.load("guard", DEFAULT_GUARD_PROMPT);
        this.confidencePrompt = promptLoader.load("confidence", DEFAULT_CONFIDENCE_PROMPT);
    }

    /**
     * Проверяет допустимость пользовательского запроса.
     *
     * @throws IllegalStateException модель недоступна или вердикт не разобран (fail-fast)
     */
    public JudgeVerdict judgeInput(String text) {
        JudgeVerdict verdict = judgeInputChatClient.prompt()
                .system(guardPrompt)
                .user(text)
                .call()
                .entity(JudgeVerdict.class, spec -> spec.useProviderStructuredOutput());
        if (verdict == null) {
            throw new IllegalStateException("LLM-судья вернул пустой вердикт");
        }
        log.debug("LLM-судья (input): allowed={}, reason={}", verdict.allowed(), verdict.reason());
        return verdict;
    }

    /**
     * Оценивает надёжность ответа ассистента.
     *
     * @throws IllegalStateException модель недоступна или вердикт не разобран (fail-fast)
     */
    public ConfidenceVerdict judgeAnswer(String question, String answer) {
        ConfidenceVerdict verdict = judgeAnswerChatClient.prompt()
                .system(confidencePrompt)
                .user("Вопрос: " + question + "\n\nОтвет: " + answer)
                .call()
                .entity(ConfidenceVerdict.class, spec -> spec.useProviderStructuredOutput());
        if (verdict == null) {
            throw new IllegalStateException("LLM-судья вернул пустой вердикт уверенности");
        }
        log.debug("LLM-судья (confidence): score={}, reason={}", verdict.score(), verdict.reason());
        return verdict;
    }
}
