package kavalex.remembrancer.services;

import kavalex.remembrancer.storage.MessageRow;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * Суммаризация завершённой сессии через LLM (шаг 02-01, FR-S-07).
 *
 * <p>Использует {@code summarizeChatClient} (без {@code @Tool}, D-D4) и
 * structured output через {@code BeanOutputConverter} ({@code .entity(SummaryContent.class)}).
 *
 * <p>Сервис не обращается к БД — только вызывает LLM. Запись результата — в
 * {@code 02-02} ({@code SummaryService}).
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class SummarizationService {

    @Qualifier("summarizeChatClient")
    private final ChatClient summarizeChatClient;

    /**
     * Суммаризирует транскрипт сессии.
     *
     * @param messages реплики сессии в порядке записи
     * @return типизированный результат суммаризации
     * @throws IllegalArgumentException если список пуст
     * @throws RuntimeException           если LLM вернул пустой summary или произошла ошибка
     */
    public SummaryContent summarize(List<MessageRow> messages) {
        if (messages.isEmpty()) {
            throw new IllegalArgumentException("Нельзя суммаризировать пустой транскрипт");
        }

        String transcript = renderTranscript(messages);
        log.info("Запрос суммаризации (реплик={})", messages.size());

        SummaryContent result = summarizeChatClient.prompt()
                .user(transcript)
                .call()
                .entity(SummaryContent.class);

        if (result == null || result.summary() == null || result.summary().isEmpty()) {
            log.error("LLM вернул пустой summary (реплик={})", messages.size());
            throw new RuntimeException("Суммаризация не вернула результат (summary пуст)");
        }

        log.info("Суммаризация завершена (фактов={}, решений={}, вопросов={})",
                result.facts().size(), result.decisions().size(), result.openQuestions().size());
        return result;
    }

    /**
     * Рендерит транскрипт сессии для отправки в LLM.
     *
     * @param messages реплики сессии
     * @return текстовый транскрипт
     */
    public static String renderTranscript(List<MessageRow> messages) {
        StringBuilder sb = new StringBuilder();
        for (MessageRow msg : messages) {
            String role = "user".equals(msg.role()) ? "Пользователь" : "Ассистент";
            sb.append(role).append(": ").append(msg.content()).append("\n");
        }
        return sb.toString();
    }
}
