package kavalex.remembrancer.services;

import java.util.Locale;

/**
 * Сущность, которую можно открыть в Markdown-редакторе (шаг 05-09, FR-EDIT-01).
 *
 * <p>Перечисление живёт в {@code services/}, а не в {@code storage/}: его используют
 * {@code ui} (команда {@code /edit <entity>}, заголовки диалога) и {@code services}
 * ({@link EditService}). ArchUnit запрещает {@code ui → storage}, а {@code storage}
 * не может зависеть от {@code services}. Прецедент — {@code services/CheckCategory}.
 */
public enum EditEntity {

    /** Душа: одиночная строка {@code id = 1}, правка увеличивает {@code version} (I-32). */
    SOUL,

    /** Профиль пользователя: одиночная строка {@code id = 1}, без версий. */
    PROFILE,

    /** Знание: {@code knowledge}, правка пересчитывает эмбеддинг, {@code review_after} не меняется. */
    KNOWLEDGE,

    /** Артефакт: {@code artifacts}, правка обновляет {@code updated} и эмбеддинг. */
    ARTIFACT,

    /** Саммари: L1/L2 меняют только содержимое, L3 ещё и ревизию с хешем. */
    SUMMARY;

    /**
     * Разбирает имя сущности из команды {@code /edit}.
     *
     * <p>Регистр не важен. {@code profile} и {@code user_profile} — синонимы {@link #PROFILE}
     * (второе имя взято из схемы БД, чтобы команда не расходилась с моделью данных).
     *
     * @throws IllegalArgumentException если имя неизвестно
     */
    public static EditEntity parse(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("Сущность редактора не указана");
        }
        String normalized = value.trim().toLowerCase(Locale.ROOT);
        return switch (normalized) {
            case "soul" -> SOUL;
            case "profile", "user_profile" -> PROFILE;
            case "knowledge" -> KNOWLEDGE;
            case "artifact" -> ARTIFACT;
            case "summary" -> SUMMARY;
            default -> throw new IllegalArgumentException("Неизвестная сущность редактора: " + value);
        };
    }
}
