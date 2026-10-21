package kavalex.remembrancer.core;

import java.util.List;

/**
 * Результат маршрутизации первого сообщения к теме (шаг 03-05, WF-6, FR-D-06).
 *
 * <p>Запечатанный интерфейс: возможных исходов ровно три, добавление нового потребует
 * правки всех веток {@code switch}. UI (03-07) строит кнопки по этим вариантам, но
 * интерпретирует их в {@code ui/}, а не здесь — слой не форматирует строки (ENGINEERING §1).
 *
 * <p>Пороги 0.7/0.4 применяет {@link TopicRouter}; в самих вариантах порогов нет.
 */
public sealed interface TopicDecision {

    /**
     * У сессии уже есть тема — маршрутизация не выполнялась, инференс не запускался.
     *
     * @param topicId текущая тема сессии
     */
    record KeepExisting(String topicId) implements TopicDecision {
    }

    /**
     * Уверенность выше порога авто-выбора — тема определена однозначно.
     *
     * @param topicId    выбранная тема
     * @param probability вероятность лучшего кандидата (для лога и заголовка, 03-07)
     */
    record AutoAssign(String topicId, double probability) implements TopicDecision {
    }

    /**
     * Уверенности не хватило — пользователь выбирает тему вручную (кнопки, 03-07).
     *
     * <p>{@code options} — упорядоченный по убыванию список кандидатов для показа:
     * топ-3 при вероятности не ниже порога списка, иначе все темы. Спец-опции
     * «Создать новую» и «Без темы» — действия UI (03-07), здесь они не кодируются.
     *
     * <p>Этот вариант <b>не блокирует</b> продолжение диалога: сообщение уходит в LLM
     * независимо от выбора темы (WF-6, дизайн-примечание шага 03-05 §3).
     *
     * @param options кандидаты, отсортированные по убыванию вероятности
     */
    record NeedsSelection(List<ChoiceOption> options) implements TopicDecision {

        public NeedsSelection {
            options = List.copyOf(options);
        }
    }
}