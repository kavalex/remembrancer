package kavalex.remembrancer.decision;

/**
 * Кандидат-тема для greeting-router (шаг 03-03, контракт {@code DecisionService.choose}).
 *
 * <p>Промежуточный тип между репозиторием тем ({@code TopicRepository}, 03-04) и
 * {@link DecisionService}: сервису нужны только {@code topicId} (для результата) и
 * {@code displayName} (как метка классификатора GLiNER2.5-Decide). {@code description} — описание
 * темы (доступно вызывающему коду/UI).
 *
 * @param topicId      идентификатор темы ({@code topics.topic_id})
 * @param displayName  отображаемое имя темы (метка для GLiNER)
 * @param description  описание темы (может быть {@code null})
 */
public record TopicCandidate(String topicId, String displayName, String description) {
}
