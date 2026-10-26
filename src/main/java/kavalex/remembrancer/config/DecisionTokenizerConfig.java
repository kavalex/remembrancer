package kavalex.remembrancer.config;

import kavalex.remembrancer.decision.DecisionModel;
import kavalex.remembrancer.decision.DecisionTokenizer;
import kavalex.remembrancer.properties.RemembrancerProperties;
import kavalex.remembrancer.storage.WorkspaceInitializer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;

import java.nio.file.Path;

/**
 * Конфигурация DeBERTa-v3 токенизатора GLiNER2.5-Decide (шаг 03-02, ARCHITECTURE §20, ENGINEERING §2).
 *
 * <p>Бин ленивый ({@code @Lazy}): {@code tokenizer.json} — часть поставки модели (не в git, 03-01),
 * поэтому контекст не должен падать без неё. Загрузку и лог {@code tokenizer_load_ms} запускает
 * {@link DecisionTokenizerInitializer} — только если файл реально присутствует. Это сохраняет
 * {@code ./gradlew build} зелёным без поставки модели (отклонение зафиксировано в
 * {@code ralph/DECISIONS.md}).
 *
 * <p><b>Жизненный цикл (ENGINEERING §3.4):</b> {@link DecisionTokenizer} реализует
 * {@link AutoCloseable}; Spring вызывает {@code close()} при остановке контекста
 * (inferred destroy method) — DJL-токенизатор освобождает нативные ресурсы.
 */
@Configuration
public class DecisionTokenizerConfig {

    @Bean
    @Lazy
    DecisionTokenizer decisionTokenizer(WorkspaceInitializer workspaceInitializer, RemembrancerProperties properties) {
        RemembrancerProperties.Decision decision = properties.getDecision();
        Path tokenizerPath = DecisionModel.resolve(workspaceInitializer.getWorkspaceRoot(), decision.getTokenizerPath());
        return DecisionTokenizer.open(tokenizerPath);
    }
}
