package kavalex.remembrancer.storage;

import java.time.Instant;

/**
 * Строка таблицы {@code messages} (шаг 01-01, DATA_MODEL §3.1).
 *
 * @param id        автоинкрементный идентификатор
 * @param sessionId сессия-владелец
 * @param role      {@code user} или {@code assistant}
 * @param content   текст реплики
 * @param ts        момент записи (ISO-8601 UTC)
 */
public record MessageRow(
        long id,
        String sessionId,
        String role,
        String content,
        Instant ts
) {
}
