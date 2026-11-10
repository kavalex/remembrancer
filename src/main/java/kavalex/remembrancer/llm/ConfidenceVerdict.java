package kavalex.remembrancer.llm;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Оценка надёжности ответа ассистента от LLM-судьи (WF-21 точка №10, FR-JEV-07).
 *
 * <p>Structured output для {@code judgeAnswerChatClient}: {@code BeanOutputConverter}
 * разбирает ответ модели в этот record ({@code .entity(ConfidenceVerdict.class)}).
 *
 * <p>Живёт в {@code llm}, а не в {@code services}: тип возвращает {@link JudgeService},
 * а слой {@code llm} не может зависеть от {@code services} (ENGINEERING §1). Вендорных
 * типов в записи нет, поэтому {@code services} использует её свободно.
 *
 * @param score   уверенность в ответе, {@code [0, 1]}; значение вне диапазона
 *                нормализуется в конструкторе
 * @param reason  краткое обоснование (для лога; в UI не показывается)
 */
public record ConfidenceVerdict(
        @JsonProperty("score") double score,
        @JsonProperty("reason") String reason
) {

    public ConfidenceVerdict {
        score = Math.max(0.0, Math.min(1.0, score));
    }
}
