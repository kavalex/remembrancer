package kavalex.remembrancer.llm;

import kavalex.remembrancer.storage.WorkspaceInitializer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Чтение системного промпта задачи из {@code workspace/prompts/<task>.md} (D-A3).
 *
 * <p>Пользователь правит промпты без пересборки приложения. Если файла нет или он
 * нечитаем — используется встроенная заготовка и пишется предупреждение: приложение
 * продолжает работу с дефолтом (диагностика не должна ронять нормальный старт).
 *
 * <p>Это <b>осознанно</b> расходится с fail-fast слоя инициализации
 * ({@code PromptInitializer}): отсутствие шаблона в classpath — дефект поставки, а
 * здесь пользователь мог удалить или испортить файл в своём workspace, и такой случай
 * не должен превращаться в отказ старта.
 *
 * <p>Выделено из {@code ChatClientConfig}, где чтение дублировалось для диалога и
 * суммаризации; судья добавляет ещё два промпта.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PromptLoader {

    private static final String PROMPTS_DIR = "prompts";

    private final WorkspaceInitializer workspaceInitializer;

    /**
     * Загружает промпт задачи.
     *
     * @param task     имя задачи без расширения ({@code dialog}, {@code summarize}, …)
     * @param fallback встроенный дефолт на случай отсутствия файла
     * @return содержимое файла либо {@code fallback}
     */
    public String load(String task, String fallback) {
        Path path = workspaceInitializer.getWorkspaceRoot().resolve(PROMPTS_DIR).resolve(task + ".md");
        if (Files.isRegularFile(path)) {
            try {
                return Files.readString(path, StandardCharsets.UTF_8);
            } catch (IOException e) {
                log.warn("Не удалось прочитать промпт {}: {}", path, e.getMessage());
            }
        }
        log.warn("Промпт {} не найден, используется встроенный дефолт", path);
        return fallback;
    }
}
