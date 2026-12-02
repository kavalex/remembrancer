package kavalex.remembrancer.storage;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * Вторая фаза восстановления профиля: применение подготовленного плана до открытия
 * первого соединения с БД (шаг F4 фундамента переноса).
 *
 * <p>Класс живёт в {@code storage} по требованию матрицы слоёв: применять план должен
 * {@link WorkspaceInitializer}, а слой {@code Storage} не имеет права обращаться к
 * {@code services}. Поэтому разбор JSON тоже локальный — настройки Jackson здесь
 * минимальные и не пересекаются с {@code config/JacksonConfig}: тот обслуживает
 * доменные архивы, этот — опись профиля, которая читается до подъёма контекста.
 *
 * <p><b>Порядок важен.</b> Сначала текущая БД копируется в
 * {@code workspace-backup-<timestamp>/} <b>вместе с {@code -wal} и {@code -shm}</b>.
 * Если оставить старый WAL рядом с новой БД, SQLite применит его к чужому файлу и
 * повредит данные. Только после резервной копии выполняется замена.
 *
 * <p>Замена идёт через временный файл {@code .new} и атомарное перемещение в пределах
 * одной файловой системы: при сбое посередине целевой файл остаётся целым, а копия
 * лежит в каталоге резервных копий.
 */
@Slf4j
@Component
public class RestoreApplier {

    private static final DateTimeFormatter BACKUP_STAMP =
            DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneOffset.UTC);

    /** Суффиксы файлов SQLite, которые обязаны переезжать вместе с БД. */
    private static final List<String> SQLITE_SIDECARS = List.of("-wal", "-shm");

    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();
    private final Clock clock;

    public RestoreApplier(Clock clock) {
        this.clock = clock;
    }

    /**
     * Есть ли подготовленный план восстановления.
     *
     * @param workspaceRoot корень workspace
     */
    public boolean hasPendingRestore(Path workspaceRoot) {
        return Files.isRegularFile(planFile(workspaceRoot));
    }

    /**
     * Применяет план, если он есть, и удаляет каталог восстановления.
     *
     * @param workspaceRoot корень workspace
     * @return {@code true}, если восстановление было применено
     */
    public boolean applyIfPending(Path workspaceRoot) {
        if (!hasPendingRestore(workspaceRoot)) {
            return false;
        }
        RestorePlan plan = readPlan(workspaceRoot);
        Path restoreDir = WorkspaceLayout.restoreDirectory(workspaceRoot);
        Path stagedRoot = restoreDir.resolve(plan.stagedDir() == null
                ? RestorePlan.STAGED_DIRECTORY
                : plan.stagedDir());

        Path backupDir = backupCurrentDatabase(workspaceRoot);
        log.info("Восстановление профиля: текущая БД сохранена в {}", backupDir);

        for (RestorePlan.Component component : safeComponents(plan)) {
            apply(workspaceRoot, stagedRoot, component);
        }

        deleteRecursively(restoreDir);
        log.info("Восстановление профиля применено: компонентов {}", safeComponents(plan).size());
        return true;
    }

    /** Резервная копия текущей БД для восстановления, если применение упадёт. */
    public Path backupCurrentDatabase(Path workspaceRoot) {
        Path backupDir = WorkspaceLayout.backupsDirectory(workspaceRoot)
                .resolve("workspace-backup-" + BACKUP_STAMP.format(Instant.now(clock)));
        try {
            Files.createDirectories(backupDir);
            Path db = workspaceRoot.resolve(WorkspaceLayout.DB_FILE);
            if (Files.exists(db)) {
                Files.copy(db, backupDir.resolve(WorkspaceLayout.DB_FILE),
                        StandardCopyOption.REPLACE_EXISTING);
            }
            for (String suffix : SQLITE_SIDECARS) {
                Path sidecar = workspaceRoot.resolve(WorkspaceLayout.DB_FILE + suffix);
                if (Files.exists(sidecar)) {
                    Files.copy(sidecar, backupDir.resolve(WorkspaceLayout.DB_FILE + suffix),
                            StandardCopyOption.REPLACE_EXISTING);
                }
            }
        } catch (IOException e) {
            throw new IllegalStateException(
                    "Не удалось сохранить текущую БД перед восстановлением: " + backupDir, e);
        }
        return backupDir;
    }

    private void apply(Path workspaceRoot, Path stagedRoot, RestorePlan.Component component) {
        WorkspaceLayout.Role role = parseRole(component.role());
        if (role == null) {
            log.warn("Неизвестная роль {} у компонента {} — пропускаем",
                    component.role(), component.path());
            return;
        }
        Optional<Path> target = WorkspaceLayout.resolvePortable(workspaceRoot, component.path());
        if (target.isEmpty()) {
            log.warn("Небезопасный путь в плане восстановления: {} — пропускаем", component.path());
            return;
        }
        Path source = stagedRoot.resolve(component.staged() == null
                ? component.path()
                : component.staged());
        if (!Files.exists(source)) {
            log.warn("В плане указан отсутствующий файл {} — пропускаем", source);
            return;
        }
        switch (role.restoreMode()) {
            case REPLACE -> replace(target.get(), source);
            case MERGE -> merge(target.get(), source);
            case IGNORE -> log.debug("Роль {} не восстанавливается: {}", role, component.path());
        }
    }

    private void replace(Path target, Path source) {
        try {
            if (Files.isDirectory(source)) {
                copyTree(source, target, true);
                return;
            }
            Files.createDirectories(target.getParent());
            Path temp = target.resolveSibling(target.getFileName() + ".new");
            Files.copy(source, temp, StandardCopyOption.REPLACE_EXISTING);
            if (WorkspaceLayout.DB_FILE.equals(target.getFileName().toString())) {
                removeSidecars(target);
            }
            Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
            log.info("Компонент заменён: {}", target.getFileName());
        } catch (IOException e) {
            throw new UncheckedIOException("Не удалось заменить " + target, e);
        }
    }

    private void merge(Path target, Path source) {
        try {
            if (Files.isDirectory(source)) {
                copyTree(source, target, false);
                return;
            }
            if (Files.exists(target)) {
                log.debug("Файл {} уже есть — не перезаписываем", target);
                return;
            }
            Files.createDirectories(target.getParent());
            Files.copy(source, target);
        } catch (IOException e) {
            throw new UncheckedIOException("Не удалось слить " + target, e);
        }
    }

    /**
     * Копирует дерево.
     *
     * @param overwrite {@code true} — заменять файлы, {@code false} — только добавлять
     */
    private void copyTree(Path source, Path target, boolean overwrite) throws IOException {
        Files.createDirectories(target);
        try (Stream<Path> walk = Files.walk(source)) {
            for (Path path : walk.toList()) {
                Path destination = target.resolve(source.relativize(path).toString());
                if (Files.isDirectory(path)) {
                    Files.createDirectories(destination);
                } else if (overwrite) {
                    Files.copy(path, destination, StandardCopyOption.REPLACE_EXISTING);
                } else if (!Files.exists(destination)) {
                    Files.copy(path, destination);
                }
            }
        }
    }

    private void removeSidecars(Path dbFile) {
        for (String suffix : SQLITE_SIDECARS) {
            try {
                Files.deleteIfExists(dbFile.resolveSibling(dbFile.getFileName() + suffix));
            } catch (IOException e) {
                log.warn("Не удалось удалить {}: {}", suffix, e.getMessage());
            }
        }
    }

    private RestorePlan readPlan(Path workspaceRoot) {
        try {
            return objectMapper.readValue(planFile(workspaceRoot).toFile(), RestorePlan.class);
        } catch (IOException e) {
            throw new IllegalStateException(
                    "Не удалось прочитать план восстановления: " + planFile(workspaceRoot), e);
        }
    }

    private static Path planFile(Path workspaceRoot) {
        return WorkspaceLayout.restoreDirectory(workspaceRoot).resolve(RestorePlan.FILE_NAME);
    }

    private static List<RestorePlan.Component> safeComponents(RestorePlan plan) {
        return plan.components() == null ? List.of() : plan.components();
    }

    private static WorkspaceLayout.Role parseRole(String role) {
        if (role == null || role.isBlank()) {
            return null;
        }
        try {
            return WorkspaceLayout.Role.valueOf(role);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static void deleteRecursively(Path directory) {
        if (!Files.exists(directory)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(directory)) {
            for (Path path : walk.sorted(java.util.Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        } catch (IOException e) {
            log.warn("Не удалось удалить каталог восстановления {}: {}",
                    directory, e.getMessage());
        }
    }
}
