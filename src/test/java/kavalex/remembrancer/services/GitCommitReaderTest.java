package kavalex.remembrancer.services;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Тесты {@link GitCommitReader} (шаг 05-04, D-COMMIT-HASH-NULLABLE).
 *
 * <p>Вне git-репозитория чтение коммита не является ошибкой: возвращается
 * {@link Optional#empty()}, исключения не пробрасываются.
 */
class GitCommitReaderTest {

    @TempDir
    Path tempDir;

    @Test
    void currentCommit_outsideGitRepositoryIsEmpty() {
        GitCommitReader reader = new GitCommitReader(tempDir);

        Optional<String> commit = reader.currentCommit();

        assertFalse(commit.isPresent(), "вне git-репозитория коммита нет — это не ошибка");
    }

    @Test
    void currentCommit_missingDirectoryIsEmpty() {
        GitCommitReader reader = new GitCommitReader(tempDir.resolve("no-such-dir"));

        assertFalse(reader.currentCommit().isPresent());
    }

    @Test
    void currentCommit_returnsFortyHexInsideGitRepository() throws Exception {
        Path repo = tempDir.resolve("repo");
        Files.createDirectories(repo);
        if (!run(repo, "git", "init") || !run(repo, "git", "config", "user.email", "t@example.com")
                || !run(repo, "git", "config", "user.name", "Tester")) {
            return;
        }
        Files.writeString(repo.resolve("file.txt"), "content");
        if (!run(repo, "git", "add", ".") || !run(repo, "git", "commit", "-m", "init")) {
            return;
        }

        Optional<String> commit = new GitCommitReader(repo).currentCommit();

        assertTrue(commit.isPresent(), "в git-репозитории коммит читается");
        assertEquals(40, commit.get().length());
        assertTrue(commit.get().matches("[0-9a-f]{40}"));
    }

    private static boolean run(Path dir, String... command) {
        try {
            Process process = new ProcessBuilder(command)
                    .directory(dir.toFile())
                    .redirectErrorStream(true)
                    .start();
            process.getInputStream().readAllBytes();
            return process.waitFor() == 0;
        } catch (Exception e) {
            return false;
        }
    }
}
