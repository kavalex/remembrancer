package kavalex.remembrancer.services;

import java.time.Instant;

/**
 * Краткое представление саммари (шаг 02-05, FR-M-02).
 *
 * <p>Используется для плоского списка: {@code created} (UTC) и производный
 * {@code snippet}, который вычисляется из {@code content} через
 * {@link SummarySnippets#snippet(String)}. {@code snippet} <b>не хранится</b> в БД —
 * пересчитывается при чтении.
 *
 * @param summaryId идентификатор саммари (16 hex)
 * @param created   момент создания (UTC)
 * @param snippet   краткий фрагмент содержимого (≤ 200 символов)
 */
public record SummaryRef(
        String summaryId,
        Instant created,
        String snippet
) {
}
