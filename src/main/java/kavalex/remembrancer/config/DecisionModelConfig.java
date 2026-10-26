package kavalex.remembrancer.config;

import kavalex.remembrancer.decision.DecisionModel;
import kavalex.remembrancer.properties.RemembrancerProperties;
import kavalex.remembrancer.storage.WorkspaceInitializer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;

import java.nio.file.Path;

/**
 * Конфигурация ONNX-модели GLiNER2.5-Decide (шаг 03-01, ARCHITECTURE §20, ENGINEERING §2).
 *
 * <p>Бин — обёртка {@link DecisionModel}, а не сырой {@code OrtSession}: вендорные типы
 * {@code ai.onnxruntime.*} не выставляются наружу (ENGINEERING §1).
 *
 * <p>Бин ленивый ({@code @Lazy}): модель ≈832 МБ не должна грузиться при каждом поднятии
 * контекста. Загрузку и warm-up запускает {@link DecisionModelInitializer} — только если
 * файл модели реально присутствует. Это сохраняет {@code ./gradlew build} зелёным без модели
 * (отклонение зафиксировано в {@code ralph/DECISIONS.md}).
 *
 * <p><b>Жизненный цикл (ENGINEERING §3.4):</b> {@link DecisionModel} реализует
 * {@link AutoCloseable}, поэтому Spring вызывает {@code close()} при остановке контекста
 * (inferred destroy method для бина-фабрики) — нативный {@code OrtSession} освобождается.
 */
@Configuration
public class DecisionModelConfig {

    @Bean
    @Lazy
    DecisionModel decisionModel(WorkspaceInitializer workspaceInitializer, RemembrancerProperties properties) {
        RemembrancerProperties.Decision decision = properties.getDecision();
        Path modelPath = DecisionModel.resolve(workspaceInitializer.getWorkspaceRoot(), decision.getModelPath());
        return DecisionModel.open(modelPath, decision.getThreads());
    }
}
