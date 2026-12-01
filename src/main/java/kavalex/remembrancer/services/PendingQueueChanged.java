package kavalex.remembrancer.services;

/**
 * Событие «состав очереди изменился» (шаг 06-03).
 *
 * <p>Публикуется {@link PendingOperationsService} при постановке операции, её выполнении,
 * ручном повторе и отмене. Подписчики — UI: статус-бар показывает счётчик очереди
 * (шаг 06-05).
 *
 * @param activeCount число активных операций ({@code pending} + {@code running})
 */
public record PendingQueueChanged(int activeCount) {
}
