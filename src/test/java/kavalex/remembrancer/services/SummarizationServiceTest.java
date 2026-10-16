package kavalex.remembrancer.services;

import kavalex.remembrancer.storage.MessageRow;
import org.junit.jupiter.api.Test;
import org.springframework.ai.converter.BeanOutputConverter;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Юнит-тест {@link SummarizationService} без LLM (шаг 02-01).
 *
 * <p>Проверяет:
 * <ul>
 *     <li>формат JSON Schema от {@link BeanOutputConverter} содержит все поля;</li>
 *     <li>парсинг образца JSON: {@code open_questions → openQuestions},
 *         {@code null}-списки → {@code List.of()};</li>
 *     <li>{@link SummarizationService#renderTranscript(List)} даёт ожидаемый текст.</li>
 * </ul>
 */
class SummarizationServiceTest {

    @Test
    void beanOutputConverterFormat_containsAllFields() {
        BeanOutputConverter<SummaryContent> converter = new BeanOutputConverter<>(SummaryContent.class);

        String format = converter.getFormat();

        assertThat(format).contains("summary", "facts", "decisions", "open_questions");
    }

    @Test
    void parseSampleJson_mapsOpenQuestionsAndNormalizesNullLists() {
        BeanOutputConverter<SummaryContent> converter = new BeanOutputConverter<>(SummaryContent.class);

        String json = """
                {
                  "summary": "Обсуждение архитектуры БД",
                  "facts": ["SQLite как основное хранилище"],
                  "decisions": null,
                  "open_questions": ["Какую модель эмбеддингов выбрать?"]
                }
                """;

        SummaryContent result = converter.convert(json);

        assertThat(result.summary()).isEqualTo("Обсуждение архитектуры БД");
        assertThat(result.facts()).containsExactly("SQLite как основное хранилище");
        assertThat(result.decisions()).isEmpty();
        assertThat(result.openQuestions()).containsExactly("Какую модель эмбеддингов выбрать?");
    }

    @Test
    void parseSampleJson_allNullLists_normalizeToEmptyLists() {
        BeanOutputConverter<SummaryContent> converter = new BeanOutputConverter<>(SummaryContent.class);

        String json = """
                {
                  "summary": "Короткий диалог",
                  "facts": null,
                  "decisions": null,
                  "open_questions": null
                }
                """;

        SummaryContent result = converter.convert(json);

        assertThat(result.summary()).isEqualTo("Короткий диалог");
        assertThat(result.facts()).isEmpty();
        assertThat(result.decisions()).isEmpty();
        assertThat(result.openQuestions()).isEmpty();
    }

    @Test
    void renderTranscript_producesExpectedText() {
        Instant ts = Instant.parse("2026-10-15T10:00:00Z");
        List<MessageRow> messages = List.of(
                new MessageRow(1, "s1", "user", "Привет, как дела?", ts),
                new MessageRow(2, "s1", "assistant", "Всё хорошо, спасибо!", ts.plusSeconds(5))
        );

        String transcript = SummarizationService.renderTranscript(messages);

        assertThat(transcript).isEqualTo(
                "Пользователь: Привет, как дела?\nАссистент: Всё хорошо, спасибо!\n");
    }
}
