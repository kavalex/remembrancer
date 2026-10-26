package kavalex.remembrancer.services;

import java.util.Objects;

/**
 * UI-модель кандидата темы для ручного выбора (шаг 03-05/03-07, FX-02, WF-6, FR-D-06).
 *
 * <p>Не экспонирует {@code decision.ChoiceOption}: слой {@code ui} не видит {@code decision}
 * (ENGINEERING §1). Несёт {@code display_name}, чтобы UI строил кнопки без повторного
 * обращения к хранилищу.
 *
 * @param topicId     идентификатор темы
 * @param displayName отображаемое имя темы
 * @param probability вероятность кандидата (для отображения/лога)
 */
public record TopicChoice(String topicId, String displayName, double probability) {

    public TopicChoice {
        Objects.requireNonNull(topicId, "topicId");
    }
}
