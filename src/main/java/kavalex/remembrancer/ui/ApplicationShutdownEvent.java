package kavalex.remembrancer.ui;

import org.springframework.context.ApplicationEvent;

/**
 * Событие запроса завершения приложения (пользователь закрыл окно).
 *
 * <p>Сессия завершается асинхронно (05-audit-19): закрытие окна — это не мгновенный
 * выход, а просьба «сохрани сессию и выйди». Окно остаётся видимым с индикатором
 * прогресса, пока {@code SessionEndService} не закончит суммаризацию.
 *
 * <p><b>Событие — факт, а не команда (05-audit-44).</b> Оно ничего не знает о том,
 * как закрывать окно: результат завершения публикуется отдельным
 * {@link ShutdownCompletedEvent}, на который реагирует {@link MainWindow}. Раньше
 * здесь лежал {@code Runnable onComplete}, из-за чего координатор жизненного цикла
 * знал про {@code Stage} и порядок выхода, а событие нельзя было использовать как
 * обычную точку расширения.
 *
 * <p>Повторное закрытие окна во время завершения — это force: приложение выходит
 * немедленно, а сессия закроется как {@code crash} при следующем старте (FR-RP-05,
 * штатный сценарий восстановления).
 */
public class ApplicationShutdownEvent extends ApplicationEvent {

    /**
     * @param source источник события (главное окно)
     */
    public ApplicationShutdownEvent(Object source) {
        super(source);
    }
}
