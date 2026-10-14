package kavalex.remembrancer.storage;

import java.time.Instant;

/**
 * Строка таблицы {@code sessions} (шаг 01-01, DATA_MODEL §3.2).
 *
 * <p>Неизменяемый снимок. Активная сессия — {@code endedAt == null && endReason == null}
 * (D-SESSION-ACTIVE-NULLABLE, I-1, I-2); согласованность пары гарантируется
 * {@code CHECK}-констрейнтом схемы.
 *
 * @param sessionId    идентификатор сессии, {@code session-<hex>}
 * @param startedAt    момент начала (ISO-8601 UTC)
 * @param endedAt      момент завершения или {@code null}, если сессия активна
 * @param topicId      тема или {@code null} (темы — Phase 3)
 * @param model        имя модели диалога
 * @param messageCount число записанных реплик
 * @param endReason    причина завершения ({@code user_command|timeout|crash|shutdown}) или {@code null}
 * @param archivePath  путь к ZIP-архиву или {@code null} до завершения
 * @param processed    признак обработки (суммаризация — Phase 2)
 */
public record SessionRow(
        String sessionId,
        Instant startedAt,
        Instant endedAt,
        String topicId,
        String model,
        int messageCount,
        String endReason,
        String archivePath,
        boolean processed
) {
}
