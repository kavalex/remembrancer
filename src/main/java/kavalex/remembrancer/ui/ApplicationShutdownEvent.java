package kavalex.remembrancer.ui;

import org.springframework.context.ApplicationEvent;

/**
 * Событие запроса завершения приложения (пользователь закрыл окно).
 *
 * <p>Сессия завершается асинхронно (05-audit-19): закрытие окна — это не мгновенный
 * выход, а просьба «сохрани сессию и выйди». Окно остаётся видимым с индикатором
 * прогресса, пока {@code SessionEndService} не закончит суммаризацию; только после
 * этого вызывается {@link #onComplete()}.
 *
 * <p>Повторное закрытие окна во время завершения — это force: приложение выходит
 * немедленно, а сессия закроется как {@code crash} при следующем старте (FR-RP-05,
 * штатный сценарий восстановления).
 */
public class ApplicationShutdownEvent extends ApplicationEvent {

    private final Runnable onComplete;

    /**
     * @param source     источник события (главное окно)
     * @param onComplete действие «скрыть окно и выйти»; выполняется на FX-потоке
     */
    public ApplicationShutdownEvent(Object source, Runnable onComplete) {
        super(source);
        this.onComplete = onComplete;
    }

    /** Завершает выход: скрывает окно и останавливает JavaFX. */
    public void onComplete() {
        onComplete.run();
    }
}
