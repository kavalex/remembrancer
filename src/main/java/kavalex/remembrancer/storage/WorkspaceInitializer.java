package kavalex.remembrancer.storage;

import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Создаёт корень workspace и поддиректории при старте (шаг 00-03).
 *
 * <p>Корень по умолчанию — {@code ~/.remembrancer} (ralph/PROMPT.md, D-ALL-IN-SQLITE);
 * переопределяется свойством {@code remembrancer.workspace} (application.yml, шаг 00-06).
 *
 * <p>{@code remembrancer.db} здесь <b>не создаётся</b> — файл появляется при первом
 * открытии соединения SQLite. Файлы внутри {@code prompts/} создаёт шаг 00-06.
 * При ошибке — ERROR и прерывание старта (D-FAIL-FAST, до splash screen).
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class WorkspaceInitializer {

    private static final Logger log = LoggerFactory.getLogger(WorkspaceInitializer.class);

    /** Мягкий порог: WARN, если свободно меньше 1 ГБ. */
    private static final long LOW_DISK_THRESHOLD_BYTES = 1024L * 1024 * 1024;

    private static final String[] SUBDIRECTORIES = {
            "archives", "prompts", "generated", "scratch", "logs", "logs/external"
    };

    private final Path workspaceRoot;

    public WorkspaceInitializer(
            @Value("${remembrancer.workspace:${user.home}/.remembrancer}") String workspaceRoot) {
        this.workspaceRoot = Path.of(workspaceRoot).toAbsolutePath().normalize();
    }

    @PostConstruct
    void initialize() {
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
        return workspaceRoot;
    }

    /** {@code ~/.remembrancer/remembrancer.db}; файл создаёт SQLite при первом соединении. */
    public Path getDbPath() {
        return workspaceRoot.resolve("remembrancer.db");
    }
}
