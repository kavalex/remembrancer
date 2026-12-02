package kavalex.remembrancer.services;

import com.fasterxml.jackson.databind.ObjectMapper;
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
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Создание архива профиля (шаг F2 фундамента переноса, FR-V-04).
 *
 * <p>Профиль — это workspace целиком, поэтому «просто заархивировать каталог» нельзя:
 * в нём лежат логи, кеш, гигабайты моделей и, возможно, секреты. Что попадает в архив,
 * решают роли {@link WorkspaceLayout.Role}, а не список исключений в этом классе.
 *
 * <p><b>Снимок БД.</b> Копировать {@code remembrancer.db} файлом нельзя: в режиме WAL
 * часть данных живёт в {@code -wal}, и копия окажется неполной или битой.
 * {@code VACUUM INTO} даёт целостный компактный снимок на работающем приложении.
 * Выполняется он под {@link ConcurrencyGuard#withWriteLock}: других писателей у writer-пула
 * нет, но логическая операция должна быть цельной. Сеть и упаковка ZIP в лок не входят —
 * лок держится только на время SQL.
 *
 * <p>Готовый архив атомарно перемещается в {@code workspace/backups/}: недописанный ZIP
 * в каталоге бэкапов опаснее отсутствующего — он выглядит как рабочий профиль.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BackupService {

    /** Сколько байт читается за раз при подсчёте контрольной суммы. */
    private static final int BUFFER_SIZE = 64 * 1024;

    private static final DateTimeFormatter ARCHIVE_STAMP =
            DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneOffset.UTC);

    private static final String STAGING_PREFIX = ".backup-staging-";

    private final ConcurrencyGuard concurrencyGuard;
    private final WorkspaceInitializer workspace;

    @Qualifier("jdbcTemplate")
    private final JdbcTemplate jdbcTemplate;

    private final ObjectMapper objectMapper;
    private final Clock clock;

    /**
     * Опции архива.
     *
     * @param includeArchives включать ли {@code archives/} (по умолчанию да)
     */
    public record Options(boolean includeArchives) {

        /** Опции по умолчанию: архивы включены — на них ссылается БД. */
        public static Options defaults() {
            return new Options(true);
        }

        /** Профиль без архивов — меньше размер, но просмотр старых сессий не переедет. */
        public static Options withoutArchives() {
            return new Options(false);
        }
    }

    /**
     * Создаёт архив профиля.
     *
     * @param options что включить
     * @return путь к готовому ZIP в {@code workspace/backups/}
     */
    public Path createBackup(Options options) {
        Path root = workspace.getWorkspaceRoot();
        Path staging = root.resolve(STAGING_PREFIX + ARCHIVE_STAMP.format(Instant.now(clock)));
        try {
            Files.createDirectories(staging);
            Path snapshot = staging.resolve(WorkspaceLayout.DB_FILE);
            snapshotDatabase(snapshot);

            WorkspaceManifest manifest = buildManifest(root, snapshot, options);
            Path manifestFile = staging.resolve(WorkspaceManifest.FILE_NAME);
            objectMapper.writeValue(manifestFile.toFile(), manifest);

            Path backups = WorkspaceLayout.backupsDirectory(root);
            Files.createDirectories(backups);
            Path archive = backups.resolve("remembrancer-profile-"
                    + ARCHIVE_STAMP.format(Instant.now(clock)) + ".zip");
            Path tempArchive = backups.resolve(archive.getFileName() + ".part");
            writeArchive(root, staging, manifest, tempArchive);
            Files.move(tempArchive, archive, StandardCopyOption.REPLACE_EXISTING);
            log.info("Архив профиля создан: {} ({} компонентов)",
                    archive, manifest.components().size());
            return archive;
        } catch (IOException e) {
            throw new UncheckedIOException("Не удалось создать архив профиля", e);
        } finally {
            deleteRecursively(staging);
        }
    }

    /**
     * Консистентный снимок БД через {@code VACUUM INTO}.
     *
     * <p>Целевой файл обязан отсутствовать — SQLite отказывается писать в существующий.
     * Кавычки в пути экранируются удвоением: путь приходит из настроек и может содержать
     * апостроф.
     */
    void snapshotDatabase(Path target) {
        if (Files.exists(target)) {
            throw new IllegalStateException("Цель снимка уже существует: " + target);
        }
        String escaped = target.toAbsolutePath().toString().replace("'", "''");
        concurrencyGuard.withWriteLock(() ->
                jdbcTemplate.execute("VACUUM INTO '" + escaped + "'"));
    }

    private WorkspaceManifest buildManifest(Path root, Path snapshot, Options options) {
        List<WorkspaceManifest.Component> components = new ArrayList<>();
        components.add(component(WorkspaceLayout.DB_FILE, WorkspaceLayout.Role.CORE, snapshot));

        for (WorkspaceLayout.Entry entry : WorkspaceLayout.entries()) {
            if (!entry.directory() || !entry.role().includedInBackup()) {
                continue;
            }
            if (entry.role() == WorkspaceLayout.Role.ARCHIVE && !options.includeArchives()) {
                continue;
            }
            Path directory = root.resolve(entry.path());
            if (!Files.isDirectory(directory)) {
                continue;
            }
            collectFiles(root, directory, entry.role(), components);
        }
        components.sort(Comparator.comparing(WorkspaceManifest.Component::path));

        WorkspaceManifest.Flags flags = new WorkspaceManifest.Flags(
                options.includeArchives(), false, false);
        return new WorkspaceManifest(
                WorkspaceManifest.FORMAT,
                Instant.now(clock).toString(),
                appVersion(),
                schemaVersion(),
                flywayVersion(),
                components,
                List.of(),
                flags);
    }

    private void collectFiles(Path root, Path directory,
                              WorkspaceLayout.Role role,
                              List<WorkspaceManifest.Component> components) {
        try (Stream<Path> walk = Files.walk(directory)) {
            walk.filter(Files::isRegularFile)
                    .sorted()
                    .forEach(file -> components.add(
                            component(root.relativize(file).toString().replace('\\', '/'),
                                    role, file)));
        } catch (IOException e) {
            throw new UncheckedIOException("Не удалось прочитать " + directory, e);
        }
    }

    private WorkspaceManifest.Component component(String relativePath,
                                                  WorkspaceLayout.Role role,
                                                  Path file) {
        return new WorkspaceManifest.Component(
                relativePath, role.name(), sha256(file), size(file));
    }

    private void writeArchive(Path root, Path staging, WorkspaceManifest manifest, Path target)
            throws IOException {
        byte[] buffer = new byte[BUFFER_SIZE];
        byte[] manifestBytes = objectMapper.writeValueAsBytes(manifest);
        try (OutputStream out = Files.newOutputStream(target);
             ZipOutputStream zip = new ZipOutputStream(out)) {
            // writeValue(OutputStream) закрывает поток, а нам нужен открытый ZIP —
            // поэтому манифест пишется байтами.
            zip.putNextEntry(new ZipEntry(WorkspaceManifest.FILE_NAME));
            zip.write(manifestBytes);
            zip.closeEntry();

            putFile(zip, WorkspaceLayout.DB_FILE,
                    staging.resolve(WorkspaceLayout.DB_FILE), buffer);

            for (WorkspaceManifest.Component component : manifest.components()) {
                if (WorkspaceLayout.DB_FILE.equals(component.path())) {
                    continue;
                }
                Path source = root.resolve(component.path());
                if (!Files.isRegularFile(source)) {
                    continue;
                }
                putFile(zip, component.path(), source, buffer);
            }
        }
    }

    private void putFile(ZipOutputStream zip, String entryName, Path source, byte[] buffer)
            throws IOException {
        zip.putNextEntry(new ZipEntry(entryName));
        try (InputStream in = Files.newInputStream(source)) {
            int read;
            while ((read = in.read(buffer)) != -1) {
                zip.write(buffer, 0, read);
            }
        }
        zip.closeEntry();
    }

    private long size(Path file) {
        try {
            return Files.size(file);
        } catch (IOException e) {
            throw new UncheckedIOException("Не удалось определить размер " + file, e);
        }
    }

    private String sha256(Path file) {
        try (InputStream in = Files.newInputStream(file);
             DigestInputStream digest = new DigestInputStream(in, MessageDigest.getInstance("SHA-256"))) {
            byte[] buffer = new byte[BUFFER_SIZE];
            while (digest.read(buffer) != -1) {
                // читаем поток целиком, чтобы обновить digest
            }
            return HexFormat.of().formatHex(digest.getMessageDigest().digest());
        } catch (IOException e) {
            throw new UncheckedIOException("Не удалось вычислить SHA-256 для " + file, e);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 недоступен", e);
        }
    }

    /** Версия схемы из таблицы {@code schema_version}; 0, если таблицы нет. */
    int schemaVersion() {
        return readVersion("SELECT version FROM schema_version LIMIT 1");
    }

    /**
     * Полная версия последней успешной миграции.
     *
     * <p>Нужна отдельно от {@link #schemaVersion()}: {@code FlywayRunner} пишет в
     * {@code schema_version} только мажорную часть, и подверсии иначе терялись бы при
     * сравнении профилей.
     */
    int flywayVersion() {
        return readVersion("SELECT version FROM flyway_schema_history "
                + "WHERE success = 1 ORDER BY installed_rank DESC LIMIT 1");
    }

    private int readVersion(String sql) {
        try {
            String value = jdbcTemplate.queryForObject(sql, String.class);
            return parseVersion(value);
        } catch (RuntimeException e) {
            log.debug("Версия недоступна ({}): {}", sql, e.getMessage());
            return 0;
        }
    }

    /** {@code "2"} → 2, {@code "2.1"} → 2, {@code null} → 0. */
    static int parseVersion(String value) {
        if (value == null || value.isBlank()) {
            return 0;
        }
        String major = value.split("\\.")[0].trim();
        try {
            return Integer.parseInt(major);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private String appVersion() {
        return BackupService.class.getPackage().getImplementationVersion() == null
                ? "development"
                : BackupService.class.getPackage().getImplementationVersion();
    }

    private static void deleteRecursively(Path directory) {
        if (!Files.exists(directory)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(directory)) {
            for (Path path : walk.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        } catch (IOException e) {
            log.warn("Не удалось удалить staging бэкапа {}: {}", directory, e.getMessage());
        }
    }
}
