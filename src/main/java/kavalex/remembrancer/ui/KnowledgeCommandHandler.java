package kavalex.remembrancer.ui;

import javafx.application.Platform;
import kavalex.remembrancer.i18n.I18n;
import kavalex.remembrancer.services.KnowledgeCategory;
import kavalex.remembrancer.services.KnowledgeInitializer;
import kavalex.remembrancer.services.KnowledgeService;
import kavalex.remembrancer.services.KnowledgeService.KnowledgeDetail;
import kavalex.remembrancer.services.EditEntity;
import kavalex.remembrancer.services.KnowledgeService.KnowledgeRef;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.Locale;

/**
 * Обработчик команд {@code /knowledge *} (шаг 05-06, FR-K-09..FR-K-16).
 *
 * <p>Выделен из {@link ChatCommandHandler} отдельным компонентом: десять подкоманд
 * превратили бы и без того крупный класс в god-object (ENGINEERING §8). Диспетчеризация —
 * по первому аргументу после {@code /knowledge}.
 *
 * <p>Ответы команд <b>не</b> персистятся (I-22). Ошибки ввода (неизвестная подкоманда,
 * неверная длительность, отсутствующий аргумент) — {@link ChatView#showError(String)} без
 * записи в лог; сбои БД — {@code log.error} + сообщение в UI (D-ERROR-NOT-WARN).
 *
 * <p>Обновление знаний в Phase 5 работает без сети: {@code refresh self|all|<id>}
 * перечитывает локальные шаблоны ({@link KnowledgeInitializer}), а HTTP-обход
 * {@code sources} появится в Phase 11 (шаг {@code 11-02}).
 *
 * <p>{@code add} и {@code open} открывают {@link MarkdownEditorDialog} через
 * {@link EditCoordinator} — так требует WF-17 («создать и сразу отредактировать»);
 * ответ команды по-прежнему не персистится (I-22).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class KnowledgeCommandHandler {

    /** Сколько записей показывает оглавление. */
    private static final int CATALOG_LIMIT = 20;

    /** Сколько записей показывает список устаревших. */
    private static final int STALE_LIMIT = 20;

    private static final String SELF = "self";
    private static final String ALL = "all";

    private final KnowledgeService knowledgeService;
    private final KnowledgeInitializer knowledgeInitializer;
    private final ChatView chatView;
    private final I18n i18n;
    private final EditCoordinator editCoordinator;

    @Qualifier("chatExecutor")
    private final TaskExecutor executor;

    /**
     * Разбирает и исполняет подкоманду.
     *
     * @param parts результат {@code split("\\s+")} по строке команды; {@code parts[0] == "/knowledge"}
     * @return всегда {@code true} — команда распознана и обработана
     */
    public boolean handle(String[] parts) {
        String subcommand = parts.length > 1 ? parts[1].toLowerCase(Locale.ROOT) : "";
        switch (subcommand) {
            case "" -> showCatalog();
            case "add" -> handleAdd(parts);
            case "self" -> handleCategory(KnowledgeCategory.SELF);
            case "tools" -> handleCategory(KnowledgeCategory.TOOL);
            case "stale" -> handleStale();
            case "open" -> handleOpen(parts);
            case "verify" -> handleVerify(parts);
            case "postpone" -> handlePostpone(parts);
            case "refresh" -> handleRefresh(parts);
            case "from" -> handleFrom(parts);
            default -> chatView.showError(i18n.get("knowledge.usage.generic"));
        }
        return true;
    }

    private void showCatalog() {
        submit(() -> {
            List<KnowledgeRef> refs = knowledgeService.catalog(CATALOG_LIMIT);
            String text = refs.isEmpty()
                    ? i18n.get("knowledge.empty")
                    : renderList("knowledge.title", refs, null);
            Platform.runLater(() -> chatView.showInfo(text));
        });
    }

    private void handleCategory(KnowledgeCategory category) {
        submit(() -> {
            List<KnowledgeRef> refs = knowledgeService.byCategory(category);
            String text = refs.isEmpty()
                    ? i18n.get("knowledge.empty")
                    : renderList("knowledge.title", refs, null);
            Platform.runLater(() -> chatView.showInfo(text));
        });
    }

    private void handleStale() {
        submit(() -> {
            List<KnowledgeRef> refs = knowledgeService.stale(STALE_LIMIT);
            String text = refs.isEmpty()
                    ? i18n.get("knowledge.stale.empty")
                    : renderList("knowledge.title", refs, i18n.get("knowledge.stale.marker"));
            Platform.runLater(() -> chatView.showInfo(text));
        });
    }

    private void handleAdd(String[] parts) {
        if (parts.length < 4) {
            chatView.showError(i18n.get("knowledge.usage.add"));
            return;
        }
        KnowledgeCategory category;
        try {
            category = KnowledgeCategory.fromDb(parts[2]);
        } catch (IllegalArgumentException e) {
            chatView.showError(i18n.get("knowledge.usage.add"));
            return;
        }
        String displayName = joinFrom(parts, 3);
        submit(() -> {
            KnowledgeRef created = knowledgeService.createRef(
                    category, "global", displayName, "", null, "user");
            String added = i18n.get("knowledge.added", created.knowledgeId());
            Platform.runLater(() -> {
                chatView.showInfo(added);
                editCoordinator.open(EditEntity.KNOWLEDGE, created.knowledgeId());
            });
        });
    }

    private void handleOpen(String[] parts) {
        if (parts.length < 3) {
            chatView.showError(i18n.get("knowledge.usage.open"));
            return;
        }
        String knowledgeId = parts[2];
        submit(() -> {
            KnowledgeDetail detail = knowledgeService.findDetail(knowledgeId).orElse(null);
            if (detail == null) {
                Platform.runLater(() -> chatView.showError(i18n.get("knowledge.notFound", knowledgeId)));
                return;
            }
            String header = i18n.get("knowledge.list.detail.title",
                    detail.displayName(), detail.category().dbValue());
            Platform.runLater(() -> {
                chatView.showInfo(header);
                editCoordinator.open(EditEntity.KNOWLEDGE, knowledgeId);
            });
        });
    }

    private void handleVerify(String[] parts) {
        if (parts.length < 3) {
            chatView.showError(i18n.get("knowledge.usage.verify"));
            return;
        }
        String knowledgeId = parts[2];
        submit(() -> {
            try {
                knowledgeService.verify(knowledgeId);
            } catch (EmptyResultDataAccessException e) {
                Platform.runLater(() -> chatView.showError(i18n.get("knowledge.notFound", knowledgeId)));
                return;
            }
            Platform.runLater(() -> chatView.showInfo(i18n.get("knowledge.verified", knowledgeId)));
        });
    }

    private void handlePostpone(String[] parts) {
        if (parts.length < 4) {
            chatView.showError(i18n.get("knowledge.usage.postpone"));
            return;
        }
        String knowledgeId = parts[2];
        Duration duration;
        try {
            duration = KnowledgeService.parseInterval(parts[3]);
        } catch (IllegalArgumentException e) {
            chatView.showError(i18n.get("knowledge.duration.invalid"));
            return;
        }
        submit(() -> {
            try {
                knowledgeService.postpone(knowledgeId, duration);
            } catch (EmptyResultDataAccessException e) {
                Platform.runLater(() -> chatView.showError(i18n.get("knowledge.notFound", knowledgeId)));
                return;
            }
            Platform.runLater(() -> chatView.showInfo(i18n.get("knowledge.postponed", knowledgeId)));
        });
    }

    private void handleRefresh(String[] parts) {
        if (parts.length < 3) {
            chatView.showError(i18n.get("knowledge.usage.refresh"));
            return;
        }
        String target = parts[2];
        if (SELF.equalsIgnoreCase(target)) {
            submit(() -> {
                int updated = knowledgeInitializer.refreshSelf();
                Platform.runLater(() -> chatView.showInfo(i18n.get("knowledge.refresh.done", updated)));
            });
            return;
        }
        if (ALL.equalsIgnoreCase(target)) {
            submit(() -> {
                int updated = knowledgeInitializer.refreshTemplates();
                Platform.runLater(() -> chatView.showInfo(i18n.get("knowledge.refresh.done", updated)));
            });
            return;
        }
        submit(() -> {
            boolean refreshed;
            try {
                refreshed = knowledgeInitializer.refreshTemplate(target);
            } catch (EmptyResultDataAccessException e) {
                Platform.runLater(() -> chatView.showError(i18n.get("knowledge.notFound", target)));
                return;
            }
            Platform.runLater(() -> chatView.showInfo(refreshed
                    ? i18n.get("knowledge.refreshed", target)
                    : i18n.get("knowledge.refresh.deferred")));
        });
    }

    private void handleFrom(String[] parts) {
        if (parts.length < 4) {
            chatView.showError(i18n.get("knowledge.usage.from"));
            return;
        }
        String artifactId = parts[2];
        KnowledgeCategory category;
        try {
            category = KnowledgeCategory.fromDb(parts[3]);
        } catch (IllegalArgumentException e) {
            chatView.showError(i18n.get("knowledge.usage.from"));
            return;
        }
        String displayName = parts.length > 4 ? joinFrom(parts, 4) : null;
        submit(() -> {
            String knowledgeId;
            try {
                knowledgeId = knowledgeService.promoteFromArtifact(artifactId, category, displayName);
            } catch (EmptyResultDataAccessException e) {
                Platform.runLater(() -> chatView.showError(i18n.get("knowledge.notFound", artifactId)));
                return;
            } catch (IllegalArgumentException e) {
                Platform.runLater(() -> chatView.showError(
                        i18n.get("knowledge.from.error", String.valueOf(e.getMessage()))));
                return;
            }
            Platform.runLater(() -> chatView.showInfo(i18n.get("knowledge.promoted", knowledgeId)));
        });
    }

    private String renderList(String titleKey, List<KnowledgeRef> refs, String marker) {
        StringBuilder sb = new StringBuilder(i18n.get(titleKey)).append('\n');
        for (KnowledgeRef ref : refs) {
            if (marker != null && ref.needsReview()) {
                sb.append(marker).append(' ');
            }
            sb.append(ref.knowledgeId()).append(" — [").append(ref.category().dbValue()).append("] ")
                    .append(ref.displayName()).append('\n');
        }
        return sb.toString().strip();
    }

    private static String joinFrom(String[] parts, int start) {
        StringBuilder sb = new StringBuilder();
        for (int i = start; i < parts.length; i++) {
            if (sb.length() > 0) {
                sb.append(' ');
            }
            sb.append(parts[i]);
        }
        return sb.toString();
    }

    /** Запускает действие на {@code chatExecutor} с единой обработкой сбоев. */
    private void submit(Runnable action) {
        executor.execute(() -> {
            try {
                action.run();
            } catch (RuntimeException e) {
                log.error("Команда /knowledge не удалась", e);
                Platform.runLater(() -> chatView.showError(
                        i18n.get("knowledge.error", String.valueOf(e.getMessage()))));
            }
        });
    }
}
