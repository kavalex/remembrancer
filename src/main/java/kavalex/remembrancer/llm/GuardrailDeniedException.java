package kavalex.remembrancer.llm;

import java.util.Objects;

/**
 * Запрос отклонён input guardrail (WF-21 точка №9, FR-D-13).
 *
 * <p>Типизированный сигнал вместо «магической» строки-заглушки: советник
 * ({@link RulesGuardAdvisor}, {@link LlmJudgeGuardAdvisor}) бросает его в
 * {@code CallAdvisor#adviseCall} / отдаёт {@code Flux.error(...)} в
 * {@code StreamAdvisor#adviseStream}. {@code ui.ChatStreamCoordinator} различает
 * отказ guardrail и сбой LLM по типу, а не по тексту сообщения.
 *
 * <p><b>Почему исключение, а не синтетический ответ.</b> Синтетический ответ
 * ({@code SafeGuardAdvisor#createFailureResponse}) выглядит для вызывающего кода как
 * обычный ответ модели: он прошёл бы через персист и confidence gating как реплика
 * ассистента. Отказ guardrail — не ответ; он не должен попадать в историю
 * (D-GUARDRAILS-IN-CHAIN). Исключение также даёт видимое срабатывание в логах.
 */
public class GuardrailDeniedException extends RuntimeException {

    /** Причина отказа: правило или судья. Попадает в лог, а не в UI. */
    private final Reason reason;

    public GuardrailDeniedException(Reason reason, String message) {
        super(message);
        this.reason = Objects.requireNonNull(reason, "reason");
    }

    public Reason reason() {
        return reason;
    }

    /** Механизм, отклонивший запрос. */
    public enum Reason {
        /** Детерминированное правило: пустой ввод, длина, стоп-фраза. */
        RULE,
        /** LLM-судья счёл запрос недопустимым. */
        JUDGE
    }
}
