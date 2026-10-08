package kavalex.remembrancer.ui;

import org.springframework.context.ApplicationEvent;

/**
 * Событие запроса завершения приложения (пользователь закрыл окно).
 * На шаге 00-02 — пустое событие без слушателей;
 * слушатели появятся в последующих шагах (закрытие сессии, writer-pool и т.д.).
 */
public class ApplicationShutdownEvent extends ApplicationEvent {

    public ApplicationShutdownEvent(Object source) {
        super(source);
    }
}
