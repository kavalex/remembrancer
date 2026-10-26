package kavalex.remembrancer.ui;

import kavalex.remembrancer.services.SessionService;
import kavalex.remembrancer.services.TopicDecision;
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
 * (ENGINEERING §1). Все обновления JavaFX — на FX-потоке (вызывается из
 * {@code Platform.runLater}).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TopicPresenter {

    private final ChatView chatView;
    private final TopicTreeView topicTreeView;
    private final TopicUiService topicUiService;
    private final SessionService sessionService;

    /** Применяет решение маршрутизатора: привязка темы и/или показ выбора темы. */
    public void applyTopicDecision(String sessionId, TopicDecision decision) {
        switch (decision) {
            case TopicDecision.KeepExisting ignored -> showTopicHeader(sessionService.currentTopicId());
            case TopicDecision.AutoAssign auto -> {
                sessionService.assignTopic(sessionId, auto.topicId());
                chatView.hideTopicChoice();
                chatView.setTopicHeader(auto.displayName());
                refreshTree();
            }
            case TopicDecision.NeedsSelection needs -> {
                List<TopicOption> options = needs.options().stream()
                        .map(choice -> new TopicOption(choice.topicId(), choice.displayName()))
                        .toList();
                chatView.showTopicChoice(options);
            }
        }
    }

    /** Обновляет заголовок темы по её идентификатору; {@code null} — «Без темы». */
    public void showTopicHeader(String topicId) {
        if (topicId != null) {
            topicUiService.findById(topicId)
                    .ifPresent(row -> chatView.setTopicHeader(row.displayName()));
        } else {
            chatView.setTopicHeader(null);
        }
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
