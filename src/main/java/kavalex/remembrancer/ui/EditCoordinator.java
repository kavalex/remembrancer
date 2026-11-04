package kavalex.remembrancer.ui;

import javafx.application.Platform;
import kavalex.remembrancer.i18n.I18n;
import kavalex.remembrancer.services.EditEntity;
import kavalex.remembrancer.services.EditService;
import kavalex.remembrancer.services.ValidationException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * Связка «команда/кнопка → редактор → сохранение» (шаг 05-09, FR-EDIT-01, FR-M-04).
 *
 * <p>Открывает {@link MarkdownEditorDialog} с текущим содержимым сущности и сохраняет
 * результат через {@link EditService}. Чтение и запись идут на {@code chatExecutor},
 * обращение к JavaFX — через {@link Platform#runLater} (ENGINEERING §3.5): диалог
 * создаётся только в FX-потоке, а загрузка из SQLite в нём не блокирует интерфейс.
 *
 * <p>Правка запрещена, пока идёт завершение сессии ({@link EditService#isEditingBlocked()},
 * I-23) — в этом случае показывается {@code edit.blocked}, диалог не открывается.
 */
@Component
@Slf4j
@RequiredArgsConstructor
public class EditCoordinator {

    private final EditService editService;
    private final MarkdownEditorDialog dialog;
    private final ChatView chatView;
    private final I18n i18n;
    @Qualifier("chatExecutor")
    private final TaskExecutor executor;

    /**
     * Открывает редактор сущности.
     *
     * @param entity   тип сущности
     * @param entityId идентификатор; для души и профиля игнорируется
     */
    public void open(EditEntity entity, String entityId) {
        if (editService.isEditingBlocked()) {
            chatView.showError(i18n.get("edit.blocked"));
            return;
        }
        executor.execute(() -> {
            try {
                Optional<String> content = editService.load(entity, entityId);
                if (content.isEmpty()) {
                    Platform.runLater(() -> chatView.showError(i18n.get("edit.notFound")));
                    return;
                }
                String title = i18n.get(titleKey(entity));
                Platform.runLater(() ->
                        dialog.show(title, content.get(), text -> save(entity, entityId, text)));
            } catch (RuntimeException e) {
                log.error("Не удалось загрузить {} {} для правки", entity, entityId, e);
                Platform.runLater(() -> chatView.showError(
                        i18n.get("edit.error", String.valueOf(e.getMessage()))));
            }
        });
    }

    /**
     * Сохраняет правку в фоне; результат показывается в строке статуса чата.
     */
    public void save(EditEntity entity, String entityId, String content) {
        executor.execute(() -> {
            try {
                editService.save(entity, entityId, content);
                Platform.runLater(() -> chatView.showInfo(i18n.get("edit.saved")));
            } catch (ValidationException e) {
                log.warn("Правка {} {} отклонена валидатором: {}", entity, entityId, e.messageKey());
                Platform.runLater(() -> chatView.showError(i18n.get(e.messageKey())));
            } catch (RuntimeException e) {
                log.error("Не удалось сохранить правку {} {}", entity, entityId, e);
                Platform.runLater(() -> chatView.showError(
                        i18n.get("edit.error", String.valueOf(e.getMessage()))));
            }
        });
    }

    private static String titleKey(EditEntity entity) {
        return switch (entity) {
            case SOUL -> "edit.title.soul";
            case PROFILE -> "edit.title.profile";
            case KNOWLEDGE -> "edit.title.knowledge";
            case ARTIFACT -> "edit.title.artifact";
            case SUMMARY -> "edit.title.summary";
        };
    }
}
