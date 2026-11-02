package kavalex.remembrancer.services;

import java.util.List;

/**
 * Результат маршрутизации первого сообщения к теме (шаг 03-05, WF-6, FR-D-06).
 *
 * <p>Запечатанный интерфейс: исходов ровно два, добавление нового потребует правки
 * всех веток {@code switch}. UI (03-07) строит кнопки по этим вариантам, но
 * интерпретирует их в {@code ui/} — слой не форматирует строки (ENGINEERING §1).
 */
public sealed interface TopicDecision {

    /**
     * У сессии уже есть тема — маршрутизация не выполнялась.
     *
     * @param topicId текущая тема сессии
     */
    record KeepExisting(String topicId) implements TopicDecision {
    }

    /**
     * Тема не задана — пользователь выбирает её вручную (кнопки, 03-07).
     *
     * <p>{@code options} — активные темы в порядке из хранилища. Спец-опции
     * «Создать новую» и «Без темы» — действия UI (03-07), здесь они не кодируются.
     *
     * <p>Этот вариант <b>не блокирует</b> продолжение диалога: сообщение уходит в LLM
     * независимо от выбора темы (WF-6, дизайн-примечание шага 03-05 §3).
     *
     * @param options активные темы; пустой список — тем нет вовсе
     */
    record NeedsSelection(List<TopicChoice> options) implements TopicDecision {

        public NeedsSelection {
            options = List.copyOf(options);
        }
    }
}
