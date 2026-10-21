package kavalex.remembrancer.storage;

import java.time.Instant;

/**
 * Строка таблицы {@code topics} (шаг 03-04, DATA_MODEL §3.1).
 *
 * <p>Колонка {@code embedding} намеренно не представлена в record: это кэш эмбеддинга темы
 * для retrieval (заполняется в Phase 4), а не доменное поле темы. Чтение и запись кэша идут
 * отдельными методами репозитория.
 *
 * @param topicId     идентификатор темы (kebab-case, PK)
 * @param displayName отображаемое имя (уникальность не гарантируется схемой)
 * @param description описание темы (может быть {@code null})
 * @param created     момент создания (ISO-8601 UTC)
 * @param status      {@code active | archived}
 */
public record TopicRow(
        String topicId,
        String displayName,
        String description,
        Instant created,
        String status
) {

    /** Статус активной темы — участвует в {@code findActive} и seeding. */
    public static final String STATUS_ACTIVE = "active";

    /** Статус архивной темы — скрыта из {@code findActive}, история сохраняется. */
    public static final String STATUS_ARCHIVED = "archived";

    /**
     * Создаёт активную тему с текущим временем — используется seeding'ом дефолтных тем.
     */
    public static TopicRow active(String topicId, String displayName, String description) {
        return new TopicRow(topicId, displayName, description, Instant.now(), STATUS_ACTIVE);
    }
}