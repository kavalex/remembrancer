package kavalex.remembrancer.ui;

import javafx.application.Platform;
import kavalex.remembrancer.i18n.I18n;
import kavalex.remembrancer.services.EditEntity;
import kavalex.remembrancer.services.ReindexService;
import kavalex.remembrancer.services.SearchService;
import kavalex.remembrancer.services.SearchService.SearchHit;
import kavalex.remembrancer.services.SessionService;
import kavalex.remembrancer.services.TopicUiService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Разбор и исполнение команд чата (шаг 03-08, выделено из {@code ChatController}, FX-10;
 * {@code /search} — шаг 04-05; {@code /reindex} — шаг 04-06): {@code /end},
 * {@code /topic <id>}, {@code /topic}, {@code /topics}, {@code /new},
 * {@code /search <query>}, {@code /reindex}, а также реакция на неизвестную команду.
 *
 * <p>Команда {@code /knowledge} с подкомандами ({@code add}, {@code self}, {@code tools},
 * {@code stale}, {@code open}, {@code verify}, {@code postpone}, {@code refresh}, {@code from})
 * делегируется {@link KnowledgeCommandHandler} (шаг 05-06, FR-K-09..FR-K-16).
 *
 * <p>Команда {@code /edit <entity> <id>} открывает Markdown-редактор (шаг 05-09,
 * FR-EDIT-01); для души и профиля идентификатор не нужен — это одиночные строки.
 *
 * <p>Команды <b>не</b> персистятся (I-22): ни реплика пользователя, ни ответ ассистента
 * для строки-команды не записываются. Неизвестная команда — ошибка ввода пользователя,
 * отображается через {@link ChatView#showError(String)} (не ERROR в лог).
 *
 * <p>Завершение сессии ({@code /end}, {@code /new}) делегируется
 * {@link SessionLifecycleCoordinator}; обновление дерева тем — {@link TopicPresenter}.
 * Все обращения к сервисам идут на {@code chatExecutor}, обновления JavaFX — через
 * {@link Platform#runLater(Runnable)}.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ChatCommandHandler {

    private static final String END_COMMAND = "/end";
    private static final String TOPIC_COMMAND = "/topic";
    private static final String TOPICS_COMMAND = "/topics";
    private static final String NEW_COMMAND = "/new";
    private static final String SEARCH_COMMAND = "/search";
    private static final String REINDEX_COMMAND = "/reindex";
    private static final String KNOWLEDGE_COMMAND = "/knowledge";
    private static final String EDIT_COMMAND = "/edit";

    /** Сколько результатов выводит команда {@code /search}. */
    private static final int SEARCH_LIMIT = 10;


    private final SessionService sessionService;
    private final SearchService searchService;
    private final ReindexService reindexService;
    private final TopicUiService topicUiService;
    private final SessionLifecycleCoordinator sessionLifecycle;
    private final TopicPresenter topicPresenter;
    private final ChatView chatView;
    private final I18n i18n;
    private final KnowledgeCommandHandler knowledgeCommandHandler;
    private final EditCoordinator editCoordinator;

    @Qualifier("chatExecutor")
    private final TaskExecutor executor;

    /**
     * Разбирает и исполняет команду, если реплика начинается с {@code /}.
     *
     * @return {@code true}, если реплика распознана как команда (её не нужно персистить
     * и отправлять в LLM); {@code false} — обычное сообщение
     */
    public boolean handleCommand(String text) {
        if (text == null) {
            return false;
        }
        String trimmed = text.trim();
        if (trimmed.isEmpty() || !trimmed.startsWith("/")) {
            return false;
        }
        if (END_COMMAND.equals(trimmed)) {
            sessionLifecycle.requestSessionEnd("user_command");
            return true;
        }
        String[] parts = trimmed.split("\\s+");
        String cmd = parts[0];
        if (TOPIC_COMMAND.equals(cmd)) {
            handleTopicCommand(parts);
            return true;
        }
        if (TOPICS_COMMAND.equals(cmd)) {
            handleTopicsCommand();
            return true;
        }
        if (SEARCH_COMMAND.equals(cmd)) {
            handleSearchCommand(trimmed.substring(SEARCH_COMMAND.length()).trim());
            return true;
        }
        if (REINDEX_COMMAND.equals(cmd)) {
            handleReindexCommand();
            return true;
        }
        if (KNOWLEDGE_COMMAND.equals(cmd)) {
            return knowledgeCommandHandler.handle(parts);
        }
        if (EDIT_COMMAND.equals(cmd)) {
            handleEditCommand(parts);
            return true;
        }
        if (NEW_COMMAND.equals(cmd)) {
            chatView.setTopicHeader(null);
            chatView.hideTopicChoice();
            sessionLifecycle.requestSessionEnd("user_command");
            return true;
        }
        chatView.showError(i18n.get("command.unknown", cmd));
        return true;
    }

    /**
     * {@code /edit <entity> [id]} — открыть сущность в Markdown-редакторе (шаг 05-09).
     *
     * <p>Душа и профиль — одиночные строки ({@code id = 1}, I-3), идентификатор для них
     * не требуется. Неизвестная сущность или отсутствующий обязательный идентификатор
     * считаются ошибкой ввода и показываются подсказкой {@code edit.usage}.
     */
    private void handleEditCommand(String[] parts) {
        if (parts.length < 2) {
            chatView.showError(i18n.get("edit.usage"));
            return;
        }
        EditEntity entity;
        try {
            entity = EditEntity.parse(parts[1]);
        } catch (IllegalArgumentException e) {
            chatView.showError(i18n.get("edit.usage"));
            return;
        }
        boolean needsId = entity == EditEntity.KNOWLEDGE
                || entity == EditEntity.ARTIFACT
                || entity == EditEntity.SUMMARY;
        if (needsId && parts.length < 3) {
            chatView.showError(i18n.get("edit.usage"));
            return;
        }
        String entityId = parts.length >= 3 ? parts[2] : null;
        editCoordinator.open(entity, entityId);
    }

    private void handleTopicCommand(String[] parts) {
        if (parts.length == 1) {
            executor.execute(() -> {
                List<TopicOption> options = topicUiService.activeTopics().stream()
                        .map(t -> new TopicOption(t.topicId(), t.displayName()))
                        .toList();
                Platform.runLater(() -> {
                    if (options.isEmpty()) {
                        chatView.showInfo(i18n.get("topic.command.empty"));
                        return;
                    }
                    chatView.showTopicChoice(options);
                });
            });
            return;
        }
        if (parts.length != 2) {
            chatView.showError(i18n.get("command.unknown", parts[0]));
            return;
        }
        String id = parts[1];
        executor.execute(() -> {
            var topic = topicUiService.findById(id);
            if (topic.isEmpty()) {
                Platform.runLater(() -> chatView.showError(i18n.get("topic.command.notfound", id)));
                return;
            }
            String sessionId = sessionService.getOrCreateActiveAtomicId();
            topicUiService.assignTopic(sessionId, topic.get().topicId());
            Platform.runLater(() -> {
                chatView.hideTopicChoice();
                chatView.setTopicHeader(topic.get().displayName());
                topicPresenter.refreshTree();
                chatView.showInfo(i18n.get("topic.command.assigned"));
            });
        });
    }

    private void handleTopicsCommand() {
        executor.execute(() -> {
            List<String> names = topicUiService.activeTopics().stream()
                    .map(t -> t.displayName())
                    .toList();
            Platform.runLater(() -> {
                if (names.isEmpty()) {
                    chatView.showInfo(i18n.get("topic.command.empty"));
                    return;
                }
                chatView.showInfo(String.join("\n", names));
            });
        });
    }

    private void handleReindexCommand() {
        chatView.setBusy(true);
        executor.execute(() -> {
            ReindexService.ReindexReport report;
            try {
                report = reindexService.reindex();
            } catch (RuntimeException e) {
                log.error("Переиндексация не удалась", e);
                Platform.runLater(() -> {
                    chatView.setBusy(false);
                    chatView.showError(i18n.get("reindex.error", e.getMessage()));
                });
                return;
            }
            Platform.runLater(() -> {
                chatView.setBusy(false);
                chatView.showInfo(i18n.get("reindex.done", report.ftsRebuilt(),
                        report.embeddingsBackfilled(), report.knowledgeBackfilled()));
            });
        });
    }

    private void handleSearchCommand(String query) {
        if (query.isEmpty()) {
            chatView.showError(i18n.get("search.empty"));
            return;
        }
        executor.execute(() -> {
            List<SearchHit> hits;
            try {
                hits = searchService.search(query, SEARCH_LIMIT);
            } catch (RuntimeException e) {
                log.error("Поиск не удался: «{}»", query, e);
                Platform.runLater(() -> chatView.showError(i18n.get("search.error", e.getMessage())));
                return;
            }
            Platform.runLater(() -> {
                if (hits.isEmpty()) {
                    chatView.showInfo(i18n.get("search.nothing"));
                    return;
                }
                StringBuilder sb = new StringBuilder(i18n.get("search.title"))
                        .append('\n');
                for (SearchHit hit : hits) {
                    sb.append(hit.marker()).append(' ')
                            .append(UiFormats.formatDateTime(hit.created()))
                            .append(" — ").append(hit.snippet())
                            .append('\n');
                }
                chatView.showInfo(sb.toString().strip());
            });
        });
    }
}
