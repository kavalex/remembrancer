package kavalex.remembrancer.storage;

import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * Копирует дефолтные промпты из classpath в {@code workspace/prompts/} при первом
 * запуске (шаг 00-06, D-A3, DATA_MODEL §5).
 *
 * <p>Существующие файлы не перезаписываются (пользовательские правки сохраняются).
 * На этом шаге создаётся только {@code dialog.md}; остальные задачи — по мере разработки.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 200)
public class PromptInitializer {

    private static final Logger log = LoggerFactory.getLogger(PromptInitializer.class);

    /** LLM-задачи с дефолтным шаблоном на этом шаге (DATA_MODEL §5). */
    private static final List<String> TASKS = List.of("dialog");

    private static final String TEMPLATES_LOCATION = "prompts-templates/";

    private final WorkspaceInitializer workspaceInitializer;

    public PromptInitializer(WorkspaceInitializer workspaceInitializer) {
        this.workspaceInitializer = workspaceInitializer;
    }

    @PostConstruct
    public void init() {
        Path promptsDir = workspaceInitializer.getWorkspaceRoot().resolve("prompts");
        for (String task : TASKS) {
            Path target = promptsDir.resolve(task + ".md");
            if (Files.exists(target)) {
                log.debug("Промпт {} уже существует, не перезаписываем", target);
                continue;
            }
            ClassPathResource resource = new ClassPathResource(TEMPLATES_LOCATION + task + ".md");
            if (!resource.exists()) {
                log.warn("Шаблон промпта {} не найден в classpath", resource.getPath());
                continue;
            }
            try (InputStream in = resource.getInputStream()) {
                Files.copy(in, target);
                log.info("Создан дефолтный промпт {}", target);
            } catch (IOException e) {
                log.warn("Не удалось создать промпт {}: {}", target, e.getMessage());
            }
        }
    }
}
