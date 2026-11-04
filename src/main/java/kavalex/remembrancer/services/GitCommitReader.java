package kavalex.remembrancer.services;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * Читает текущий git-коммит рабочего каталога (шаг 05-04, I-8, D-COMMIT-HASH-NULLABLE).
 *
 * <p>Используется инициализатором знаний для заполнения {@code commit_hash} у {@code self}.
 * Вне git-репозитория, при отсутствии {@code git} в PATH, ненулевом коде возврата или
 * таймауте возвращает {@link Optional#empty()} — это не ошибка (D-COMMIT-HASH-NULLABLE),
 * поэтому здесь {@code DEBUG}, а не {@code WARN} (D-ERROR-NOT-WARN).
 *
 * <p>Каталог — {@code user.dir} (рабочий каталог запуска приложения), а <b>не</b> workspace:
 * приложение — часть репозитория исходников, и смысл {@code commit_hash} — зафиксировать
 * версию шаблонов {@code self} в истории git, а не версию пользовательских данных.
 */
@Slf4j
@Component
public class GitCommitReader {

    private static final Pattern COMMIT_PATTERN = Pattern.compile("[0-9a-f]{40}");

    private static final long TIMEOUT_SECONDS = 3;

    private final Path projectDirectory;

    @Autowired
    public GitCommitReader(@Value("${user.dir}") String projectDirectory) {
        this(Path.of(projectDirectory));
    }

    /**
     * Тестовый шов: позволяет указать каталог вместо {@code user.dir}.
     */
    GitCommitReader(Path projectDirectory) {
        this.projectDirectory = projectDirectory;
    }

    /**
     * Возвращает SHA текущего коммита.
     *
     * @return 40 hex-символов или {@link Optional#empty()}, если коммит недоступен
     */
    public Optional<String> currentCommit() {
        try {
            Process process = new ProcessBuilder(List.of("git", "rev-parse", "HEAD"))
                    .directory(projectDirectory.toFile())
                    .redirectErrorStream(true)
                    .start();
            String output;
            try (var stream = process.getInputStream()) {
                output = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
            }
            if (!process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                log.debug("git rev-parse HEAD не завершился за {} с", TIMEOUT_SECONDS);
                return Optional.empty();
            }
            if (process.exitValue() != 0) {
                log.debug("git rev-parse HEAD завершился с кодом {}: {}",
                        process.exitValue(), output.trim());
                return Optional.empty();
            }
            String commit = output.trim();
            if (!COMMIT_PATTERN.matcher(commit).matches()) {
                log.debug("git rev-parse HEAD вернул неожиданное значение: {}", commit);
                return Optional.empty();
            }
            return Optional.of(commit);
        } catch (IOException e) {
            log.debug("Не удалось прочитать git-коммит в {}: {}", projectDirectory, e.getMessage());
            return Optional.empty();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.debug("Чтение git-коммита прервано");
            return Optional.empty();
        }
    }
}
