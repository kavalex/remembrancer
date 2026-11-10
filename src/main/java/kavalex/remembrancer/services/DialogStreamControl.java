package kavalex.remembrancer.services;

/**
 * Порт управления активным потоковым ответом диалога (аудит фазы 01, шаг 01-04 риск 5).
 *
 * <p>Объявлен в {@code services}, реализация — в {@code ui}
 * ({@link kavalex.remembrancer.ui.ChatStreamCoordinator}): {@code ui} зависит от
 * {@code services}, обратная стрелка запрещена (ENGINEERING §1), поэтому порт —
 * единственный способ, которым {@code SessionEndService} дотягивается до подписки стрима.
 * Цикл {@code ChatController ↔ SessionEndService} дополнительно разорван через
 * {@code ObjectProvider} в {@code SessionEndService}.
 *
 * <p>{@code SessionEndService} вызывает порт в начале закрытия сессии, ещё до снапшота
 * {@code messages}, чтобы отменить активную подписку стрима LLM и сохранить частичный
 * ответ в реплики (FR-RP-03 — архив содержит полную переписку).
 */
public interface DialogStreamControl {

    /**
     * Отменяет активную подписку стриминга и сохраняет накопленный частичный
     * ответ ассистента (если он ещё не сохранён). Идемпотентен.
     */
    void abortAndPersistPartial();
}
