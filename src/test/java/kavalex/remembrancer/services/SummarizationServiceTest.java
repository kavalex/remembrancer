package kavalex.remembrancer.services;

import kavalex.remembrancer.properties.RemembrancerProperties;
import kavalex.remembrancer.storage.MessageRow;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.converter.BeanOutputConverter;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Юнит-тест {@link SummarizationService} без LLM (шаг 02-01 + аудит фазы 02).
 *
 * <p>Проверяет:
 * <ul>
 *     <li>формат JSON Schema от {@link BeanOutputConverter} содержит все поля;</li>
 *     <li>парсинг образца JSON: {@code open_questions → openQuestions},
 *         {@code null}-списки → {@code List.of()};</li>
 *     <li>{@link SummarizationService#renderTranscript(List)} даёт ожидаемый текст;</li>
 *     <li>бюджет транскрипта: поздние реплики приоритетны, notice при усечении;</li>
 *     <li>негативный путь {@code summarize()}: пустой ответ LLM → fail-fast.</li>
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

    @Test
    void renderTranscript_withinBudget_keptAllLinesNoNotice() {
        Instant ts = Instant.parse("2026-10-15T10:00:00Z");
        List<MessageRow> messages = List.of(
                new MessageRow(1, "s1", "user", "Привет", ts),
                new MessageRow(2, "s1", "assistant", "Ответ", ts));

        String transcript = SummarizationService.renderTranscript(
                messages, "Пользователь: Привет\nАссистент: Ответ\n".length());

        assertThat(transcript)
                .isEqualTo("Пользователь: Привет\nАссистент: Ответ\n")
                .doesNotContain(SummarizationService.TRUNCATION_NOTICE);
    }

    @Test
    void renderTranscript_earlyReplicasDroppedNoticeAdded() {
        Instant ts = Instant.parse("2026-10-15T10:00:00Z");
        List<MessageRow> messages = List.of(
                new MessageRow(1, "s1", "user", "Ранняя реплика", ts),
                new MessageRow(2, "s1", "user", "П2", ts),
                new MessageRow(3, "s1", "assistant", "А3", ts));

        String transcript = SummarizationService.renderTranscript(messages,
                "Пользователь: П2\nАссистент: А3\n".length());

        assertThat(transcript).isEqualTo(
                SummarizationService.TRUNCATION_NOTICE + "Пользователь: П2\nАссистент: А3\n");
        assertThat(transcript).doesNotContain("Ранняя реплика");
    }

    @Test
    void renderTranscript_singleOversizedReplicaTruncated() {
        Instant ts = Instant.parse("2026-10-15T10:00:00Z");
        String longContent = "X".repeat(100);
        List<MessageRow> messages = List.of(new MessageRow(1, "s1", "user", longContent, ts));

        String transcript = SummarizationService.renderTranscript(messages, 50);

        assertThat(transcript).hasSize(50);
        // Одиночная реплика длиннее бюджета — срезана с головы строки (роль сохранена).
        assertThat(transcript).startsWith("Пользователь: ");
    }

    @Test
    void renderTranscript_allReplicasFitBudgetExactly_noNotice() {
        Instant ts = Instant.parse("2026-10-15T10:00:00Z");
        List<MessageRow> messages = List.of(
                new MessageRow(1, "s1", "user", "Проверка", ts),
                new MessageRow(2, "s1", "assistant", "Готово", ts));

        String transcript = SummarizationService.renderTranscript(messages,
                "Пользователь: Проверка\nАссистент: Готово\n".length());

        assertThat(transcript).isEqualTo("Пользователь: Проверка\nАссистент: Готово\n");
        assertThat(transcript).doesNotContain(SummarizationService.TRUNCATION_NOTICE);
    }

    /** Негативный путь (FR-S-08, fail-fast): пустой ответ LLM → RuntimeException. */
    @Test
    void summarize_emptyLlmResponse_throwsRuntimeException() {
        ChatClient client = mockWithNullEntity();

        SummarizationService service = new SummarizationService(client, new RemembrancerProperties());
        Instant ts = Instant.parse("2026-10-15T10:00:00Z");
        List<MessageRow> messages = List.of(
                new MessageRow(1, "s1", "user", "Привет", ts),
                new MessageRow(2, "s1", "assistant", "Ответ", ts));

        assertThatThrownBy(() -> service.summarize(messages))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("Суммаризация");
    }

    @Test
    void summarize_emptyMessages_throwsIllegalArgumentException() {
        ChatClient client = mock(ChatClient.class);
        SummarizationService service = new SummarizationService(client, new RemembrancerProperties());

        assertThatThrownBy(() -> service.summarize(List.of()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static ChatClient mockWithNullEntity() {
        ChatClient client = mock(ChatClient.class);
        ChatClient.ChatClientRequestSpec spec = mock(ChatClient.ChatClientRequestSpec.class);
        ChatClient.CallResponseSpec call = mock(ChatClient.CallResponseSpec.class);
        when(client.prompt()).thenReturn(spec);
        when(spec.user(anyString())).thenReturn(spec);
        when(spec.call()).thenReturn(call);
        when(call.entity(SummaryContent.class)).thenReturn(null);
        return client;
    }
}
