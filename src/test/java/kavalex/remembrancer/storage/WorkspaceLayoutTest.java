package kavalex.remembrancer.storage;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Роли данных workspace — единственный источник истины для бэкапа и восстановления
 * (фундамент переноса, шаг F0).
 */
class WorkspaceLayoutTest {

    @Test
    void startupCreatesOnlySafeDirectories() {
        List<String> created = WorkspaceLayout.directoriesToCreate();

        assertTrue(created.contains("prompts"));
        assertTrue(created.contains("knowledge"));
        assertTrue(created.contains("config"), "каталог пользовательских настроек нужен с первого старта");
        assertTrue(created.contains("archives"));
        assertTrue(created.contains("generated"));
        assertTrue(created.contains("logs/external"));
        assertFalse(created.contains("models"), "модели — крупные внешние данные, не создаются");
        assertFalse(created.contains("plugins"), "плагины — зарезервированный путь, не создаётся");
    }

    @Test
    void databaseAndUserInputTravelInProfile() {
        assertTrue(WorkspaceLayout.Role.CORE.includedInBackup());
        assertTrue(WorkspaceLayout.Role.USER_INPUT.includedInBackup());
        assertTrue(WorkspaceLayout.Role.CONFIG.includedInBackup());
        assertTrue(WorkspaceLayout.Role.ARCHIVE.includedInBackup(),
                "архивы нужны в профиле: на них ссылается sessions.archive_path");
    }

    @Test
    void derivedAndSecretsNeverTravel() {
        assertFalse(WorkspaceLayout.Role.DERIVED.includedInBackup());
        assertFalse(WorkspaceLayout.Role.MODELS.includedInBackup());
        assertFalse(WorkspaceLayout.Role.USER_ZONE.includedInBackup());
        assertFalse(WorkspaceLayout.Role.SECRET.includedInBackup());
    }

    @Test
    void unknownPathIsTreatedAsSecret() {
        assertEquals(WorkspaceLayout.Role.SECRET, WorkspaceLayout.roleOf("unknown-directory/file.txt"));
        assertEquals(WorkspaceLayout.Role.SECRET, WorkspaceLayout.roleOf("plugins/data/token"));
    }

    @Test
    void longestPrefixWins() {
        assertEquals(WorkspaceLayout.Role.DERIVED, WorkspaceLayout.roleOf("logs/external/ollama.log"));
        assertEquals(WorkspaceLayout.Role.DERIVED, WorkspaceLayout.roleOf("logs/app.log"));
        assertEquals(WorkspaceLayout.Role.USER_INPUT, WorkspaceLayout.roleOf("prompts/dialog.md"));
        assertEquals(WorkspaceLayout.Role.CORE, WorkspaceLayout.roleOf("remembrancer.db"));
        assertEquals(WorkspaceLayout.Role.CONFIG, WorkspaceLayout.roleOf("config/remembrancer.yml"));
    }

    @Test
    void absoluteAndParentPathsAreNotPortable() {
        assertFalse(WorkspaceLayout.isPortablePath("/etc/passwd"));
        assertFalse(WorkspaceLayout.isPortablePath("../outside.txt"));
        assertFalse(WorkspaceLayout.isPortablePath("prompts/../../outside.txt"));
        assertFalse(WorkspaceLayout.isPortablePath("C:/Windows/system32"));
        assertFalse(WorkspaceLayout.isPortablePath(""));
        assertFalse(WorkspaceLayout.isPortablePath(null));
    }

    @Test
    void relativePathsArePortable() {
        assertTrue(WorkspaceLayout.isPortablePath("remembrancer.db"));
        assertTrue(WorkspaceLayout.isPortablePath("prompts/dialog.md"));
        assertTrue(WorkspaceLayout.isPortablePath("archives/2026-12-01/session-1.zip"));
    }

    @Test
    void restoreModeMatchesRoleIntent() {
        assertEquals(WorkspaceLayout.RestoreMode.REPLACE, WorkspaceLayout.Role.CORE.restoreMode());
        assertEquals(WorkspaceLayout.RestoreMode.MERGE, WorkspaceLayout.Role.USER_INPUT.restoreMode(),
                "правки пользователя в промптах не перезаписываются");
        assertEquals(WorkspaceLayout.RestoreMode.MERGE, WorkspaceLayout.Role.ARCHIVE.restoreMode());
        assertEquals(WorkspaceLayout.RestoreMode.IGNORE, WorkspaceLayout.Role.DERIVED.restoreMode());
    }

    @Test
    void configFileAndBackupsLiveInsideWorkspace() {
        var root = java.nio.file.Path.of("/tmp/ws");

        assertEquals(root.resolve("config/remembrancer.yml"),
                WorkspaceLayout.configFile(root));
        assertEquals(root.resolve("backups"), WorkspaceLayout.backupsDirectory(root));
        assertEquals(root.resolve(".restore"), WorkspaceLayout.restoreDirectory(root));
    }

    @Test
    void resolvePortableStaysInsideWorkspace() {
        var root = java.nio.file.Path.of("/tmp/ws");

        assertTrue(WorkspaceLayout.resolvePortable(root, "prompts/dialog.md").isPresent());
        assertTrue(WorkspaceLayout.resolvePortable(root, "../etc/passwd").isEmpty());
    }
}
