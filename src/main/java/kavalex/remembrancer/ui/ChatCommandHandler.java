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
 * {@code /search} — шаг 04-05; {@code /reindex} — шаг 04-06; {@code /help} — D-G4, Phase 0): {@code /end},
 * {@code /topic <id>}, {@code /topic}, {@code /topics}, {@code /new},
 * {@code /search <query>}, {@code /reindex}, {@code /help}, а также реакция на неизвестную команду.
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
    private static final String HELP_COMMAND = "/help";
    private static final String PENDING_COMMAND = "/pending";
    private static final String RETRY_COMMAND = "/retry";
    private static final String CANCEL_COMMAND = "/cancel";
    private static final String BACKUP_COMMAND = "/backup";
    private static final String RESTORE_COMMAND = "/restore";
    private static final String PROFILE_COMMAND = "/profile";

    /**
     * Справка по командам: команда → ключ описания в i18n-бандле (D-G4, Phase 0).
     *
     * <p><b>Список команд живёт здесь, а не в бандле</b>: иначе бандл молча разъезжается
     * с обработчиком, и справочник показывает несуществующие команды. Тексты описаний —
     * в {@code messages*.properties} (по ключу на команду), поэтому переводчику не нужно
     * знать про код.
     */
    private static final List<HelpEntry> HELP_ENTRIES = List.of(
            new HelpEntry("/help", "help.cmd.help"),
            new HelpEntry("/end", "help.cmd.end"),
            new HelpEntry("/topic", "help.cmd.topic"),
            new HelpEntry("/topics", "help.cmd.topics"),
            new HelpEntry("/new", "help.cmd.new"),
            new HelpEntry("/search", "help.cmd.search"),
            new HelpEntry("/reindex", "help.cmd.reindex"),
            new HelpEntry("/edit", "help.cmd.edit"),
            new HelpEntry("/knowledge", "help.cmd.knowledge"),
            new HelpEntry("/pending", "help.cmd.pending"),
            new HelpEntry("/retry", "help.cmd.retry"),
            new HelpEntry("/cancel", "help.cmd.cancel"),
            new HelpEntry("/backup", "help.cmd.backup"),
            new HelpEntry("/restore", "help.cmd.restore"),
            new HelpEntry("/profile", "help.cmd.profile"));

    /** Одна строка справки: команда и ключ её описания в i18n-бандле. */
    private record HelpEntry(String command, String descriptionKey) {
    }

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
    private final PendingCommandHandler pendingCommandHandler;
    private final EditCoordinator editCoordinator;
    private final PortabilityCommandHandler portabilityCommandHandler;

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
        if (PENDING_COMMAND.equals(cmd) || RETRY_COMMAND.equals(cmd) || CANCEL_COMMAND.equals(cmd)) {
            return pendingCommandHandler.handle(parts);
        }
        if (BACKUP_COMMAND.equals(cmd) || RESTORE_COMMAND.equals(cmd)
                || PROFILE_COMMAND.equals(cmd)) {
            return portabilityCommandHandler.handle(parts);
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
        if (HELP_COMMAND.equals(cmd)) {
            handleHelpCommand();
            return true;
        }
        chatView.showError(i18n.get("command.unknown", cmd));
        return true;
    }

    /**
     * {@code /help} — справочник по доступным командам (D-G4, Phase 0).
     *
     * <p>Список формируется из {@link #HELP_ENTRIES}: в справку попадают только реально
     * реализованные команды. Тексты — из i18n-бандла; если ключ отсутствует,
     * {@link I18n#get(String)} вернёт сам ключ, и это будет видно в UI.
     */
    private void handleHelpCommand() {
        StringBuilder sb = new StringBuilder(i18n.get("help.title")).append('\n');
        for (HelpEntry entry : HELP_ENTRIES) {
            sb.append(entry.command()).append(" — ")
                    .append(i18n.get(entry.descriptionKey()))
                    .append('\n');
        }
        chatView.showInfo(sb.toString().strip());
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
