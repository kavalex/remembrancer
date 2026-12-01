package kavalex.remembrancer.services;

/**
 * Событие «шаг обработки изменился» (шаг 06-06).
 *
 * <p>Публикуется при переводе записи {@code processing} в новый шаг и при снятии
 * признака активности. Подписчик — {@code OverlayBlocker}: он включает и выключает
 * блокировку интерфейса по шагу (I-23).
 *
 * @param step текущий шаг; {@code null} — обработка не идёт
 */
public record ProcessingStepChanged(String step) {

    /**
     * Событие снятия активности: {@code step == null}.
     */
    public static ProcessingStepChanged idle() {
        return new ProcessingStepChanged(null);
    }
}
