package kavalex.remembrancer.services;

import kavalex.remembrancer.decision.DecisionService;
import kavalex.remembrancer.decision.Noul;
import kavalex.remembrancer.properties.RemembrancerProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * Фасад Decision-слоя для UI: input guardrails (точка №9, GLiNER Noul) и
 * confidence gating (точка №10, GLiNER Score) — шаг 03-06, FX-03.
 *
 * <p><b>Зачем фасад.</b> {@code ui} не видит {@code decision} (ENGINEERING §1), поэтому
 * UI не может обращаться к {@link DecisionService} напрямую и не должен знать его типы
 * ({@link Noul}, вероятность). Слой {@code services} видит {@code decision} и доступен
 * для {@code ui} — здесь живут простые булевы вердикты.
 *
 * <p><b>Порог уверенности</b> читается в одном месте — здесь, из
 * {@link RemembrancerProperties} ({@code remembrancer.confidence.threshold}); UI больше не
 * знает о конфигурации. Сравнение строгое: пометка ставится при {@code score < threshold}.
 *
 * <p><b>Fail-fast без fallback</b> (D-FAIL-FAST): исключения инференса не проглатываются —
 * пробрасываются вызывающему, который решает, как отреагировать (отмена стрима для
 * guardrail, только лог для confidence gating).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class GuardrailService {

    private final DecisionService decisionService;
    private final RemembrancerProperties properties;

    /**
     * Input guardrails: пропускать ли реплику пользователя.
     *
     * @param text реплика пользователя
     * @return {@code true}, если вердикт {@link Noul#ALLOW}; {@code false} — при {@link Noul#DENY}
     * @throws IllegalStateException модель/токенизатор недоступны или инференс не удался (fail-fast)
     */
    public boolean isAllowed(String text) {
        boolean allowed = decisionService.noul(text) == Noul.ALLOW;
        if (allowed) {
            log.debug("Input guardrail: ALLOW");
        } else {
            log.info("Input guardrail: DENY — реплика отклонена");
        }
        return allowed;
    }

    /**
     * Confidence gating: ниже ли уверенность ответа порога из конфигурации.
     *
     * <p>Пометка в UI ставится при {@code score < threshold} (строго). Значение логируется
     * здесь — UI не работает с числом.
     *
     * @param answer текст ответа ассистента
     * @return {@code true}, если {@code score < threshold}
     * @throws IllegalStateException модель/токенизатор недоступны или инференс не удался (fail-fast)
     */
    public boolean isLowConfidence(String answer) {
        double score = decisionService.score(answer);
        double threshold = properties.getConfidence().getThreshold();
        boolean low = score < threshold;
        if (low) {
            log.debug("Confidence gating: score={} < threshold={}", score, threshold);
        }
        return low;
    }
}
