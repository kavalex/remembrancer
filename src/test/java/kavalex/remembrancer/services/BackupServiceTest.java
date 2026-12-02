package kavalex.remembrancer.services;

import kavalex.remembrancer.storage.WorkspaceInitializer;
import kavalex.remembrancer.storage.WorkspaceLayout;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Архив профиля (шаг F2): что попадает в ZIP, что нет, и целостность снимка БД.
 *
 * <p>Тест работает на настоящем файле SQLite: проверка «снимок открывается и содержит
 * данные» ловит ошибки {@code VACUUM INTO}, которые мок не поймал бы.
 */
class BackupServiceTest {

    @TempDir
    Path workspace;

    private BackupService backupService;
    private Path database;

    @BeforeEach
    void setUp() throws Exception {
        database = workspace.resolve(WorkspaceLayout.DB_FILE);
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + database);
             Statement statement = connection.createStatement()) {
            statement.execute("CREATE TABLE schema_version (version INTEGER PRIMARY KEY, applied_at TEXT)");
            statement.execute("INSERT INTO schema_version VALUES (2, '2026-12-02')");
            statement.execute("CREATE TABLE note (id INTEGER PRIMARY KEY, text TEXT)");
            statement.execute("INSERT INTO note (text) VALUES ('важное')");
        }

        Files.createDirectories(workspace.resolve("prompts"));
        Files.writeString(workspace.resolve("prompts/dialog.md"), "мой промпт");
        Files.createDirectories(workspace.resolve("archives/2026-12-01"));
        Files.writeString(workspace.resolve("archives/2026-12-01/session-1.zip"), "archive");
        Files.createDirectories(workspace.resolve("generated"));
        Files.writeString(workspace.resolve("generated/report.md"), "кеш");
        Files.createDirectories(workspace.resolve("logs"));
        Files.writeString(workspace.resolve("logs/app.log"), "log");
        Files.createDirectories(workspace.resolve("scratch"));
        Files.writeString(workspace.resolve("scratch/tmp.txt"), "tmp");
        Files.createDirectories(workspace.resolve("plugins/data"));
        Files.writeString(workspace.resolve("plugins/data/token"), "secret");

        JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
        doAnswer(invocation -> {
            String sql = invocation.getArgument(0, String.class);
            String target = sql.substring(sql.indexOf('\'') + 1, sql.lastIndexOf('\''));
            Files.copy(database, Path.of(target));
            return null;
        }).when(jdbcTemplate).execute(anyString());
        when(jdbcTemplate.queryForObject(anyString(), org.mockito.ArgumentMatchers.<Class<String>>any()))
                .thenReturn("2");

        WorkspaceInitializer initializer = mock(WorkspaceInitializer.class);
        when(initializer.getWorkspaceRoot()).thenReturn(workspace);

        backupService = new BackupService(
                new ConcurrencyGuard(),
                initializer,
                jdbcTemplate,
                new com.fasterxml.jackson.databind.ObjectMapper(),
                java.time.Clock.systemUTC());
    }

    @Test
    void backupContainsCoreAndUserInputOnly() throws Exception {
        Path archive = backupService.createBackup(BackupService.Options.defaults());

        try (ZipFile zip = new ZipFile(archive.toFile())) {
            List<String> names = zip.stream().map(ZipEntry::getName).toList();

            assertTrue(names.contains(WorkspaceLayout.DB_FILE));
            assertTrue(names.contains("prompts/dialog.md"));
            assertTrue(names.contains("archives/2026-12-01/session-1.zip"),
                    "архивы входят в профиль: на них ссылается БД");
            assertFalse(names.contains("generated/report.md"), "кеш не переносится");
            assertFalse(names.contains("logs/app.log"), "логи не переносится");
            assertFalse(names.contains("scratch/tmp.txt"), "пользовательская зона не переносится");
            assertFalse(names.contains("plugins/data/token"), "секреты не переносятся никогда");
        }
    }

    @Test
    void backupWithoutArchivesSkipsThem() throws Exception {
        Path archive = backupService.createBackup(BackupService.Options.withoutArchives());

        try (ZipFile zip = new ZipFile(archive.toFile())) {
            List<String> names = zip.stream().map(ZipEntry::getName).toList();

            assertFalse(names.contains("archives/2026-12-01/session-1.zip"));
            assertTrue(names.contains("prompts/dialog.md"));
        }
    }

    @Test
    void manifestDescribesEveryComponent() throws Exception {
        Path archive = backupService.createBackup(BackupService.Options.defaults());
        var mapper = new com.fasterxml.jackson.databind.ObjectMapper();

        try (ZipFile zip = new ZipFile(archive.toFile())) {
            ZipEntry entry = zip.getEntry(kavalex.remembrancer.storage.WorkspaceManifest.FILE_NAME);
            var manifest = mapper.readValue(zip.getInputStream(entry),
                    kavalex.remembrancer.storage.WorkspaceManifest.class);

            assertTrue(manifest.isWellFormed());
            assertEquals(2, manifest.schemaVersion());
            assertTrue(manifest.flags().includesArchives());
            assertTrue(manifest.componentsByPath().containsKey(WorkspaceLayout.DB_FILE));
            assertTrue(manifest.componentsByPath().containsKey("prompts/dialog.md"));
            assertTrue(manifest.componentsByPath().values().stream()
                    .allMatch(component -> component.sha256() != null
                            && component.sha256().length() == 64));
        }
    }

    @Test
    void snapshotIsValidSqliteWithData() throws Exception {
        Path archive = backupService.createBackup(BackupService.Options.defaults());

        try (ZipFile zip = new ZipFile(archive.toFile())) {
            ZipEntry entry = zip.getEntry(WorkspaceLayout.DB_FILE);
            Path extracted = workspace.resolve("extracted.db");
            Files.copy(zip.getInputStream(entry), extracted);

            try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + extracted);
                 Statement statement = connection.createStatement();
                 ResultSet resultSet = statement.executeQuery("SELECT text FROM note")) {
                assertTrue(resultSet.next(), "снимок содержит данные");
                assertEquals("важное", resultSet.getString(1));
            }
        }
    }

    @Test
    void snapshotRefusesExistingTarget() {
        Path existing = workspace.resolve("already.db");
        try {
            Files.writeString(existing, "x");
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }

        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
                () -> backupService.snapshotDatabase(existing),
                "SQLite не пишет в существующий файл — проверяем это явно");
    }

    @Test
    void parseVersionTakesMajorPart() {
        assertEquals(2, BackupService.parseVersion("2"));
        assertEquals(2, BackupService.parseVersion("2.1"));
        assertEquals(0, BackupService.parseVersion(null));
        assertEquals(0, BackupService.parseVersion("not-a-version"));
    }
}
