package kavalex.remembrancer.llm;

/**
 * События потокового ответа ассистента.
 *
 * <p>Вызывается с реактивных потоков Reactor, а не с JavaFX Application Thread:
 * реализация обязана сама маршалить работу в свой UI-поток. Ни один метод не должен
 * блокироваться — задержка тормозит генерацию.
 *
 * <p>Терминальные методы взаимоисключающие: приходит либо {@link #onComplete}, либо
 * {@link #onError}, и не более одного раза за стрим.
 */
public interface AssistantStreamListener {

    /** Очередной фрагмент текста. */
    void onChunk(String chunk);

    /**
     * Поток завершился штатно.
     *
     * @param fullText весь ответ целиком
     */
    void onComplete(String fullText);

    /**
     * Поток завершился ошибкой.
     *
     * <p>{@link GuardrailDeniedException} означает отказ input guardrail'а — это
     * не сбой, а решение защиты, и обрабатывается отдельно.
     *
     * @param error       причина; для отказа guardrail — {@link GuardrailDeniedException}
     * @param partialText накопленный до ошибки текст ({@code ""}, если ничего не пришло)
     */
    void onError(Throwable error, String partialText);
}
