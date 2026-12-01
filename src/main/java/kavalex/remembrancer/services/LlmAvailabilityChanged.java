package kavalex.remembrancer.services;

/**
 * Событие «доступность LLM изменилась» (шаг 06-04).
 *
 * <p>Публикуется {@link ResourceMonitor} при каждом переходе доступности: недоступна →
 * доступна и обратно. Подписчики: статус-бар (показывает состояние) и планировщик
 * очереди (retry по событию — как только LLM вернулась, отложенные операции
 * повторяются, не дожидаясь следующего тика).
 *
 * @param available {@code true}, если LLM отвечает
 */
public record LlmAvailabilityChanged(boolean available) {
}
