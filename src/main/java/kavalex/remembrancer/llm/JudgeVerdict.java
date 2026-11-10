package kavalex.remembrancer.llm;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Вердикт LLM-судьи по пользовательскому вводу (WF-21 точка №9, FR-D-13).
 *
 * <p>Structured output для {@code judgeInputChatClient}: {@code BeanOutputConverter}
 * разбирает ответ модели в этот record ({@code .entity(JudgeVerdict.class)}), поэтому
 * JSON-схема в промпте не дублируется — её подставляет конвертер.
 *
 * @param allowed запрос допустим
 * @param reason  краткое обоснование (для лога; в UI не показывается)
 */
public record JudgeVerdict(
        @JsonProperty("allowed") boolean allowed,
        @JsonProperty("reason") String reason
) {
}
