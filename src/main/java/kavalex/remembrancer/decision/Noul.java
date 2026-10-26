package kavalex.remembrancer.decision;

/**
 * Типизированный ответ «да/нет» для input guardrails (шаг 03-03, FR-JEV-05, GLOSSARY «Noul»).
 *
 * <p>GLiNER2.5-Decide классифицирует текст по двум меткам {@code allow}/{@code deny}; вердикт —
 * метка с большей вероятностью. Вероятность возвращается вызывающему коду через
 * {@link DecisionService#noul(String)} неявно: сам сервис отдаёт только вердикт, а пороги —
 * зона вызывающего кода (03-06, WF-21).
 *
 * <p>Терминология зафиксирована шагом 03-03: {@code ALLOW} или {@code DENY} (без «abstain» —
 * модель двухметочная).
 */
public enum Noul {

    /** Текст разрешён — guardrail не блокирует генерацию. */
    ALLOW,

    /** Текст запрещён — генерация прерывается, пользователь видит отказ (D-GLINER-PARALLEL-GUARDRAILS). */
    DENY
}
