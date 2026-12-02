package kavalex.remembrancer.services;

import com.fasterxml.jackson.databind.ObjectMapper;
import kavalex.remembrancer.storage.RestorePlan;
import kavalex.remembrancer.storage.VecExtensionLoader;
import kavalex.remembrancer.storage.WorkspaceInitializer;
import kavalex.remembrancer.storage.WorkspaceLayout;
import kavalex.remembrancer.storage.WorkspaceManifest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Первая фаза восстановления профиля: проверка архива и подготовка плана (шаг F3).
 *
 * <p>Заменить {@code remembrancer.db} под открытыми соединениями нельзя, поэтому
 * восстановление разведено на две фазы. Здесь — всё, что можно сделать на работающем
 * приложении: проверить манифест, контрольные суммы и версию схемы, распаковать файлы
 * в {@code .restore/} и записать план. Применение выполняет
 * {@link kavalex.remembrancer.storage.RestoreApplier} при следующем старте, до открытия
 * первого соединения.
 *
 * <p><b>Почему после подготовки приложение обязано завершиться.</b> Между фазами
 * пользователь продолжает работать, а его сообщения пишутся в текущую БД. При
 * следующем старте текущая БД уезжает в резервную копию, а восстановленный профиль её
 * заменяет — всё, сделанное после подготовки, было бы потеряно молча. Поэтому
 * вызывающая сторона завершает приложение сразу после {@link #prepare(Path, boolean)},
 * а сама команда запрещена при активной сессии и непустой очереди.
 *
 * <p>Проверка БД идёт с загруженным {@code vec0}: недостаточно «открыть SQLite» —
 * битая таблица {@code vec_embeddings} иначе всплыла бы уже после замены файла.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RestoreService {

    /** Причина отказа: архив не является профилем Remembrancer. */
    public static final String ERROR_NOT_A_PROFILE = "restore.error.notAProfile";

    /** Причина отказа: контрольная сумма не совпала. */
    public static final String ERROR_CHECKSUM = "restore.error.checksum";

    /** Причина отказа: профиль создан более новой версией приложения. */
    public static final String ERROR_TOO_NEW = "restore.error.tooNew";

    /** Причина отказа: архив не читается. */
    public static final String ERROR_CORRUPT = "restore.error.corrupt";

    private static final int BUFFER_SIZE = 64 * 1024;

    private final WorkspaceInitializer workspace;
    private final VecExtensionLoader vecExtensionLoader;
    private final ObjectMapper objectMapper;

    @Qualifier("readJdbcTemplate")
    private final JdbcTemplate readJdbcTemplate;

    /**
     * Результат подготовки.
     *
     * @param success    удалось ли подготовить восстановление
     * @param errorKey   ключ сообщения об ошибке (для i18n в UI-слое), {@code null} при успехе
     * @param archive    путь к архиву
     * @param components сколько компонентов будет применено
     */
    public record Result(boolean success, String errorKey, Path archive, int components) {

        static Result failure(String errorKey, Path archive) {
            return new Result(false, errorKey, archive, 0);
        }

        static Result success(Path archive, int components) {
            return new Result(true, null, archive, components);
        }
    }

    /**
     * Проверяет архив и (если {@code dryRun == false}) готовит план восстановления.
     *
     * @param archive путь к ZIP с профилем
     * @param dryRun  {@code true} — только проверить, ничего не записывая
     */
    public Result prepare(Path archive, boolean dryRun) {
        if (!Files.isRegularFile(archive)) {
            return Result.failure(ERROR_CORRUPT, archive);
        }
        Path restoreDir = WorkspaceLayout.restoreDirectory(workspace.getWorkspaceRoot());
        Path staging = restoreDir.resolve(RestorePlan.STAGED_DIRECTORY);

        try {
            WorkspaceManifest manifest = readManifest(archive);
            if (manifest == null || !manifest.isWellFormed()) {
                return Result.failure(ERROR_NOT_A_PROFILE, archive);
            }
            if (isNewer(manifest)) {
                return Result.failure(ERROR_TOO_NEW, archive);
            }

            Path unpackedDb;
            Path tempDir = restoreDir.resolve("verify");
            try {
                Files.createDirectories(tempDir);
                unpackedDb = extractDatabase(archive, tempDir);
                if (unpackedDb == null) {
                    return Result.failure(ERROR_NOT_A_PROFILE, archive);
                }
                if (!checksumsMatch(archive, manifest)) {
                    return Result.failure(ERROR_CHECKSUM, archive);
                }
                if (!databaseOpens(unpackedDb)) {
                    return Result.failure(ERROR_CORRUPT, archive);
                }
            } finally {
                deleteRecursively(tempDir);
                deleteIfEmpty(restoreDir);
            }

            if (dryRun) {
                return Result.success(archive, manifest.components().size());
            }

            deleteRecursively(restoreDir);
            Files.createDirectories(staging);
            extractAll(archive, staging);
            writePlan(restoreDir, archive, manifest);
            log.info("Восстановление подготовлено: {} компонентов из {}",
                    manifest.components().size(), archive.getFileName());
            return Result.success(archive, manifest.components().size());
        } catch (IOException e) {
            log.error("Восстановление не подготовлено: {}", e.getMessage(), e);
            return Result.failure(ERROR_CORRUPT, archive);
        }
    }

    /** Есть ли подготовленное восстановление, ожидающее перезапуска. */
    public boolean isPending() {
        return Files.isRegularFile(
                WorkspaceLayout.restoreDirectory(workspace.getWorkspaceRoot())
                        .resolve(RestorePlan.FILE_NAME));
    }

    private WorkspaceManifest readManifest(Path archive) throws IOException {
        try (ZipInputStream zip = new ZipInputStream(Files.newInputStream(archive))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if (WorkspaceManifest.FILE_NAME.equals(entry.getName())) {
                    return objectMapper.readValue(zip, WorkspaceManifest.class);
                }
            }
        }
        return null;
    }

    private Path extractDatabase(Path archive, Path targetDir) throws IOException {
        try (ZipInputStream zip = new ZipInputStream(Files.newInputStream(archive))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if (WorkspaceLayout.DB_FILE.equals(entry.getName())) {
                    Path target = targetDir.resolve(WorkspaceLayout.DB_FILE);
                    Files.copy(zip, target, StandardCopyOption.REPLACE_EXISTING);
                    return target;
                }
            }
        }
        return null;
    }

    /**
     * Распаковывает всё содержимое архива.
     *
     * <p>Имена записей проверяются на безопасность: zip с {@code ../} распаковался бы
     * за пределы staging и перезаписал произвольные файлы (zip-slip).
     */
    private void extractAll(Path archive, Path staging) throws IOException {
        try (ZipInputStream zip = new ZipInputStream(Files.newInputStream(archive))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if (entry.isDirectory()) {
                    continue;
                }
                Path target = WorkspaceLayout.resolvePortable(staging, entry.getName())
                        .orElse(null);
                if (target == null) {
                    throw new IOException("Небезопасный путь в архиве: " + entry.getName());
                }
                Files.createDirectories(target.getParent());
                Files.copy(zip, target, StandardCopyOption.REPLACE_EXISTING);
            }
        }
    }

    private boolean checksumsMatch(Path archive, WorkspaceManifest manifest) throws IOException {
        try (ZipInputStream zip = new ZipInputStream(Files.newInputStream(archive))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                WorkspaceManifest.Component component =
                        manifest.componentsByPath().get(entry.getName());
                if (component == null) {
                    continue;
                }
                String actual = sha256(zip);
                if (!actual.equalsIgnoreCase(component.sha256())) {
                    log.warn("Контрольная сумма не совпала: {} (ожидалась {}, получена {})",
                            entry.getName(), component.sha256(), actual);
                    return false;
                }
            }
        }
        return true;
    }

    /**
     * Открывает извлечённую БД с загруженным {@code vec0} и читает версию миграций.
     *
     * <p>Только «открыть SQLite» мало: расширение {@code vec0} подключается отдельно, и
     * профиль с повреждённым вектором иначе прошёл бы проверку и сломал поиск уже после
     * замены файла.
     */
    private boolean databaseOpens(Path dbFile) {
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + dbFile)) {
            vecExtensionLoader.load(connection);
            try (Statement statement = connection.createStatement();
                 ResultSet resultSet = statement.executeQuery(
                         "SELECT count(*) FROM sqlite_master WHERE type = 'table'")) {
                return resultSet.next() && resultSet.getInt(1) > 0;
            }
        } catch (SQLException e) {
            log.warn("Извлечённая БД не открывается: {}", e.getMessage());
            return false;
        }
    }

    private void writePlan(Path restoreDir, Path archive, WorkspaceManifest manifest)
            throws IOException {
        List<RestorePlan.Component> components = new ArrayList<>();
        for (WorkspaceManifest.Component component : manifest.components()) {
            components.add(new RestorePlan.Component(
                    component.path(), component.role(), component.path()));
        }
        RestorePlan plan = new RestorePlan(
                archive.toAbsolutePath().toString(),
                RestorePlan.STAGED_DIRECTORY,
                manifest.schemaVersion(),
                manifest.flywayVersion(),
                components);
        objectMapper.writeValue(restoreDir.resolve(RestorePlan.FILE_NAME).toFile(), plan);
    }

    /** Версия схемы текущей БД — для сравнения с профилем. */
    public int currentSchemaVersion() {
        try {
            Integer version = readJdbcTemplate.queryForObject(
                    "SELECT version FROM schema_version LIMIT 1", Integer.class);
            return version == null ? 0 : version;
        } catch (RuntimeException e) {
            log.debug("Текущая версия схемы недоступна: {}", e.getMessage());
            return 0;
        }
    }

    /**
     * Сравнивает версию профиля с текущей.
     *
     * @return {@code true}, если профиль новее и восстанавливать его нельзя
     */
    public boolean isNewer(WorkspaceManifest manifest) {
        return manifest != null && manifest.versionForComparison() > currentSchemaVersion();
    }

    /**
     * Считает SHA-256 потока, <b>не закрывая</b> его: поток — это текущая запись
     * {@link ZipInputStream}, закрытие оборвало бы чтение остальных записей.
     */
    private String sha256(InputStream in) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[BUFFER_SIZE];
            int read;
            while ((read = in.read(buffer)) != -1) {
                digest.update(buffer, 0, read);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 недоступен", e);
        }
    }

    private static void deleteRecursively(Path directory) {
        if (!Files.exists(directory)) {
            return;
        }
        try (var walk = Files.walk(directory)) {
            for (Path path : walk.sorted(java.util.Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        } catch (IOException e) {
            log.warn("Не удалось удалить {}: {}", directory, e.getMessage());
        }
    }

    /** Убирает {@code .restore/}, если после проверки в нём ничего не осталось. */
    private static void deleteIfEmpty(Path directory) {
        try (var entries = Files.list(directory)) {
            if (entries.findAny().isEmpty()) {
                Files.deleteIfExists(directory);
            }
        } catch (IOException e) {
            // каталога нет — и не нужно
        }
    }
}
