package kavalex.remembrancer.config;

import kavalex.remembrancer.decision.DecisionModel;
import kavalex.remembrancer.properties.RemembrancerProperties;
import kavalex.remembrancer.storage.WorkspaceInitializer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Инициализация GLiNER2.5-Decide при старте (шаг 03-01, ENGINEERING §3.4).
 *
 * <p>Выполняется после подъёма контекста и создаёт workspace:
 * <ol>
 *     <li>кладёт {@code README.md} с инструкцией скачивания в
 *         {@code <workspace>/models/decision/} (шаблон из classpath; перезаписывает при отличии);</li>
 *     <li>если {@code model_fp16.onnx} присутствует — запрашивает ленивый бин
 *         {@link DecisionModel}, прогревает его и логирует измерения;</li>
 *     <li>если файла нет — WARN и откладывает критичность на pre-flight (Phase 6).</li>
 * </ol>
 *
 * <p>Оркестрация вынесена из {@code @PostConstruct} в {@code ApplicationRunner} (ENGINEERING
 * §3.4). Бин модели запрашивается через {@link ObjectProvider}, чтобы не форсировать его
 * создание при отсутствии файла.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DecisionModelInitializer implements ApplicationRunner {

    private static final String MODELS_DIR = "models/decision";
    private static final String README_RESOURCE = "models/decision/README.md";

    private final WorkspaceInitializer workspaceInitializer;
    private final RemembrancerProperties properties;
    private final ObjectProvider<DecisionModel> decisionModelProvider;

    @Override
    public void run(ApplicationArguments args) {
        Path modelsDir = workspaceInitializer.getWorkspaceRoot().resolve(MODELS_DIR);
        copyReadme(modelsDir);

        Path modelPath = DecisionModel.resolve(workspaceInitializer.getWorkspaceRoot(),
                properties.getDecision().getModelPath());
        if (!Files.isRegularFile(modelPath)) {
            log.warn("Модель GLiNER2.5-Decide не найдена: {}. Загрузка отложена; "
                            + "критичность проверяется pre-flight (Phase 6). Инструкция: {}",
                    modelPath, modelsDir.resolve("README.md"));
            return;
        }

        DecisionModel model = decisionModelProvider.getIfAvailable();
        if (model == null) {
            log.warn("Бин DecisionModel недоступен, загрузка модели пропущена");
            return;
        }
        DecisionModel.WarmUp warmUp = model.warmUp();
        log.info("GLiNER2.5-Decide готова: path={}, {}", modelPath, warmUp);
    }

    /**
     * Копирует README из classpath в каталог модели; перезаписывает, если содержимое отличается.
     */
    private void copyReadme(Path modelsDir) {
        try {
            Files.createDirectories(modelsDir);
        } catch (IOException e) {
            log.warn("Не удалось создать каталог {}: {}", modelsDir, e.getMessage());
            return;
        }
        Path target = modelsDir.resolve("README.md");
        ClassPathResource resource = new ClassPathResource(README_RESOURCE);
        if (!resource.exists()) {
            log.warn("Шаблон {} не найден в classpath", resource.getPath());
            return;
        }
        try (InputStream in = resource.getInputStream()) {
            byte[] template = in.readAllBytes();
            if (Files.exists(target) && java.util.Arrays.equals(Files.readAllBytes(target), template)) {
                return;
            }
            Files.write(target, template);
            log.info("Обновлена инструкция по модели: {}", target);
        } catch (IOException e) {
            log.warn("Не удалось создать {}: {}", target, e.getMessage());
        }
    }
}
