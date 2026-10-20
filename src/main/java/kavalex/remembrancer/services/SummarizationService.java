package kavalex.remembrancer.services;

import kavalex.remembrancer.properties.RemembrancerProperties;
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
 * <p>Транскрипт обрезается по бюджету символов
 * ({@code remembrancer.tasks.summarize.transcript-max-chars}, шаг 02-01/аудит фазы 02):
 * при превышении берутся самые поздние реплики; сброс ранних реплик помечается
 * префиксом. Префикс — часть промпта для LLM (промпт-слой русскоязычный,
 * {@code workspace/prompts/summarize.md}) — к UI-i18n отношения не имеет.
 *
 * <p>Сервис не обращается к БД — только вызывает LLM. Запись результата — в
 * {@code 02-02} ({@code SummaryService}).
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class SummarizationService {

    static final String TRUNCATION_NOTICE = "(Ранние реплики опущены.)\n";

    @Qualifier("summarizeChatClient")
    private final ChatClient summarizeChatClient;
    private final RemembrancerProperties properties;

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

        String transcript = renderTranscript(messages,
                properties.getTasks().getSummarize().getTranscriptMaxChars());
        log.info("Запрос суммаризации (реплик={}, длина транскрипта={})",
                messages.size(), transcript.length());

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
     * Рендерит транскрипт сессии без бюджета (для тестов; {@code maxChars = Integer.MAX_VALUE}).
     *
     * @param messages реплики сессии
     * @return текстовый транскрипт
     */
    public static String renderTranscript(List<MessageRow> messages) {
        return renderTranscript(messages, Integer.MAX_VALUE);
    }

    /**
     * Рендерит транскрипт сессии для отправки в LLM с бюджетом символов.
     * При превышении бюджета берутся самые поздние реплики (recent-first);
     * обрезанная строка начинается с {@link #TRUNCATION_NOTICE}; реплика,
     * не помещающаяся в бюджет целиком, обрезается.
     *
     * @param messages реплики сессии
     * @param maxChars максимальная длина транскрипта в символах
     * @return текстовый транскрипт (не длиннее {@code maxChars})
     */
    public static String renderTranscript(List<MessageRow> messages, int maxChars) {
        // Собираем с конца, пока бюджет позволяет; финальные реплики приоритетны.
        StringBuilder taken = new StringBuilder();
        int used = 0;
        int firstKept = messages.size();
        for (int i = messages.size() - 1; i >= 0; i--) {
            MessageRow msg = messages.get(i);
            String line = toLine(msg);
            if (used == 0 && line.length() > maxChars) {
                // Одиночная реплика длиннее всего бюджета — срезаем хвостом.
                taken.insert(0, line.substring(0, maxChars));
                used = maxChars;
                firstKept = i;
                break;
            }
            if (used + line.length() > maxChars) {
                break;
            }
            taken.insert(0, line);
            used += line.length();
            firstKept = i;
        }
        if (firstKept == 0) {
            return taken.toString();
        }
        return TRUNCATION_NOTICE + taken;
    }

    private static String toLine(MessageRow msg) {
        String role = "user".equals(msg.role()) ? "Пользователь" : "Ассистент";
        return role + ": " + msg.content() + "\n";
    }
}
