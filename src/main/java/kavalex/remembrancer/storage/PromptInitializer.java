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
 * Копируются все задачи диалога ({@code dialog}, {@code summarize}, {@code guard},
 * {@code confidence}) и шаблоны знаний ({@code self}, {@code tools}, {@code repo},
 * {@code general}).
 *
 * <p><b>Fail-fast.</b> Отсутствие шаблона в classpath или ошибка записи — это дефект
 * поставки, а не пользовательская ситуация: слой инициализации обязан прервать старт
 * ({@link WorkspaceInitializer}, {@link FlywayRunner} ведут себя так же). Тихий WARN
 * здесь означал бы, что правки промптов пользователя молча игнорируются.
 *
 * <p>Зависит от {@link WorkspaceInitializer} (инъекция конструктора задаёт порядок без
 * {@code @Order}).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PromptInitializer {

    /**
     * Имя бина для {@code @DependsOn} в {@code ChatClientConfig}: строка в аннотации не
     * проверяется компилятором, поэтому переименование класса иначе ломало бы старт
     * молча (05-audit-25).
     */
    public static final String BEAN_NAME = "promptInitializer";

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
                throw new IllegalStateException(
                        "Шаблон " + resource.getPath() + " отсутствует в classpath — сборка повреждена");
            }
            try (InputStream in = resource.getInputStream()) {
                Files.copy(in, target);
                log.info("Создан дефолтный файл {}", target);
            } catch (IOException e) {
                throw new IllegalStateException(
                        "Не удалось создать файл " + target
                                + " — проверьте права на запись в каталог "
                                + target.getParent(), e);
            }
        }
    }
}
