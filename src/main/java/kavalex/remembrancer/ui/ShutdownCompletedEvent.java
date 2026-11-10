package kavalex.remembrancer.ui;

import org.springframework.context.ApplicationEvent;

/**
 * Событие «завершение приложения можно выполнять» (05-audit-44).
 *
 * <p>Публикуется {@link SessionLifecycleCoordinator}, когда асинхронное завершение
 * сессии закончилось — штатно, с ошибкой или по watchdog'у. Это <b>факт</b>, а не
 * команда: подписчик сам решает, как выходить ({@link MainWindow} скрывает окно и
 * вызывает {@code Platform.exit()}).
 *
 * <p>Публикуется ровно один раз: гонка «нормальный путь vs watchdog» разрешается
 * атомарным флагом в координаторе.
 *
 * <p>Слушатель обязан маршалить работу в JavaFX-поток: событие приходит с фонового
 * потока или из планировщика.
 */
public class ShutdownCompletedEvent extends ApplicationEvent {

    /**
     * @param source источник события (координатор жизненного цикла сессии)
     */
    public ShutdownCompletedEvent(Object source) {
        super(source);
    }
}
