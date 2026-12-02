package kavalex.remembrancer.storage;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.time.Clock;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Применение плана восстановления при старте (шаг F4): замена БД, слияние
 * пользовательских файлов и резервная копия текущего состояния.
 */
class RestoreApplierTest {

    @TempDir
    Path workspace;

    private RestoreApplier applier;

    @BeforeEach
    void setUp() {
        applier = new RestoreApplier(Clock.systemUTC());
    }

    @Test
    void noPlanMeansNothingToDo() {
        assertFalse(applier.hasPendingRestore(workspace));
        assertFalse(applier.applyIfPending(workspace));
    }

    @Test
    void databaseIsReplacedAndOldSidecarsAreDropped() throws Exception {
        createDatabase(workspace.resolve(WorkspaceLayout.DB_FILE), "старые");
        Files.writeString(workspace.resolve(WorkspaceLayout.DB_FILE + "-wal"), "старый wal");

        Path staging = stageDatabase("новые");

        assertTrue(applier.applyIfPending(workspace));

        try (Connection connection = DriverManager.getConnection(
                "jdbc:sqlite:" + workspace.resolve(WorkspaceLayout.DB_FILE));
             var statement = connection.createStatement();
             var resultSet = statement.executeQuery("SELECT text FROM note")) {
            assertTrue(resultSet.next());
            assertEquals("новые", resultSet.getString(1), "БД заменена восстановленной");
        }
        assertFalse(Files.exists(workspace.resolve(WorkspaceLayout.DB_FILE + "-wal")),
                "старый WAL удалён — иначе он применился бы к новой БД");
        assertFalse(Files.exists(WorkspaceLayout.restoreDirectory(workspace)),
                "каталог восстановления очищен");
        assertNotNull(staging);
    }

    @Test
    void currentDatabaseIsBackedUpBeforeReplacement() throws Exception {
        createDatabase(workspace.resolve(WorkspaceLayout.DB_FILE), "текущие");
        stageDatabase("восстановленные");

        applier.applyIfPending(workspace);

        Path backups = WorkspaceLayout.backupsDirectory(workspace);
        assertTrue(Files.isDirectory(backups));
        try (var entries = Files.list(backups)) {
            List<Path> dirs = entries.toList();
            assertEquals(1, dirs.size(), "создан один каталог резервной копии");
            assertTrue(Files.isRegularFile(dirs.get(0).resolve(WorkspaceLayout.DB_FILE)),
                    "текущая БД сохранена");
        }
    }

    @Test
    void userInputIsMergedNotOverwritten() throws Exception {
        createDatabase(workspace.resolve(WorkspaceLayout.DB_FILE), "старые");
        Files.createDirectories(workspace.resolve("prompts"));
        Files.writeString(workspace.resolve("prompts/dialog.md"), "правка пользователя");

        Path staging = workspace.resolve(WorkspaceLayout.restoreDirectory(workspace))
                .resolve(RestorePlan.STAGED_DIRECTORY);
        createDatabase(staging.resolve(WorkspaceLayout.DB_FILE), "восстановленные");
        Files.createDirectories(staging.resolve("prompts"));
        Files.writeString(staging.resolve("prompts/dialog.md"), "из профиля");
        Files.writeString(staging.resolve("prompts/new.md"), "новый файл");
        writePlan(workspace, staging, List.of(
                new RestorePlan.Component(WorkspaceLayout.DB_FILE, "CORE", WorkspaceLayout.DB_FILE),
                new RestorePlan.Component("prompts/dialog.md", "USER_INPUT", "prompts/dialog.md"),
                new RestorePlan.Component("prompts/new.md", "USER_INPUT", "prompts/new.md")));

        applier.applyIfPending(workspace);

        assertEquals("правка пользователя",
                Files.readString(workspace.resolve("prompts/dialog.md")),
                "существующий файл не перезаписан");
        assertTrue(Files.exists(workspace.resolve("prompts/new.md")),
                "отсутствующий файл добавлен");
    }

    @Test
    void derivedAndSecretPathsAreIgnored() throws Exception {
        createDatabase(workspace.resolve(WorkspaceLayout.DB_FILE), "старые");
        Path staging = workspace.resolve(WorkspaceLayout.restoreDirectory(workspace))
                .resolve(RestorePlan.STAGED_DIRECTORY);
        createDatabase(staging.resolve(WorkspaceLayout.DB_FILE), "восстановленные");
        Files.createDirectories(staging.resolve("generated"));
        Files.writeString(staging.resolve("generated/report.md"), "кеш из профиля");
        Files.createDirectories(staging.resolve("plugins/data"));
        Files.writeString(staging.resolve("plugins/data/token"), "секрет из профиля");
        writePlan(workspace, staging, List.of(
                new RestorePlan.Component(WorkspaceLayout.DB_FILE, "CORE", WorkspaceLayout.DB_FILE),
                new RestorePlan.Component("generated/report.md", "DERIVED", "generated/report.md"),
                new RestorePlan.Component("plugins/data/token", "SECRET", "plugins/data/token")));

        applier.applyIfPending(workspace);

        assertFalse(Files.exists(workspace.resolve("generated/report.md")));
        assertFalse(Files.exists(workspace.resolve("plugins/data/token")));
    }

    @Test
    void unsafePathInPlanIsSkipped() throws Exception {
        createDatabase(workspace.resolve(WorkspaceLayout.DB_FILE), "старые");
        Path outside = workspace.getParent().resolve("escaped.txt");
        Path staging = workspace.resolve(WorkspaceLayout.restoreDirectory(workspace))
                .resolve(RestorePlan.STAGED_DIRECTORY);
        createDatabase(staging.resolve(WorkspaceLayout.DB_FILE), "восстановленные");
        Files.createDirectories(staging);
        Files.writeString(staging.resolve("escaped.txt"), "не должно оказаться снаружи");
        writePlan(workspace, staging, List.of(
                new RestorePlan.Component(WorkspaceLayout.DB_FILE, "CORE", WorkspaceLayout.DB_FILE),
                new RestorePlan.Component("../escaped.txt", "USER_INPUT", "escaped.txt")));

        applier.applyIfPending(workspace);

        assertFalse(Files.exists(outside), "zip-slip невозможен");
    }

    private Path stageDatabase(String text) throws IOException {
        Path staging = workspace.resolve(WorkspaceLayout.restoreDirectory(workspace))
                .resolve(RestorePlan.STAGED_DIRECTORY);
        Files.createDirectories(staging);
        createDatabase(staging.resolve(WorkspaceLayout.DB_FILE), text);
        writePlan(workspace, staging);
        return staging;
    }

    private void writePlan(Path root, Path staging) throws IOException {
        writePlan(root, staging, List.of(
                new RestorePlan.Component(WorkspaceLayout.DB_FILE, "CORE", WorkspaceLayout.DB_FILE)));
    }

    private void writePlan(Path root, Path staging, List<RestorePlan.Component> components)
            throws IOException {
        RestorePlan plan = new RestorePlan(
                "test.zip", RestorePlan.STAGED_DIRECTORY, 1, 1, components);
        new ObjectMapper().writeValue(
                WorkspaceLayout.restoreDirectory(root).resolve(RestorePlan.FILE_NAME).toFile(), plan);
    }

    private static void createDatabase(Path file, String text) throws IOException {
        try {
            Files.createDirectories(file.getParent());
        } catch (IOException e) {
            throw new IOException("Не удалось создать каталог " + file.getParent(), e);
        }
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + file);
             Statement statement = connection.createStatement()) {
            statement.execute("CREATE TABLE IF NOT EXISTS note (text TEXT)");
            statement.execute("INSERT INTO note VALUES ('" + text + "')");
        } catch (java.sql.SQLException e) {
            throw new IOException("Не удалось создать тестовую БД " + file, e);
        }
    }
}
