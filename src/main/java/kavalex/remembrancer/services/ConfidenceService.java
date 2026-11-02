package kavalex.remembrancer.services;

import kavalex.remembrancer.llm.ConfidenceVerdict;
import kavalex.remembrancer.llm.JudgeService;
import kavalex.remembrancer.properties.RemembrancerProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * Confidence gating — точка интеграции №10 WF-21 (FR-JEV-07).
 *
 * <p><b>Что это.</b> Пост-обработка готового ответа: LLM-судья оценивает, насколько
 * ответ опирается на факты, и при оценке ниже порога в UI добавляется пометка
 * «Низкая уверенность, проверьте». Ответ при этом <b>не блокируется, не удаляется и
 * не переписывается</b> (WF-21 §23): цель — предупредить, а не мешать.
 *
 * <p><b>Почему не input guardrail.</b> Оценивать нечего до генерации: задача по
 * определению пост-обработки. Отсюда и разные механизмы: входной фильтр стоит в
 * цепочке советников ({@code llm.RulesGuardAdvisor}, {@code llm.LlmJudgeGuardAdvisor}),
 * а уверенность — обычный сервис, вызываемый при завершении стрима (D-GUARDRAILS-IN-CHAIN).
 *
 * <p><b>Граница слоя.</b> Сервис зависит от {@code llm.JudgeService}, а не от
 * {@code ChatClient}: тип Spring AI наружу не протекает (ENGINEERING §1). Порог — из
 * {@link RemembrancerProperties} (ENGINEERING §3.3).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ConfidenceService {

    private final JudgeService judgeService;
    private final RemembrancerProperties properties;

    /**
     * Проверяет, нужно ли предупредить о низкой уверенности.
     *
     * @param question исходный вопрос пользователя (контекст для судьи)
     * @param answer   готовый ответ ассистента
     * @return {@code true}, если оценка строго ниже порога
     * @throws IllegalStateException сбой судьи — вызывающий код решает, как с ним
     *                               обойтись; gating не должен ломать UX ответа
     */
    public boolean isLowConfidence(String question, String answer) {
        double threshold = properties.confidence().threshold();
        double score = estimate(question, answer);
        boolean low = score < threshold;
        if (low) {
            log.debug("Confidence gating: низкая уверенность, score={} < {}", round(score), threshold);
        } else {
            log.debug("Confidence gating: уверенность достаточна, score={} >= {}", round(score), threshold);
        }
        return low;
    }

    /**
     * Оценка уверенности в {@code [0, 1]}.
     *
     * @throws IllegalStateException сбой судьи или пустой вердикт (fail-fast)
     */
    public double estimate(String question, String answer) {
        ConfidenceVerdict verdict = judgeService.judgeAnswer(question, answer);
        return verdict.score();
    }

    private static String round(double value) {
        return String.format(java.util.Locale.ROOT, "%.3f", value);
    }
}
