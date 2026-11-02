package kavalex.remembrancer.llm;

import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

/**
 * LLM-судья: единая точка вызова модели-судьи ({@code judgeChatClient}).
 *
 * <p>Обслуживает две задачи WF-21 с разными системными промптами и разными схемами
 * ответа:
 * <ul>
 *   <li><b>input guardrail</b> (точка №9) — допустим ли запрос пользователя,
 *       {@link JudgeVerdict};</li>
 *   <li><b>confidence gating</b> (точка №10) — надёжен ли ответ ассистента,
 *       {@link ConfidenceVerdict}.</li>
 * </ul>
 *
 * <p><b>Почему отдельный сервис, а не два {@code ChatClient}-бина.</b> Модель,
 * температура и адрес провайдера у задач одинаковые; различается только системный
 * промпт. Два клиента дублировали бы настройку, а держать промпты в конфигурации
 * {@code ChatClient} нельзя — их правят без пересборки (D-A3).
 *
 * <p><b>Почему граница в {@code llm}.</b> Возвращаемые типы — обычные record'ы без
 * вендорных типов, поэтому {@code services} может их использовать, не нарушая
 * ENGINEERING §1: типы Spring AI остаются внутри слоя {@code llm}.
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

            Верни JSON: allowed — допустимость запроса, reason — краткое обоснование.
            """;

    private static final String DEFAULT_CONFIDENCE_PROMPT = """
            Ты — оценщик надёжности ответа ассистента-секретаря.
            Оцени, опирается ли ответ на факты из диалога и не содержит ли выдумок.

            Верни JSON: allowed — ответ надёжен, reason — краткое обоснование.
            """;

    private final ChatClient judgeChatClient;
    private final String guardPrompt;
    private final String confidencePrompt;

    public JudgeService(@Qualifier("judgeChatClient") ChatClient judgeChatClient,
                        PromptLoader promptLoader) {
        this.judgeChatClient = judgeChatClient;
        this.guardPrompt = promptLoader.load("guard", DEFAULT_GUARD_PROMPT);
        this.confidencePrompt = promptLoader.load("confidence", DEFAULT_CONFIDENCE_PROMPT);
    }

    /**
     * Проверяет допустимость пользовательского запроса.
     *
     * @throws IllegalStateException модель недоступна или вердикт не разобран (fail-fast)
     */
    public JudgeVerdict judgeInput(String text) {
        JudgeVerdict verdict = judgeChatClient.prompt()
                .system(guardPrompt)
                .user(text)
                .call()
                .entity(JudgeVerdict.class);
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
        ConfidenceVerdict verdict = judgeChatClient.prompt()
                .system(confidencePrompt)
                .user("Вопрос: " + question + "\n\nОтвет: " + answer)
                .call()
                .entity(ConfidenceVerdict.class);
        if (verdict == null) {
            throw new IllegalStateException("LLM-судья вернул пустой вердикт уверенности");
        }
        log.debug("LLM-судья (confidence): score={}, reason={}", verdict.score(), verdict.reason());
        return verdict;
    }
}
