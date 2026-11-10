package kavalex.remembrancer.llm;

import kavalex.remembrancer.storage.PromptInitializer;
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
 * <p><b>Два источника текста (05-audit-55).</b> Канонические дефолты лежат в
 * {@code src/main/resources/prompts-templates/*.md} — их и материализует
 * {@link PromptInitializer#promptPath} (в том числе повторно, если файл удалили в ходе
 * сессии). Встроенные тексты в аргументе {@code fallback} — <b>последний рубеж</b>:
 * они срабатывают, только если файла нет и шаблон из classpath восстановить не удалось
 * (повреждённая сборка, каталог только для чтения). Поэтому они короткие и не обязаны
 * совпадать с каноническими шаблонами.
 *
 * <p><b>Порядок инициализации (05-audit-49, 05-audit-55).</b> Зависимость на
 * {@link PromptInitializer} — настоящая: путь к файлу берётся у него
 * ({@link PromptInitializer#promptPath}), поэтому контейнер не может создать загрузчик
 * раньше шаблонов. Ни {@code @DependsOn}, ни неиспользуемых параметров ради очерёдности.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PromptLoader {

    private final PromptInitializer promptInitializer;

    /**
     * Загружает промпт задачи.
     *
     * @param task     имя задачи без расширения ({@code dialog}, {@code summarize}, …)
     * @param fallback встроенный дефолт на случай отсутствия файла
     * @return содержимое файла либо {@code fallback}
     */
    public String load(String task, String fallback) {
        Path path = promptInitializer.promptPath(task);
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
