package kavalex.remembrancer.storage;

import java.time.Instant;

/**
 * Строка таблицы {@code summaries} (шаг 02-02, DATA_MODEL §3.3).
 *
 * @param summaryId       16 hex, PRIMARY KEY
 * @param sessionId       сессия-владелец или {@code null} для L3
 * @param topicId        тема или {@code null} (темы — Phase 3)
 * @param level           {@code L1 | L2 | L3}
 * @param status          {@code saved | on_clarification}
 * @param revision        номер ревизии (≥ 1, I-6)
 * @param contentHash     SHA-256 содержимого
 * @param created         момент создания (ISO-8601 UTC)
 * @param model           модель суммаризации
 * @param content         Markdown
 * @param contradicts     JSON-массив ID
 * @param supersedes       JSON-массив ID
 * @param supersededBy   ID или {@code null}
 * @param sourceArchives  JSON-массив ID сессий
 * @param sourceSummaries JSON-массив ID
 * @param tags            JSON-массив строк
 */
public record SummaryRow(
        String summaryId,
        String sessionId,
        String topicId,
        String level,
        String status,
        int revision,
        String contentHash,
        Instant created,
        String model,
        String content,
        String contradicts,
        String supersedes,
        String supersededBy,
        String sourceArchives,
        String sourceSummaries,
        String tags
) {
}
