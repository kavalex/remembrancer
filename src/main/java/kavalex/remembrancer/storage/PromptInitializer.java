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

    /**
     * Возвращает путь к файлу промпта задачи и, если файла нет, материализует шаблон.
     *
     * <p><b>Зачем этот метод (05-audit-55).</b> Раньше {@code PromptLoader} держал
     * зависимость на этот бин мёртвым полем — только чтобы контейнер создал шаблоны
     * раньше. Порядок это гарантировало, но зависимость была фиктивной: удаление «мусора»
     * сломало бы инициализацию. Теперь загрузчик действительно спрашивает здесь путь,
     * то есть порядок выражен данными, а не намерением.
     *
     * <p>Отличие от {@link #init}: там отсутствие шаблона в classpath — дефект поставки
     * и повод прервать старт. Здесь файл мог быть удалён пользователем уже в рабочей
     * сессии; такой случай не должен ронять приложение, поэтому ошибка копирования
     * только логируется, а вызывающий получает путь и уходит на встроенный дефолт.
     *
     * @param task имя задачи без расширения ({@code dialog}, {@code summarize}, …)
     * @return путь к файлу промпта; файл может отсутствовать, если шаблона нет
     */
    public Path promptPath(String task) {
        Path promptsDir = workspaceInitializer.getWorkspaceRoot().resolve("prompts");
        Path target = promptsDir.resolve(task + ".md");
        if (Files.isRegularFile(target) || !TASKS.contains(task)) {
            return target;
        }
        try {
            copyTemplates(TEMPLATES_LOCATION, promptsDir, List.of(task));
        } catch (IllegalStateException e) {
            log.warn("Не удалось восстановить шаблон промпта {}: {}", target, e.getMessage());
        }
        return target;
    }

    private void copyTemplates(String location, Path targetDir, List<String> names) {
        try {
            // Каталог создаём здесь же: слой не должен зависеть от того, что кто-то
            // снаружи успел его подготовить (05-audit-55).
            Files.createDirectories(targetDir);
        } catch (IOException e) {
            throw new IllegalStateException(
                    "Не удалось создать каталог " + targetDir
                            + " — проверьте права на запись", e);
        }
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
