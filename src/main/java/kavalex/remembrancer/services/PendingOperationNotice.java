package kavalex.remembrancer.services;

import kavalex.remembrancer.storage.PendingOperationRow;

/**
 * Уведомление об отложенной операции для чата (шаг 06-05, FR-Q-10, WF-11 §2.3).
 *
 * <p>Сервис очереди не знает про i18n и UI: он публикует факт (постановка в очередь,
 * успешное выполнение, исчерпание попыток), а {@code PendingCommandHandler} превращает
 * его в текст на языке пользователя и показывает в чате на FX-потоке.
 *
 * @param kind  что произошло
 * @param id    идентификатор операции
 * @param type  машинное имя типа операции ({@code summarize}, ...)
 */
public record PendingOperationNotice(Kind kind, String id, String type) {

    /** Тип уведомления. */
    public enum Kind {
        /** Операция поставлена в очередь. */
        ENQUEUED,
        /** Операция выполнена и удалена из очереди. */
        COMPLETED,
        /** Операция исчерпала попытки или не может быть выполнена. */
        FAILED
    }

    public static PendingOperationNotice enqueued(PendingOperationRow row) {
        return new PendingOperationNotice(Kind.ENQUEUED, row.id(), row.type());
    }

    public static PendingOperationNotice completed(PendingOperationRow row) {
        return new PendingOperationNotice(Kind.COMPLETED, row.id(), row.type());
    }

    public static PendingOperationNotice failed(PendingOperationRow row) {
        return new PendingOperationNotice(Kind.FAILED, row.id(), row.type());
    }
}
