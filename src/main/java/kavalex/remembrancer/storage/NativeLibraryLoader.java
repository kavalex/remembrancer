package kavalex.remembrancer.storage;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * Определяет платформу и извлекает native-библиотеку sqlite-vec ({@code vec0}).
 *
 * <p>Порядок поиска (D-SQLITE-VEC-EXTENSION, риск 5 шага 00-03):
 * <ol>
 *   <li>{@code app/native/<platform>/} рядом с рабочей директорией — упакованный образ (Phase 13);</li>
 *   <li>classpath {@code /app/native/<platform>/} — dev-режим, извлечение во временный файл.</li>
 * </ol>
 * Путь к файлу не является user input (формируется приложением).
 */
@Component
public class NativeLibraryLoader {

    private static final Logger log = LoggerFactory.getLogger(NativeLibraryLoader.class);

    private volatile String cachedPath;

    /**
     * Абсолютный путь к файлу {@code vec0} для текущей платформы.
     *
     * @throws IllegalStateException если библиотека не найдена или не извлечена (fail-fast)
     */
    public String loadVec0() {
        String path = cachedPath;
        if (path == null) {
            synchronized (this) {
                path = cachedPath;
                if (path == null) {
                    path = resolve();
                    cachedPath = path;
                }
            }
        }
        return path;
    }

    private String resolve() {
        String platform = platform();
        String fileName = libraryFileName(platform);

        // Упакованный образ (Phase 13): app/native/<platform>/ рядом с приложением.
        Path packaged = Path.of("app", "native", platform, fileName);
        if (Files.isRegularFile(packaged) && Files.isReadable(packaged)) {
            log.info("sqlite-vec: используется {}", packaged.toAbsolutePath());
            return packaged.toAbsolutePath().toString();
        }

        // dev: ресурс из classpath → временный файл (jar содержит библиотеки всех платформ).
        String resource = "/app/native/" + platform + "/" + fileName;
        try (InputStream in = NativeLibraryLoader.class.getResourceAsStream(resource)) {
            if (in == null) {
                throw new IllegalStateException(
                        "vec0 не найден для платформы " + platform + " (нет ресурса " + resource + ")");
            }
            int dot = fileName.indexOf('.');
            Path temp = Files.createTempFile("vec0-", fileName.substring(dot));
            temp.toFile().deleteOnExit();
            Files.copy(in, temp, StandardCopyOption.REPLACE_EXISTING);
            log.info("sqlite-vec: извлечён {} → {}", resource, temp.toAbsolutePath());
            return temp.toAbsolutePath().toString();
        } catch (IOException e) {
            throw new IllegalStateException("Не удалось извлечь vec0 для платформы " + platform, e);
        }
    }

    /** {@code <os>-<arch>}, например {@code macos-aarch64}, {@code linux-x86_64}. */
    private String platform() {
        String os = System.getProperty("os.name", "").toLowerCase();
        String arch = System.getProperty("os.arch", "").toLowerCase();

        String osKey;
        if (os.contains("mac") || os.contains("darwin")) {
            osKey = "macos";
        } else if (os.contains("win")) {
            osKey = "windows";
        } else if (os.contains("linux")) {
            osKey = "linux";
        } else {
            throw new IllegalStateException("Неподдерживаемая ОС: " + os);
        }

        String archKey;
        if (arch.equals("amd64") || arch.equals("x86_64")) {
            archKey = "x86_64";
        } else if (arch.equals("aarch64") || arch.equals("arm64")) {
            archKey = "aarch64";
        } else {
            throw new IllegalStateException("Неподдерживаемая архитектура: " + arch);
        }

        return osKey + "-" + archKey;
    }

    private String libraryFileName(String platform) {
        if (platform.startsWith("windows")) {
            return "vec0.dll";
        }
        if (platform.startsWith("macos")) {
            return "vec0.dylib";
        }
        return "vec0.so";
    }
}
