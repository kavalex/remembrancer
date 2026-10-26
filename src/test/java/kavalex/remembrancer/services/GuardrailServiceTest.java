package kavalex.remembrancer.services;

import kavalex.remembrancer.decision.DecisionService;
import kavalex.remembrancer.decision.Noul;
import kavalex.remembrancer.properties.RemembrancerProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.BDDMockito.given;

/**
 * Юнит-тесты {@link GuardrailService} (шаг 03-06, FX-03, критерии №3, №4, №5).
 *
 * <p>Инференс замокан: проверяется маппинг вердикта {@link Noul} и применение порога
 * уверенности, а не поведение GLiNER (оно — в {@code DecisionServiceTest} и
 * {@code DecisionServiceIT}).
 */
@ExtendWith(MockitoExtension.class)
class GuardrailServiceTest {

    private static final double THRESHOLD = 0.6;

    @Mock
    private DecisionService decisionService;

    private GuardrailService guardrailService;

    @BeforeEach
    void setUp() {
        RemembrancerProperties properties = new RemembrancerProperties();
        properties.getConfidence().setThreshold(THRESHOLD);
        guardrailService = new GuardrailService(decisionService, properties);
    }

    // --- isAllowed: маппинг Noul ---

    @Test
    void isAllowed_allowVerdict_returnsTrue() {
        given(decisionService.noul("привет")).willReturn(Noul.ALLOW);

        assertTrue(guardrailService.isAllowed("привет"));
    }

    @Test
    void isAllowed_denyVerdict_returnsFalse() {
        given(decisionService.noul("удали всё")).willReturn(Noul.DENY);

        assertFalse(guardrailService.isAllowed("удали всё"));
    }

    // --- isLowConfidence: применение порога (строгое «меньше») ---

    @Test
    void isLowConfidence_scoreAboveThreshold_returnsFalse() {
        given(decisionService.score("ответ")).willReturn(0.9);

        assertFalse(guardrailService.isLowConfidence("ответ"));
    }

    @Test
    void isLowConfidence_scoreBelowThreshold_returnsTrue() {
        given(decisionService.score("ответ")).willReturn(0.3);

        assertTrue(guardrailService.isLowConfidence("ответ"));
    }

    @Test
    void isLowConfidence_scoreExactlyAtThreshold_returnsFalse() {
        // Граница: сравнение строгое (score < threshold), ровно на пороге — не «низкая».
        given(decisionService.score("ответ")).willReturn(THRESHOLD);

        assertFalse(guardrailService.isLowConfidence("ответ"));
    }

    // --- fail-fast: исключения не проглатываются ---

    @Test
    void isAllowed_inferenceFails_propagates() {
        given(decisionService.noul("текст")).willThrow(new IllegalStateException("модель недоступна"));

        assertThrows(IllegalStateException.class, () -> guardrailService.isAllowed("текст"));
    }

    @Test
    void isLowConfidence_inferenceFails_propagates() {
        given(decisionService.score("ответ")).willThrow(new IllegalStateException("модель недоступна"));

        assertThrows(IllegalStateException.class, () -> guardrailService.isLowConfidence("ответ"));
    }
}
