package kavalex.remembrancer.decision;

/**
 * Одна опция выбора темы с вероятностью (шаг 03-03, FR-JEV-05).
 *
 * <p>Используется в {@link Choice}: {@link DecisionService#choose(String, java.util.List)} возвращает
 * список, отсортированный по убыванию вероятности. Пороги (0.7/0.4) применяет вызывающий код
 * (03-05, WF-6) — в сервисе их нет.
 *
 * @param topicId      идентификатор темы ({@code topics.topic_id})
 * @param probability  калиброванная вероятность выбора этой темы, {@code [0, 1]}
 */
public record ChoiceOption(String topicId, double probability) {
}
