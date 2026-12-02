package kavalex.remembrancer.services;

import com.fasterxml.jackson.databind.ObjectMapper;
import kavalex.remembrancer.storage.RestorePlan;
import kavalex.remembrancer.storage.VecExtensionLoader;
import kavalex.remembrancer.storage.WorkspaceInitializer;
import kavalex.remembrancer.storage.WorkspaceLayout;
import kavalex.remembrancer.storage.WorkspaceManifest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.HexFormat;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Проверки первой фазы восстановления: архив проверяется до того, как что-либо
 * попадёт в workspace, а {@code --dry-run} не оставляет следов.
 */
class RestoreServiceTest {

    @TempDir
    Path tempDir;

    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();

    private Path workspaceRoot;
    private WorkspaceInitializer workspace;
    private JdbcTemplate readJdbcTemplate;
    private RestoreService service;

    @BeforeEach
    void setUp() {
        workspaceRoot = tempDir.resolve("workspace");
        workspace = mock(WorkspaceInitializer.class);
        lenient().when(workspace.getWorkspaceRoot()).thenReturn(workspaceRoot);
        readJdbcTemplate = mock(JdbcTemplate.class);
        lenient().when(readJdbcTemplate.queryForObject(anyString(), eq(Integer.class)))
                .thenReturn(2);
        service = new RestoreService(workspace, mock(VecExtensionLoader.class),
                objectMapper, readJdbcTemplate);
    }

    @Test
    void dryRunValidatesWithoutStaging() throws IOException {
        Path archive = profileArchive("ok.zip", 2, true);

        RestoreService.Result result = service.prepare(archive, true);

        assertTrue(result.success());
        assertNull(result.errorKey());
        assertFalse(Files.exists(WorkspaceLayout.restoreDirectory(workspaceRoot)),
                "проверка не должна ничего распаковывать");
    }

    @Test
    void realRestoreStagesFilesAndPlan() throws IOException {
        Path archive = profileArchive("ok.zip", 2, true);

        RestoreService.Result result = service.prepare(archive, false);

        assertTrue(result.success());
        assertEquals(2, result.components());
        Path restoreDir = WorkspaceLayout.restoreDirectory(workspaceRoot);
        assertTrue(Files.isRegularFile(restoreDir.resolve(RestorePlan.FILE_NAME)));
        assertTrue(Files.isRegularFile(
                restoreDir.resolve(RestorePlan.STAGED_DIRECTORY).resolve(WorkspaceLayout.DB_FILE)));
        assertTrue(service.isPending());
    }

    @Test
    void checksumMismatchIsRejected() throws IOException {
        Path archive = profileArchive("broken.zip", 2, false);

        RestoreService.Result result = service.prepare(archive, true);

        assertFalse(result.success());
        assertEquals(RestoreService.ERROR_CHECKSUM, result.errorKey());
    }

    @Test
    void profileFromNewerVersionIsRejected() throws IOException {
        Path archive = profileArchive("future.zip", 9, true);

        RestoreService.Result result = service.prepare(archive, true);

        assertFalse(result.success());
        assertEquals(RestoreService.ERROR_TOO_NEW, result.errorKey());
        assertFalse(Files.exists(WorkspaceLayout.restoreDirectory(workspaceRoot)));
    }

    @Test
    void nonProfileArchiveIsRejected() throws IOException {
        Path archive = tempDir.resolve("random.zip");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(archive))) {
            zip.putNextEntry(new ZipEntry("readme.txt"));
            zip.write("не профиль".getBytes());
            zip.closeEntry();
        }

        RestoreService.Result result = service.prepare(archive, true);

        assertFalse(result.success());
        assertEquals(RestoreService.ERROR_NOT_A_PROFILE, result.errorKey());
    }

    @Test
    void unsafeEntryNameIsRejected() throws IOException {
        Path archive = profileArchive("slip.zip", 2, true, "../evil.txt");

        RestoreService.Result result = service.prepare(archive, false);

        assertFalse(result.success());
        assertEquals(RestoreService.ERROR_CORRUPT, result.errorKey());
        assertFalse(Files.exists(tempDir.resolve("evil.txt")), "zip-slip не должен писать за пределы staging");
    }

    @Test
    void missingArchiveIsRejected() {
        RestoreService.Result result = service.prepare(tempDir.resolve("нет.zip"), true);

        assertFalse(result.success());
        assertEquals(RestoreService.ERROR_CORRUPT, result.errorKey());
    }

    /** Собирает ZIP-профиль: манифест, БД и файл знания. */
    private Path profileArchive(String name, int schemaVersion, boolean correctChecksums,
                                String... extraEntries) throws IOException {
        Path staging = tempDir.resolve("src-" + name);
        Files.createDirectories(staging.resolve("knowledge"));
        Path db = staging.resolve(WorkspaceLayout.DB_FILE);
        createDatabase(db);
        Path knowledge = staging.resolve("knowledge/self.md");
        Files.writeString(knowledge, "# self\n");

        List<WorkspaceManifest.Component> components = List.of(
                component(WorkspaceLayout.DB_FILE, db, WorkspaceLayout.Role.CORE, correctChecksums),
                component("knowledge/self.md", knowledge, WorkspaceLayout.Role.USER_INPUT,
                        correctChecksums));
        WorkspaceManifest manifest = new WorkspaceManifest(
                WorkspaceManifest.FORMAT, "2026-12-02T00:00:00Z", "development",
                schemaVersion, schemaVersion, components, List.of(),
                WorkspaceManifest.Flags.defaults());

        Path archive = tempDir.resolve(name);
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(archive))) {
            put(zip, WorkspaceManifest.FILE_NAME, objectMapper.writeValueAsBytes(manifest));
            put(zip, WorkspaceLayout.DB_FILE, Files.readAllBytes(db));
            put(zip, "knowledge/self.md", Files.readAllBytes(knowledge));
            for (String extra : extraEntries) {
                put(zip, extra, "вредонос".getBytes());
            }
        }
        return archive;
    }

    private WorkspaceManifest.Component component(String path, Path file,
                                                  WorkspaceLayout.Role role, boolean correct)
            throws IOException {
        String hash = sha256(Files.readAllBytes(file));
        if (!correct) {
            hash = "0".repeat(64);
        }
        return new WorkspaceManifest.Component(path, role.name(), hash, Files.size(file));
    }

    private static void put(ZipOutputStream zip, String name, byte[] bytes) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(bytes);
        zip.closeEntry();
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static void createDatabase(Path file) throws IOException {
        Files.createDirectories(file.getParent());
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + file);
             Statement statement = connection.createStatement()) {
            statement.execute("CREATE TABLE schema_version (version INTEGER PRIMARY KEY)");
        } catch (SQLException e) {
            throw new IOException(e);
        }
    }
}
