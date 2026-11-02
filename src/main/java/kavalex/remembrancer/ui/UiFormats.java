package kavalex.remembrancer.ui;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/**
 * Общие форматтеры дат для JavaFX-представлений.
 *
 * <p>Даты в UI показываются в локальной зоне пользователя и в фиксированном формате
 * {@code yyyy-MM-dd HH:mm}. Форматтер создаётся один раз: {@link DateTimeFormatter}
 * неизменяем и потокобезопасен, поэтому пересоздавать его на каждый вызов незачем.
 */
final class UiFormats {

    /** Формат «дата и время» для списков и истории (локальная зона). */
    static final DateTimeFormatter LIST_DATE =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ROOT);

    private UiFormats() {
    }

    /**
     * Форматирует момент в локальной зоне пользователя.
     */
    static String formatDateTime(Instant instant) {
        return LIST_DATE.format(LocalDateTime.ofInstant(instant, ZoneId.systemDefault()));
    }
}
