package kavalex.remembrancer.services;

import java.time.Instant;

/**
 * Полное представление саммари (шаг 02-05, FR-M-03).
 *
 * <p>Возвращается по запросу пользователя: содержит метаданные и Markdown-содержимое
 * для отображения в read-only {@code TextArea}.
 *
 * @param summaryId идентификатор саммари (16 hex)
 * @param created   момент создания (UTC)
 * @param level     {@code L1 | L2 | L3}
 * @param status    {@code saved | on_clarification}
 * @param revision  номер ревизии (≥ 1)
 * @param content   Markdown-содержимое (для L3 содержит противоречия/supersedes)
 */
public record SummaryDetail(
        String summaryId,
        Instant created,
        String level,
        String status,
        int revision,
        String content
) {
}
