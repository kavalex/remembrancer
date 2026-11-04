package kavalex.remembrancer.storage;

import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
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
 * Зависит от {@link WorkspaceInitializer} (инъекция конструктора задаёт порядок без
 * {@code @Order}).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PromptInitializer {

    /**
     * LLM-задачи с дефолтным шаблоном на этом шаге (DATA_MODEL §5).
     */
    private static final List<String> TASKS = List.of("dialog", "summarize", "guard", "confidence");

    private static final String TEMPLATES_LOCATION = "prompts-templates/";

    /**
     * Шаблоны знаний копируются в {@code workspace/knowledge/} (шаг 05-04),
     * чтобы пользователь мог их править без пересборки приложения.
     */
    private static final String KNOWLEDGE_LOCATION = "knowledge-templates/";
    private static final List<String> KNOWLEDGE_TEMPLATES =
            List.of("self", "tools", "repo", "general");

    private final WorkspaceInitializer workspaceInitializer;

    @PostConstruct
    public void init() {
        Path promptsDir = workspaceInitializer.getWorkspaceRoot().resolve("prompts");
        copyTemplates(TEMPLATES_LOCATION, promptsDir, TASKS);
        Path knowledgeDir = workspaceInitializer.getWorkspaceRoot().resolve("knowledge");
        copyTemplates(KNOWLEDGE_LOCATION, knowledgeDir, KNOWLEDGE_TEMPLATES);
    }

    private void copyTemplates(String location, Path targetDir, List<String> names) {
        for (String name : names) {
            Path target = targetDir.resolve(name + ".md");
            if (Files.exists(target)) {
                log.debug("Файл {} уже существует, не перезаписываем", target);
                continue;
            }
            ClassPathResource resource = new ClassPathResource(location + name + ".md");
            if (!resource.exists()) {
                log.warn("Шаблон {} не найден в classpath", resource.getPath());
                continue;
            }
            try (InputStream in = resource.getInputStream()) {
                Files.copy(in, target);
                log.info("Создан дефолтный файл {}", target);
            } catch (IOException e) {
                log.warn("Не удалось создать файл {}: {}", target, e.getMessage());
            }
        }
    }
}
