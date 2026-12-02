package kavalex.remembrancer.services;

import com.fasterxml.jackson.databind.ObjectMapper;
import kavalex.remembrancer.storage.WorkspaceInitializer;
import kavalex.remembrancer.storage.WorkspaceLayout;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * Пользовательские настройки внутри профиля — {@code workspace/config/remembrancer.yml}
 * (шаг F1 фундамента переноса).
 *
 * <p>Конфигурация приложения до сих пор жила в jar и в переменных окружения. Для
 * переноса этого мало: настройки, которые пользователь меняет, должны ехать вместе с
 * данными. Но подключать файл через {@code spring.config.import} нельзя: плейсхолдер в
 * импорте разрешается до применения свойств текущего документа, поэтому
 * {@code ${remembrancer.workspace}} там недоступен, а переменная окружения в тестах не
 * задана — восемь {@code @SpringBootTest} подхватили бы реальный файл из
 * {@code ~/.remembrancer}. Поэтому файл читается и пишется здесь, явно, а не силами
 * Spring Boot.
 *
 * <p>Приоритет значений: переменные окружения → файл в workspace → {@code application.yml}.
 * Отсутствие файла — нормальное состояние: ничего не создаётся до первой записи.
 *
 * <p>Файл намеренно плоский: {@code ключ: значение}. Вложенные структуры здесь не нужны,
 * а плоский формат переживает ручное редактирование и не ломает слияние при переносе.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class UserSettingsService {

    /** Ключ, который запрещено хранить в пользовательском файле. */
    private static final String WORKSPACE_KEY = "remembrancer.workspace";

    private final WorkspaceInitializer workspace;

    @Qualifier("yamlMapper")
    private final ObjectMapper yamlMapper;

    /**
     * Читает пользовательские настройки.
     *
     * @return ключи и значения; пустая карта, если файла нет или он пуст
     */
    public Map<String, String> read() {
        Path file = configFile();
        if (!Files.isRegularFile(file)) {
            return Map.of();
        }
        try {
            Map<?, ?> raw = yamlMapper.readValue(file.toFile(), Map.class);
            Map<String, String> settings = new TreeMap<>();
            raw.forEach((key, value) -> {
                if (key instanceof String name && value != null) {
                    settings.put(name, String.valueOf(value));
                }
            });
            return settings;
        } catch (IOException e) {
            log.warn("Не удалось прочитать {}: {}", file, e.getMessage());
            return Map.of();
        }
    }

    /**
     * Записывает настройку в пользовательский файл.
     *
     * <p>Ключ {@code remembrancer.workspace} отклоняется: он определяет, где лежит сам
     * файл, и запись его в профиль сделала бы профиль непереносимым.
     *
     * @param key   ключ настройки
     * @param value значение
     * @return {@code false}, если ключ запрещён
     */
    public boolean write(String key, String value) {
        if (WORKSPACE_KEY.equals(key)) {
            log.warn("Ключ {} нельзя хранить в профиле — он задаёт расположение профиля", key);
            return false;
        }
        Map<String, String> settings = new TreeMap<>(read());
        settings.put(key, value);
        Path file = configFile();
        try {
            Files.createDirectories(file.getParent());
            Path temp = file.resolveSibling(file.getFileName() + ".tmp");
            yamlMapper.writerWithDefaultPrettyPrinter().writeValue(temp.toFile(), settings);
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            return true;
        } catch (IOException e) {
            throw new UncheckedIOException("Не удалось записать " + file, e);
        }
    }

    /**
     * Записывает значение, только если пользователь ещё не задал своё.
     *
     * @return {@code true}, если значение записано
     */
    public boolean writeIfAbsent(String key, String value) {
        return !read().containsKey(key) && write(key, value);
    }

    /**
     * Значение настройки с учётом приоритетов.
     *
     * @param key      ключ
     * @param fallback значение по умолчанию из {@code application.yml}
     */
    public String resolve(String key, String fallback) {
        String fromEnv = System.getenv(envName(key));
        if (fromEnv != null && !fromEnv.isBlank()) {
            return fromEnv;
        }
        return read().getOrDefault(key, fallback);
    }

    /** Путь к пользовательскому файлу настроек. */
    public Path configFile() {
        return WorkspaceLayout.configFile(workspace.getWorkspaceRoot());
    }

    /** Есть ли пользовательский файл настроек. */
    public boolean exists() {
        return Files.isRegularFile(configFile());
    }

    /**
     * Имя переменной окружения для свойства Spring — {@code a.b.c} → {@code A_B_C}.
     *
     * <p>Spring Boot разрешает послаблённое связывание: точка превращается в
     * подчёркивание, регистр не важен.
     */
    static String envName(String key) {
        return key.replace('.', '_').replace('-', '_').toUpperCase(Locale.ROOT);
    }

    /** Копирует пользовательский файл в {@code .new} для ручного слияния — заготовка на будущее. */
    Path copyTo(Path target) {
        Path file = configFile();
        if (!Files.isRegularFile(file)) {
            return null;
        }
        try (InputStream in = Files.newInputStream(file)) {
            Files.createDirectories(target.getParent());
            Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
            return target;
        } catch (IOException e) {
            throw new UncheckedIOException("Не удалось скопировать " + file, e);
        }
    }
}
