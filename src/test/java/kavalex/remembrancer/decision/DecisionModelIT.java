package kavalex.remembrancer.decision;

import kavalex.remembrancer.RemembrancerConfig;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Интеграционный тест шага 03-01: загрузка ONNX-модели и warm-up.
 *
 * <p>Модель ≈832 МБ отсутствует в git и на CI, поэтому тест честно пропускается
 * ({@link Assumptions#assumeTrue}), когда {@code model.onnx} не найден. При наличии модели
 * проверяет, что сессия загружена, warm-up выполнен и IO сессии соответствует ожидаемому
 * (входы {@code input_ids} и {@code attention_mask}).
 */
@SpringBootTest(classes = RemembrancerConfig.class,
        properties = "remembrancer.workspace=build/step-0301-workspace")
class DecisionModelIT {

    private static final Path WORKSPACE = Path.of("build/step-0301-workspace").toAbsolutePath().normalize();

    private static final Path MODEL = WORKSPACE.resolve("models/decision/model.onnx");

    @Autowired
    private ObjectProvider<DecisionModel> decisionModelProvider;

    @Test
    void decisionModel_loadsWarmUpAndExposesIo() {
        Assumptions.assumeTrue(Files.isRegularFile(MODEL),
                "GLiNER2.5-Decide model.onnx отсутствует: " + MODEL);

        DecisionModel model = decisionModelProvider.getIfAvailable();

        assertNotNull(model, "бин DecisionModel создан при наличии файла модели");
        DecisionModel.WarmUp warmUp = model.warmUp();

        assertNotNull(warmUp, "warm-up вернул измерения");
        assertTrue(warmUp.loadMs() >= 0, "load_ms зафиксирован");
        assertTrue(warmUp.warmUpMs() > 0, "warm-up занял положительное время");
        assertTrue(warmUp.latencyP50Ms() > 0, "медианная задержка положительна после warm-up");
        assertFalse(warmUp.inputNames().isEmpty(), "имена входов получены");
        assertFalse(warmUp.outputNames().isEmpty(), "имена выходов получены");
        assertTrue(warmUp.inputNames().contains("input_ids"), "вход input_ids присутствует: " + warmUp.inputNames());
        assertTrue(warmUp.inputNames().contains("attention_mask"),
                "вход attention_mask присутствует: " + warmUp.inputNames());
        assertTrue(warmUp.inputShapes().contains("input_ids"), "форма входа input_ids зафиксирована");
        assertTrue(warmUp.heapMb() > 0, "память после прогрева зафиксирована");
    }
}
