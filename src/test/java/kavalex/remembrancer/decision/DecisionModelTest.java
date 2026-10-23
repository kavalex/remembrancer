package kavalex.remembrancer.decision;

import kavalex.remembrancer.properties.RemembrancerProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Unit-тесты шага 03-01: разрешение пути к модели, fail-fast при её отсутствии/повреждении
 * и значения по умолчанию секции {@code remembrancer.decision}.
 *
 * <p>Не требует реальной ONNX-модели (её нет в git и на диске), поэтому тесты не зависят от
 * внешнего артефакта.
 */
class DecisionModelTest {

    @Test
    void open_missingFile_throwsIllegalStateExceptionWithHint(@TempDir Path tempDir) {
        Path missing = tempDir.resolve("model.onnx");

        IllegalStateException exception = assertThrows(IllegalStateException.class,
                () -> DecisionModel.open(missing, 1));

        String message = exception.getMessage();
        assertTrue(message.contains("GLiNER2.5-Decide"),
                "сообщение должно называть модель: " + message);
        assertTrue(message.contains(missing.toAbsolutePath().normalize().toString()),
                "сообщение должно содержать путь: " + message);
        assertTrue(message.contains("models/decision"),
                "сообщение должно содержать подсказку по размещению: " + message);
    }

    @Test
    void open_directory_throwsIllegalStateException(@TempDir Path tempDir) {
        IllegalStateException exception = assertThrows(IllegalStateException.class,
                () -> DecisionModel.open(tempDir, 1));

        assertTrue(exception.getMessage().contains("GLiNER2.5-Decide"));
        assertTrue(exception.getMessage().contains(tempDir.toAbsolutePath().normalize().toString()));
    }

    @Test
    void open_corruptFile_throwsIllegalStateException(@TempDir Path tempDir) throws IOException {
        Path corrupt = tempDir.resolve("model.onnx");
        Files.writeString(corrupt, "this is not a valid ONNX protobuf");

        assertThrows(IllegalStateException.class, () -> DecisionModel.open(corrupt, 1));
    }

    @Test
    void resolve_relativePath_resolvedAgainstWorkspace() {
        Path workspace = Path.of("/tmp/remembrancer-workspace");

        Path resolved = DecisionModel.resolve(workspace, "models/decision/model.onnx");

        assertEquals(Path.of("/tmp/remembrancer-workspace/models/decision/model.onnx"), resolved);
    }

    @Test
    void resolve_absolutePath_usedAsIs() {
        Path workspace = Path.of("/tmp/remembrancer-workspace");

        Path resolved = DecisionModel.resolve(workspace, "/opt/models/model.onnx");

        assertEquals(Path.of("/opt/models/model.onnx"), resolved);
    }

    @Test
    void properties_decisionDefaults() {
        RemembrancerProperties properties = new RemembrancerProperties();

        assertEquals("models/decision/model_fp16.onnx", properties.getDecision().getModelPath());
        assertEquals(1, properties.getDecision().getThreads());
    }
}
