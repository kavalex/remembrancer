package kavalex.remembrancer.services;

import java.util.Objects;

/**
 * Кандидат темы для ручного выбора (шаг 03-05/03-07, WF-6, FR-D-06).
 *
 * <p>Несёт {@code display_name}, чтобы UI строил кнопки без повторного обращения к
 * хранилищу.
 *
 * @param topicId     идентификатор темы
 * @param displayName отображаемое имя темы
 */
public record TopicChoice(String topicId, String displayName) {

    public TopicChoice {
        Objects.requireNonNull(topicId, "topicId");
    }
}
