package kavalex.remembrancer.decision;

import kavalex.remembrancer.RemembrancerConfig;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Интеграционный тест шага 03-01: загрузка ONNX-модели и warm-up.
 *
 * <p>Модель ≈832 МБ (fp16-граф + внешние веса) отсутствует в git; тест пропускается при её
 * отсутствии и падает при {@code -Dremembrancer.require-decision-model=true}. Путь к модели:
 * {@code -Dremembrancer.test.decision-workspace=<каталог>}; рабочая БД теста остаётся в
 * {@code build/step-0301-workspace}.
 */
@SpringBootTest(classes = RemembrancerConfig.class)
class DecisionModelIT {

    private static final Path TEST_WORKSPACE = Path.of("build/step-0301-workspace").toAbsolutePath().normalize();

    private static Path workspace() {
        String override = System.getProperty("remembrancer.test.decision-workspace");
        return override == null
                ? Path.of("build/step-0301-workspace").toAbsolutePath().normalize()
                : Path.of(override).toAbsolutePath().normalize();
    }

    private static Path modelPath() {
        return workspace().resolve("models/decision/model_fp16.onnx");
    }

    private static Path modelDataPath() {
        return workspace().resolve("models/decision/model_fp16.onnx_data");
    }

    private static Path tokenizerPath() {
        return workspace().resolve("models/decision/tokenizer.json");
    }

    @DynamicPropertySource
    static void decisionProperties(DynamicPropertyRegistry registry) {
        registry.add("remembrancer.workspace", TEST_WORKSPACE::toString);
        registry.add("remembrancer.decision.model-path", () -> modelPath().toAbsolutePath().toString());
        registry.add("remembrancer.decision.tokenizer-path", () -> tokenizerPath().toAbsolutePath().toString());
    }

    @Autowired
    private ObjectProvider<DecisionModel> decisionModelProvider;

    @BeforeAll
    static void requireModel() {
        boolean present = Files.isRegularFile(modelPath())
                && Files.isRegularFile(modelDataPath())
                && Files.isRegularFile(tokenizerPath());
        String message = "GLiNER2.5-Decide отсутствует в " + workspace()
                + " (нужны model_fp16.onnx, model_fp16.onnx_data, tokenizer.json)";
        if (Boolean.parseBoolean(System.getProperty("remembrancer.require-decision-model", "false"))) {
            assertTrue(present, message);
        } else {
            Assumptions.assumeTrue(present, message);
        }
    }

    @Test
    void decisionModel_loadsWarmUpAndExposesIo() {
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
        assertTrue(warmUp.inputNames().contains("marker_positions"),
                "вход marker_positions присутствует: " + warmUp.inputNames());
        assertTrue(warmUp.outputNames().contains("logits"),
                "выход logits присутствует: " + warmUp.outputNames());
        assertTrue(warmUp.inputShapes().contains("input_ids"), "форма входа input_ids зафиксирована");
        assertTrue(warmUp.heapMb() > 0, "память после прогрева зафиксирована");
    }
}
