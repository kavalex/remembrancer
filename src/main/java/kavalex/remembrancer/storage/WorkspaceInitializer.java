package kavalex.remembrancer.storage;

import jakarta.annotation.PostConstruct;
import kavalex.remembrancer.properties.RemembrancerProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * Создаёт корень workspace и поддиректории при старте (шаг 00-03).
 *
 * <p>Корень берётся из {@link RemembrancerProperties#workspace()} — единственный
 * источник дефолта ({@code application.yml}, ENGINEERING §3.3), по умолчанию
 * {@code ~/.remembrancer} (ralph/PROMPT.md, D-ALL-IN-SQLITE).
 *
 * <p>{@code remembrancer.db} здесь <b>не создаётся</b> — файл появляется при первом
 * открытии соединения SQLite. Файлы внутри {@code prompts/} создаёт
 * {@link PromptInitializer}. Создание директорий остаётся в {@code @PostConstruct}:
 * это предусловие для {@link SqliteVecDataSource}, чей пул открывает соединение при
 * создании бина. При ошибке — ERROR и прерывание старта (D-FAIL-FAST).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class WorkspaceInitializer {

    /**
     * Мягкий порог: WARN, если свободно меньше 1 ГБ.
     */
    private static final long LOW_DISK_THRESHOLD_BYTES = 1024L * 1024 * 1024;

    private static final String[] SUBDIRECTORIES = {
            "archives", "prompts", "generated", "scratch", "logs", "logs/external", "knowledge"
    };

    private final RemembrancerProperties properties;

    @PostConstruct
    void initialize() {
        Path workspaceRoot = getWorkspaceRoot();

        try {
            for (String subdirectory : SUBDIRECTORIES) {
                Files.createDirectories(workspaceRoot.resolve(subdirectory));
            }
        } catch (IOException e) {
            fail("Не удалось создать workspace " + workspaceRoot, e);
        }

        if (!Files.isWritable(workspaceRoot)) {
            fail("Нет прав на запись в workspace " + workspaceRoot, null);
        }

        try {
            long usableBytes = Files.getFileStore(workspaceRoot).getUsableSpace();
            if (usableBytes <= 0) {
                fail("Диск заполнен: " + workspaceRoot, null);
            }
            if (usableBytes < LOW_DISK_THRESHOLD_BYTES) {
                log.warn("Мало свободного места в workspace: {} ГБ (< 1 ГБ)",
                        String.format("%.1f", usableBytes / (1024.0 * 1024 * 1024)));
            }
        } catch (IOException e) {
            log.warn("Не удалось определить свободное место в workspace: {}", e.toString());
        }
    }

    private void fail(String message, Exception cause) {
        log.error(message);
        throw new IllegalStateException(message, cause);
    }

    public Path getWorkspaceRoot() {
        return Path.of(properties.workspace()).toAbsolutePath().normalize();
    }

    /**
     * {@code ~/.remembrancer/remembrancer.db}; файл создаёт SQLite при первом соединении.
     */
    public Path getDbPath() {
        return getWorkspaceRoot().resolve("remembrancer.db");
    }

    /**
     * Файл ONNX-модели NLI, если он установлен (фаза 7).
     *
     * <p>Модель не входит в сборку — она кладётся в {@code <workspace>/models/}
     * (папка не под git). Ищутся оба варианта: отдельная подпапка {@code nli/} и
     * модели прямо в {@code models/}.
     *
     * @return путь к модели или {@link Optional#empty()}, если модель не установлена
     */
    public Optional<Path> nliModelFile() {
        Path models = getWorkspaceRoot().resolve("models");
        List<Path> candidates = List.of(
                models.resolve("nli"),
                models);
        for (Path directory : candidates) {
            if (!Files.isDirectory(directory)) {
                continue;
            }
            try (Stream<Path> files = Files.list(directory)) {
                Optional<Path> model = files
                        .filter(path -> path.getFileName().toString().endsWith(".onnx"))
                        .findFirst();
                if (model.isPresent()) {
                    return model;
                }
            } catch (IOException e) {
                log.warn("Не удалось прочитать каталог моделей {}: {}", directory, e.getMessage());
            }
        }
        return Optional.empty();
    }
}
