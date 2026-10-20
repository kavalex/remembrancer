package kavalex.remembrancer.services;

/**
 * Порт управления активным потоковым ответом диалога (аудит фазы 01, шаг 01-04 риск 5).
 *
 * <p>Реализация — в UI-слое ({@link kavalex.remembrancer.ui.ChatController}):
 * {@code SessionEndService} вызывает порт в начале закрытия сессии, ещё до снапшота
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
