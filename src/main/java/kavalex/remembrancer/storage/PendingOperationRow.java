package kavalex.remembrancer.storage;

import java.time.Instant;

/**
 * Строка очереди отложенных операций {@code pending_operations} (шаг 06-03, DATA_MODEL §3.14).
 *
 * @param id          идентификатор операции ({@code po-<16 hex>})
 * @param type        тип операции ({@code summarize}, {@code reflect}, {@code l3}, ...)
 * @param sessionId   сессия-владелец (может быть {@code null})
 * @param payload     полезная нагрузка (JSON-строка; может быть {@code null})
 * @param createdAt   момент постановки в очередь
 * @param attempts    число запланированных попыток, начиная с 1 (I-25); диапазон 1..4 (I-4)
 * @param lastAttempt момент последней попытки (может быть {@code null})
 * @param lastError   текст последней ошибки (может быть {@code null})
 * @param nextRetry   момент следующей допустимой попытки (может быть {@code null})
 * @param status      статус: {@code pending}, {@code running}, {@code failed}, {@code cancelled}
 */
public record PendingOperationRow(
        String id,
        String type,
        String sessionId,
        String payload,
        Instant createdAt,
        int attempts,
        Instant lastAttempt,
        String lastError,
        Instant nextRetry,
        String status
) {
}
