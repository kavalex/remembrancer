package kavalex.remembrancer.ui;

/**
 * UI-модель кандидата темы для ручного выбора (шаг 03-05/03-07, FX-02).
 *
 * @param topicId     идентификатор темы
 * @param displayName отображаемое имя темы
 */
public record TopicOption(String topicId, String displayName) {
}
