package kavalex.remembrancer.ui;

import javafx.application.Platform;
import kavalex.remembrancer.i18n.I18n;
import kavalex.remembrancer.services.BackupService;
import kavalex.remembrancer.services.PendingOperationsService;
import kavalex.remembrancer.services.RestoreService;
import kavalex.remembrancer.services.UserSettingsService;
import kavalex.remembrancer.storage.SessionRepository;
import kavalex.remembrancer.storage.WorkspaceInitializer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.stereotype.Component;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;

/**
 * Команды переноса профиля: {@code /backup}, {@code /restore}, {@code /profile}
 * (шаги F5 фундамента переноса, FR-V-04).
 *
 * <p>Выделен отдельным компонентом по тому же правилу, что и {@link PendingCommandHandler}:
 * у команд переноса своя ветка аргументов и свой формат вывода, и в общий обработчик они
 * только раздували бы класс.
 *
 * <p><b>Восстановление требует перезапуска.</b> Заменить {@code remembrancer.db} под
 * открытыми соединениями нельзя, поэтому {@code /restore} только готовит план и
 * <b>сразу завершает приложение</b>: если оставить его работающим, пользователь успеет
 * записать новые данные, и они будут молча потеряны при следующем старте. При активной
 * сессии и непустой очереди восстановление запрещено — сначала {@code /end}.
 *
 * <p>Тексты берутся из i18n только здесь: сервисы переноса возвращают результат и ключ
 * сообщения, потому что зависеть от {@code I18n} им нельзя (матрица слоёв).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PortabilityCommandHandler {

    private static final String BACKUP_COMMAND = "/backup";
    private static final String RESTORE_COMMAND = "/restore";
    private static final String PROFILE_COMMAND = "/profile";

    /** Флаг «без архивов» — уменьшает размер профиля. */
    private static final String NO_ARCHIVES_FLAG = "--no-archives";

    /** Флаг «только проверить». */
    private static final String DRY_RUN_FLAG = "--dry-run";

    private final BackupService backupService;
    private final RestoreService restoreService;
    private final UserSettingsService userSettingsService;
    private final WorkspaceInitializer workspaceInitializer;
    private final PendingOperationsService pendingOperationsService;
    private final SessionRepository sessionRepository;
    private final SessionLifecycleCoordinator sessionLifecycle;
    private final ChatView chatView;
    private final I18n i18n;

    @Qualifier("chatExecutor")
    private final TaskExecutor executor;

    /**
     * Разбирает и исполняет команду переноса.
     *
     * @param parts результат {@code split("\\s+")} по строке команды
     * @return {@code true}, если команда распознана
     */
    public boolean handle(String[] parts) {
        String cmd = parts[0];
        if (BACKUP_COMMAND.equals(cmd)) {
            handleBackup(parts);
            return true;
        }
        if (RESTORE_COMMAND.equals(cmd)) {
            handleRestore(parts);
            return true;
        }
        if (PROFILE_COMMAND.equals(cmd)) {
            handleProfile();
            return true;
        }
        return false;
    }

    private void handleBackup(String[] parts) {
        boolean includeArchives = true;
        for (String part : parts) {
            if (NO_ARCHIVES_FLAG.equalsIgnoreCase(part)) {
                includeArchives = false;
            }
        }
        BackupService.Options options = includeArchives
                ? BackupService.Options.defaults()
                : BackupService.Options.withoutArchives();

        submit(() -> {
            Path archive = backupService.createBackup(options);
            Platform.runLater(() -> chatView.showInfo(
                    i18n.get("profile.backup.done", archive.getFileName().toString())));
        });
    }

    private void handleRestore(String[] parts) {
        if (parts.length < 2) {
            chatView.showError(i18n.get("profile.restore.usage"));
            return;
        }
        String argument = parts[1];
        boolean dryRun = false;
        for (String part : parts) {
            if (DRY_RUN_FLAG.equalsIgnoreCase(part)) {
                dryRun = true;
            }
        }
        if (dryRun) {
            submit(() -> {
                RestoreService.Result result = restoreService.prepare(Path.of(argument), true);
                String message = result.success()
                        ? i18n.get("profile.restore.checked", result.components())
                        : i18n.get(result.errorKey());
                Platform.runLater(() -> {
                    if (result.success()) {
                        chatView.showInfo(message);
                    } else {
                        chatView.showError(message);
                    }
                });
            });
            return;
        }
        if (hasWorkInProgress()) {
            chatView.showError(i18n.get("profile.restore.busy"));
            return;
        }
        submit(() -> {
            RestoreService.Result result = restoreService.prepare(Path.of(argument), false);
            if (!result.success()) {
                Platform.runLater(() -> chatView.showError(i18n.get(result.errorKey())));
                return;
            }
            Platform.runLater(() -> {
                chatView.showInfo(i18n.get("profile.restore.prepared", result.components()));
                // Завершаемся сразу: между подготовкой и следующим стартом текущая БД
                // будет заменена, и всё записанное после этого пропало бы.
                sessionLifecycle.requestSessionEnd("restore");
            });
        });
    }

    private void handleProfile() {
        submit(() -> {
            Map<String, String> settings = userSettingsService.read();
            StringBuilder sb = new StringBuilder(i18n.get("profile.title")).append('\n');
            sb.append(i18n.get("profile.workspace", workspaceInitializer.getWorkspaceRoot())).append('\n');
            sb.append(i18n.get("profile.settings.count", settings.size())).append('\n');
            if (restoreService.isPending()) {
                sb.append(i18n.get("profile.restore.pending")).append('\n');
            }
            String text = sb.toString().strip();
            Platform.runLater(() -> chatView.showInfo(text));
        });
    }

    /**
     * Есть ли незавершённая работа, из-за которой восстановление потеряет данные.
     *
     * <p>Считаем активной сессию, если в БД есть строка с {@code ended_at IS NULL}, и
     * очередь непустой, если есть операции в статусах {@code pending}/{@code running}.
     */
    private boolean hasWorkInProgress() {
        boolean activeSession = sessionRepository.findActive().isPresent();
        boolean queued = pendingOperationsService.activeCount() > 0;
        return activeSession || queued;
    }

    /**
     * Выполняет работу с БД и файлами вне FX-потока, ответ — через
     * {@link Platform#runLater(Runnable)}.
     */
    private void submit(Runnable action) {
        executor.execute(() -> {
            try {
                action.run();
            } catch (RuntimeException e) {
                log.error("Команда переноса не выполнена: {}", e.getMessage(), e);
                Platform.runLater(() ->
                        chatView.showError(i18n.get("profile.error", e.getMessage())));
            }
        });
    }

    /** Нормализует аргумент для вывода в сообщении об ошибке. */
    @SuppressWarnings("unused")
    private static String describe(Path path) {
        return Files.isDirectory(path) ? path.toString() : path.toString().toLowerCase(Locale.ROOT);
    }
}
