package kavalex.remembrancer.ui;

import javafx.scene.control.ChoiceDialog;
import kavalex.remembrancer.services.TopicSummary;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Диалог выбора темы для перепривязки (саммари, артефакты).
 *
 * <p><b>Выбор несёт идентификатор темы, а не её имя</b> (аудит 2026-11-20). Раньше
 * диалог строился по отображаемым именам, а тема восстанавливалась по индексу
 * в списке: при двух темах с одинаковым именем (уникальности {@code display_name}
 * в схеме нет) выбиралась первая — саммари или артефакт молча привязывались к другой
 * теме. Теперь элемент списка содержит {@code topicId}, и при совпадении имён в
 * подпись добавляется идентификатор, чтобы темы можно было различить.
 */
final class TopicChoiceDialog {

    private TopicChoiceDialog() {
    }

    /**
     * Показывает диалог выбора темы.
     *
     * @param title       заголовок окна
     * @param contentText подпись над списком
     * @param noneLabel   пункт «без темы»
     * @param topics      доступные темы
     * @return результат выбора
     */
    static Selection show(String title, String contentText, String noneLabel,
                          List<TopicSummary> topics) {
        List<Item> items = new ArrayList<>();
        items.add(new Item(noneLabel, null));

        boolean sameNames = topics.stream()
                .map(TopicSummary::displayName)
                .distinct()
                .count() < topics.size();
        for (TopicSummary topic : topics) {
            String label = sameNames
                    ? topic.displayName() + " (" + topic.topicId() + ")"
                    : topic.displayName();
            items.add(new Item(label, topic.topicId()));
        }

        ChoiceDialog<Item> dialog = new ChoiceDialog<>(items.get(0), items);
        dialog.setTitle(title);
        dialog.setHeaderText(null);
        dialog.setContentText(contentText);
        Optional<Item> choice = dialog.showAndWait();
        if (choice.isEmpty()) {
            return Selection.cancel();
        }
        return Selection.of(choice.get().topicId());
    }

    /**
     * Итог выбора темы.
     *
     * @param cancelled диалог закрыт без выбора
     * @param topicId   выбранная тема; {@code null} — «без темы»
     */
    record Selection(boolean cancelled, String topicId) {

        static Selection cancel() {
            return new Selection(true, null);
        }

        static Selection of(String topicId) {
            return new Selection(false, topicId);
        }
    }

    /** Пункт списка: подпись и идентификатор темы ({@code null} — «без темы»). */
    private record Item(String label, String topicId) {

        @Override
        public String toString() {
            return label;
        }
    }
}
