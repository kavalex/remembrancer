package kavalex.remembrancer.services;

import kavalex.remembrancer.storage.PendingOperationRow;

import java.time.Instant;

/**
 * Уведомление об отложенной операции для чата (шаг 06-05, FR-Q-10, WF-11 §2.3).
 *
 * <p>Сервис очереди не знает про i18n и UI: он публикует факт (постановка в очередь,
 * успешное выполнение, исчерпание попыток), а {@code PendingCommandHandler} превращает
 * его в текст на языке пользователя и показывает в чате на FX-потоке.
 *
 * @param kind       что произошло
 * @param id         идентификатор операции
 * @param type       машинное имя типа операции ({@code summarize}, ...)
 * @param occurredAt момент события из {@link java.time.Clock} приложения — фиксируется
 *                   в момент публикации, чтобы handler не зависел от текущего времени
 */
public record PendingOperationNotice(Kind kind, String id, String type, Instant occurredAt) {

    /** Тип уведомления. */
    public enum Kind {
        /** Операция поставлена в очередь. */
        ENQUEUED,
        /** Операция выполнена и удалена из очереди. */
        COMPLETED,
        /** Операция исчерпала попытки или не может быть выполнена. */
        FAILED
    }

    public static PendingOperationNotice enqueued(PendingOperationRow row, Instant occurredAt) {
        return new PendingOperationNotice(Kind.ENQUEUED, row.id(), row.type(), occurredAt);
    }

    public static PendingOperationNotice completed(PendingOperationRow row, Instant occurredAt) {
        return new PendingOperationNotice(Kind.COMPLETED, row.id(), row.type(), occurredAt);
    }

    public static PendingOperationNotice failed(PendingOperationRow row, Instant occurredAt) {
        return new PendingOperationNotice(Kind.FAILED, row.id(), row.type(), occurredAt);
    }
}
