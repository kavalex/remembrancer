package kavalex.remembrancer.services;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * Результат суммаризации сессии (шаг 02-01, FR-S-07).
 *
 * <p>Используется как structured output Spring AI через {@code BeanOutputConverter}
 * (шаг 02-01). Поля {@code facts}, {@code decisions}, {@code open_questions} —
 * могут быть пустыми списками, если соответствующий раздел отсутствует.
 *
 * @param summary       краткое изложение сессии (1 абзац)
 * @param facts          запомненные факты
 * @param decisions     принятые решения
 * @param openQuestions открытые вопросы
 */
public record SummaryContent(
        @JsonProperty("summary") String summary,
        @JsonProperty("facts") List<String> facts,
        @JsonProperty("decisions") List<String> decisions,
        @JsonProperty("open_questions") List<String> openQuestions
) {
    public SummaryContent {
        facts = facts != null ? facts : List.of();
        decisions = decisions != null ? decisions : List.of();
        openQuestions = openQuestions != null ? openQuestions : List.of();
    }
}
