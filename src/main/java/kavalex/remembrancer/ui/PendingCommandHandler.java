package kavalex.remembrancer.ui;

import javafx.application.Platform;
import kavalex.remembrancer.i18n.I18n;
import kavalex.remembrancer.services.PendingOperationNotice;
import kavalex.remembrancer.services.PendingOperationsService;
import kavalex.remembrancer.services.PendingOperationStatus;
import kavalex.remembrancer.storage.PendingOperationRow;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.event.EventListener;
import org.springframework.core.task.TaskExecutor;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Locale;

/**
 * Обработчик команд очереди отложенных операций (шаг 06-05, ROADMAP §9):
 * {@code /pending}, {@code /retry <id>}, {@code /retry all}, {@code /cancel <id>}.
 *
 * <p>Выделен из {@link ChatCommandHandler} отдельным компонентом: у команд очереди своя
 * ветка аргументов и свой формат вывода, и в общий обработчик они только раздували бы
 * класс (ENGINEERING §8).
 *
 * <p>Ответы команд <b>не</b> персистятся (I-22). Ошибка ввода (нет идентификатора,
 * неизвестная операция) — {@link ChatView#showError(String)} без записи в лог; сбой БД —
 * {@code log.error} и сообщение в UI (D-ERROR-NOT-WARN).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PendingCommandHandler {

    private static final String PENDING_COMMAND = "/pending";
    private static final String RETRY_COMMAND = "/retry";
    private static final String CANCEL_COMMAND = "/cancel";

    /** Аргумент «повторить все операции». */
    private static final String ALL = "all";

    /** Что показать вместо времени следующей попытки, если её нет. */
    private static final String NO_RETRY = "—";

    private final PendingOperationsService pendingOperationsService;
    private final ChatView chatView;
    private final I18n i18n;

    @Qualifier("chatExecutor")
    private final TaskExecutor executor;

    /**
     * Разбирает и исполняет команду очереди.
     *
     * @param parts результат {@code split("\\s+")} по строке команды
     * @return {@code true}, если команда распознана и обработана
     */
    public boolean handle(String[] parts) {
        String cmd = parts[0];
        if (PENDING_COMMAND.equals(cmd)) {
            handleList();
            return true;
        }
        if (RETRY_COMMAND.equals(cmd)) {
            handleRetry(parts);
            return true;
        }
        if (CANCEL_COMMAND.equals(cmd)) {
            handleCancel(parts);
            return true;
        }
        return false;
    }

    /**
     * Результат отложенной операции — в чате (FR-Q-10, WF-11 §2.3). Сервис печатает
     * событие без i18n; текст и поток UI выбирает этот обработчик.
     */
    @EventListener
    public void onNotice(PendingOperationNotice notice) {
        Platform.runLater(() -> {
            String key = switch (notice.kind()) {
                case ENQUEUED -> "pending.notice.enqueued";
                case COMPLETED -> "pending.notice.completed";
                case FAILED -> "pending.notice.failed";
            };
            String message = i18n.get(key, notice.id(), notice.type());
            if (notice.kind() == PendingOperationNotice.Kind.FAILED) {
                chatView.showError(message);
            } else {
                chatView.showInfo(message);
            }
        });
    }

    /**
     * При старте показываем, что после прошлого запуска остались отложенные операции
     * (WF-11 §13.6). Чтение БД — вне FX-потока; ответ — в чат.
     */
    @EventListener
    public void onMainWindowReady(MainWindowReadyEvent event) {
        submit(() -> {
            long count = pendingOperationsService.list().stream()
                    .filter(operation -> !PendingOperationStatus.CANCELLED.dbValue()
                            .equals(operation.status()))
                    .count();
            if (count > 0) {
                Platform.runLater(() -> chatView.showInfo(i18n.get("pending.startup", count)));
            }
        });
    }

    private void handleList() {
        submit(() -> {
            List<PendingOperationRow> operations = pendingOperationsService.list();
            if (operations.isEmpty()) {
                Platform.runLater(() -> chatView.showInfo(i18n.get("pending.empty")));
                return;
            }
            StringBuilder sb = new StringBuilder(i18n.get("pending.title")).append('\n');
            for (PendingOperationRow operation : operations) {
                sb.append(renderOperation(operation)).append('\n');
            }
            String text = sb.toString().strip();
            Platform.runLater(() -> chatView.showInfo(text));
        });
    }

    private void handleRetry(String[] parts) {
        if (parts.length < 2) {
            chatView.showError(i18n.get("pending.usage"));
            return;
        }
        String argument = parts[1].toLowerCase(Locale.ROOT);
        if (ALL.equals(argument)) {
            submit(() -> {
                int count = pendingOperationsService.retryAll();
                Platform.runLater(() -> chatView.showInfo(i18n.get("pending.retry.all", count)));
            });
            return;
        }
        submit(() -> {
            boolean retried = pendingOperationsService.retry(parts[1]);
            String message = retried
                    ? i18n.get("pending.retry.done", parts[1])
                    : i18n.get("pending.retry.notfound", parts[1]);
            Platform.runLater(() -> chatView.showInfo(message));
        });
    }

    private void handleCancel(String[] parts) {
        if (parts.length < 2) {
            chatView.showError(i18n.get("pending.usage"));
            return;
        }
        submit(() -> {
            boolean cancelled = pendingOperationsService.cancel(parts[1]);
            String message = cancelled
                    ? i18n.get("pending.cancel.done", parts[1])
                    : i18n.get("pending.cancel.notfound", parts[1]);
            Platform.runLater(() -> chatView.showInfo(message));
        });
    }

    private String renderOperation(PendingOperationRow operation) {
        StringBuilder sb = new StringBuilder(i18n.get("pending.item",
                operation.id(),
                operation.type(),
                statusLabel(operation.status()),
                operation.attempts(),
                operation.nextRetry() == null
                        ? NO_RETRY
                        : UiFormats.formatDateTime(operation.nextRetry())));
        if (operation.lastError() != null && !operation.lastError().isBlank()) {
            sb.append(' ').append(i18n.get("pending.item.error", operation.lastError()));
        }
        return sb.toString();
    }

    private String statusLabel(String status) {
        return switch (PendingOperationStatus.fromDb(status)) {
            case PENDING -> i18n.get("pending.status.pending");
            case RUNNING -> i18n.get("pending.status.running");
            case FAILED -> i18n.get("pending.status.failed");
            case CANCELLED -> i18n.get("pending.status.cancelled");
        };
    }

    /**
     * Выполняет работу с БД вне FX-потока; ответ показывается в чате через
     * {@link Platform#runLater(Runnable)}.
     */
    private void submit(Runnable action) {
        executor.execute(() -> {
            try {
                action.run();
            } catch (RuntimeException e) {
                log.error("Команда очереди не выполнена: {}", e.getMessage(), e);
                Platform.runLater(() -> chatView.showError(i18n.get("pending.error", e.getMessage())));
            }
        });
    }
}
