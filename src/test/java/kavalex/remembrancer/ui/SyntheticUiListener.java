package kavalex.remembrancer.ui;

import kavalex.remembrancer.services.PendingOperationNotice;
import org.springframework.context.event.EventListener;

/**
 * Синтетический нарушитель для канарейки ArchUnit: слушатель события из сервиса
 * в UI-слое без {@code Platform.runLater}. В продакшен-коде такого нет.
 */
public final class SyntheticUiListener {

    @EventListener
    public void brokenListener(PendingOperationNotice notice) {
        // намеренно не marshal-им в FX-поток
    }
}
