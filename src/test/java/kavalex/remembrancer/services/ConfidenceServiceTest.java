package kavalex.remembrancer.services;

import kavalex.remembrancer.llm.ConfidenceVerdict;
import kavalex.remembrancer.llm.JudgeService;
import kavalex.remembrancer.properties.RemembrancerProperties;
import kavalex.remembrancer.properties.TestProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

/**
 * Тесты {@link ConfidenceService}: порог уверенности поверх LLM-судьи
 * (WF-21 точка №10, шаг 03-refocus/03).
 */
@ExtendWith(MockitoExtension.class)
class ConfidenceServiceTest {

    private static final String QUESTION = "Когда встреча?";
    private static final String ANSWER = "Завтра в 10:00.";

    @Mock
    private JudgeService judgeService;

    private static RemembrancerProperties properties(double threshold) {
        return TestProperties.withConfidenceThreshold(threshold);
    }

    @Test
    void scoreAboveThreshold_isNotLowConfidence() {
        when(judgeService.judgeAnswer(QUESTION, ANSWER))
                .thenReturn(new ConfidenceVerdict(0.9, "опирается на диалог"));
        ConfidenceService service = new ConfidenceService(judgeService, properties(0.6));

        assertFalse(service.isLowConfidence(QUESTION, ANSWER));
    }

    @Test
    void scoreBelowThreshold_isLowConfidence() {
        when(judgeService.judgeAnswer(QUESTION, ANSWER))
                .thenReturn(new ConfidenceVerdict(0.2, "выдумка"));
        ConfidenceService service = new ConfidenceService(judgeService, properties(0.6));

        assertTrue(service.isLowConfidence(QUESTION, ANSWER));
    }

    @Test
    void scoreExactlyAtThreshold_isNotLowConfidence() {
        when(judgeService.judgeAnswer(QUESTION, ANSWER))
                .thenReturn(new ConfidenceVerdict(0.6, "на границе"));
        ConfidenceService service = new ConfidenceService(judgeService, properties(0.6));

        assertFalse(service.isLowConfidence(QUESTION, ANSWER), "сравнение строгое: score < threshold");
    }

    @Test
    void estimate_returnsJudgeScore() {
        when(judgeService.judgeAnswer(QUESTION, ANSWER))
                .thenReturn(new ConfidenceVerdict(0.42, "частично"));
        ConfidenceService service = new ConfidenceService(judgeService, properties(0.6));

        assertEquals(0.42, service.estimate(QUESTION, ANSWER), 1e-9);
    }

    @Test
    void judgeFailure_propagatesFailFast() {
        when(judgeService.judgeAnswer(anyString(), anyString()))
                .thenThrow(new IllegalStateException("модель недоступна"));
        ConfidenceService service = new ConfidenceService(judgeService, properties(0.6));

        assertThrows(IllegalStateException.class, () -> service.isLowConfidence(QUESTION, ANSWER));
    }
}
