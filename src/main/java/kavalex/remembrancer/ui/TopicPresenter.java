package kavalex.remembrancer.ui;

import javafx.application.Platform;
import kavalex.remembrancer.services.TopicDecision;
import kavalex.remembrancer.services.TopicSummary;
import kavalex.remembrancer.services.TopicUiService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Применение решения greeting-router ({@link TopicDecision}) к UI (выделено из
 * {@code ChatController}, FX-10): привязка темы, показ выбора темы, обновление
 * заголовка и дерева тем.
 *
 * <p>Переводит контракт сервисного слоя ({@link kavalex.remembrancer.services.TopicChoice})
 * в UI-модель {@link TopicOption}; так {@code ui} не зависит от {@code decision}
 * (ENGINEERING §1).
 *
 * <p><b>Поток.</b> Все методы, читающие сервисы ({@link #applyTopicDecision},
 * {@link #showTopicHeader}), вызываются с фонового {@code chatExecutor} и сами
 * маршалят обновления UI через {@link Platform#runLater}. На FX-потоке ни одного
 * обращения к БД не остаётся (ENGINEERING §3.5); {@link #refreshTree()} безопасен
 * с любого потока, потому что {@code TopicTreeView.refresh()} асинхронен внутри.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TopicPresenter {

    private final ChatView chatView;
    private final TopicTreeView topicTreeView;
    private final TopicUiService topicUiService;

    /**
     * Применяет решение маршрутизатора: привязка темы и/или показ выбора темы.
     * Вызывается с фонового потока.
     */
    public void applyTopicDecision(TopicDecision decision) {
        switch (decision) {
            case TopicDecision.KeepExisting kept -> showTopicHeader(kept.topicId());
            case TopicDecision.NeedsSelection needs -> {
                List<TopicOption> options = needs.options().stream()
                        .map(choice -> new TopicOption(choice.topicId(), choice.displayName()))
                        .toList();
                Platform.runLater(() -> chatView.showTopicChoice(options));
            }
        }
    }

    /**
     * Обновляет заголовок темы по её идентификатору; {@code null} — «Без темы».
     * Вызывается с фонового потока: чтение имени темы уходит в БД вне FX-потока.
     */
    public void showTopicHeader(String topicId) {
        if (topicId == null) {
            Platform.runLater(() -> chatView.setTopicHeader(null));
            return;
        }
        String displayName = topicUiService.findById(topicId)
                .map(TopicSummary::displayName)
                .orElse(null);
        Platform.runLater(() -> chatView.setTopicHeader(displayName));
    }

    /** Перестраивает дерево тем; сбой обновления дерева не должен ломать сценарий. */
    public void refreshTree() {
        try {
            topicTreeView.refresh();
        } catch (RuntimeException ex) {
            log.warn("Не удалось обновить дерево тем: {}", ex.getMessage());
        }
    }
}
