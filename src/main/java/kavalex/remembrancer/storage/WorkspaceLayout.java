package kavalex.remembrancer.storage;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

/**
 * Структура workspace и роли данных (фундамент переноса и бэкапа, шаг F0).
 *
 * <p>До этого класса перечень каталогов жил массивом строк в
 * {@link WorkspaceInitializer}, и никакой другой код не знал, что находится в
 * workspace. Для переноса профиля этого мало: нужно решить для каждого пути, попадает
 * ли он в ZIP, перезаписывается ли при восстановлении и можно ли его пересоздать.
 * Роль — единственный ответ на все три вопроса.
 *
 * <p><b>Неизвестный путь получает роль {@link Role#SECRET}.</b> Это осознанный выбор
 * в безопасную сторону: если в будущем появится каталог, забытый в таблице, он не
 * попадёт в бэкап молча — наоборот, потребуется явно его зарегистрировать.
 *
 * <p>Класс лежит в {@code storage}, а не в {@code services}, потому что его читает
 * {@link WorkspaceInitializer} и применитель восстановления: слой {@code Storage} не
 * имеет права обращаться к {@code services} (матрица слоёв, {@code ArchitectureTest}).
 */
public final class WorkspaceLayout {

    /** Имя файла БД внутри корня workspace. */
    public static final String DB_FILE = "remembrancer.db";

    /** Относительный путь пользовательской конфигурации. */
    public static final String CONFIG_FILE = "config/remembrancer.yml";

    /**
     * Роль данных в профиле.
     *
     * <p>Три свойства роли: {@link #includedInBackup()}, {@link #restoreMode()} и
     * {@link #createdAtStartup()}.
     */
    public enum Role {

        /** Основные данные — файл БД. В бэкапе консистентным снимком, при восстановлении заменяется. */
        CORE(true, RestoreMode.REPLACE, false),

        /** Пользовательские файлы: промпты и знания. При восстановлении сливаются без перезаписи. */
        USER_INPUT(true, RestoreMode.MERGE, true),

        /** Пользовательская конфигурация. Едет в профиле, при восстановлении заменяется. */
        CONFIG(true, RestoreMode.REPLACE, true),

        /**
         * Архивы сессий. Входят в бэкап по умолчанию: на них ссылается
         * {@code sessions.archive_path}, и без файлов восстановленный профиль получил бы
         * висячие ссылки. При восстановлении сливаются — чужие архивы не удаляются.
         */
        ARCHIVE(true, RestoreMode.MERGE, true),

        /** Пересоздаваемое: сгенерированные файлы, логи, прежние бэкапы. В профиль не входит. */
        DERIVED(false, RestoreMode.IGNORE, true),

        /** Крупные внешние данные (ONNX-модели). Не входят в профиль и не создаются при старте. */
        MODELS(false, RestoreMode.IGNORE, false),

        /** Свободная зона пользователя. Не входит в профиль. */
        USER_ZONE(false, RestoreMode.IGNORE, true),

        /** Секреты и неописанные пути. Не входят в профиль никогда. */
        SECRET(false, RestoreMode.IGNORE, false);

        private final boolean includedInBackup;
        private final RestoreMode restoreMode;
        private final boolean createdAtStartup;

        Role(boolean includedInBackup, RestoreMode restoreMode, boolean createdAtStartup) {
            this.includedInBackup = includedInBackup;
            this.restoreMode = restoreMode;
            this.createdAtStartup = createdAtStartup;
        }

        /** Попадает ли путь этой роли в архив профиля по умолчанию. */
        public boolean includedInBackup() {
            return includedInBackup;
        }

        /** Что делать с путём этой роли при восстановлении. */
        public RestoreMode restoreMode() {
            return restoreMode;
        }

        /** Создаётся ли путь этой роли при старте приложения. */
        public boolean createdAtStartup() {
            return createdAtStartup;
        }
    }

    /** Поведение при восстановлении профиля. */
    public enum RestoreMode {

        /** Заменить содержимое целиком. */
        REPLACE,

        /** Добавить отсутствующие файлы, существующие не трогать. */
        MERGE,

        /** Не восстанавливать. */
        IGNORE
    }

    /**
     * Запись таблицы структуры.
     *
     * @param path            путь относительно корня workspace (для файла БД — имя файла)
     * @param role            роль данных
     * @param directory       {@code true}, если это каталог
     */
    public record Entry(String path, Role role, boolean directory) {
    }

    /**
     * Таблица структуры workspace.
     *
     * <p>{@code models/} и {@code plugins/} здесь отсутствуют намеренно: они не
     * создаются при старте и попадают под роль {@link Role#SECRET} по умолчанию, то есть
     * не уезжают в профиль. {@code backups/} создаётся первым бэкапом и относится к
     * {@link Role#DERIVED} — иначе бэкап складывал бы в себя предыдущие бэкапы.
     */
    private static final List<Entry> ENTRIES = List.of(
            new Entry(DB_FILE, Role.CORE, false),
            new Entry("prompts", Role.USER_INPUT, true),
            new Entry("knowledge", Role.USER_INPUT, true),
            new Entry("config", Role.CONFIG, true),
            new Entry("archives", Role.ARCHIVE, true),
            new Entry("generated", Role.DERIVED, true),
            new Entry("logs", Role.DERIVED, true),
            new Entry("logs/external", Role.DERIVED, true),
            new Entry("backups", Role.DERIVED, true),
            new Entry("scratch", Role.USER_ZONE, true));

    private WorkspaceLayout() {
    }

    /** Полная таблица структуры — только для чтения. */
    public static List<Entry> entries() {
        return ENTRIES;
    }

    /**
     * Каталоги, которые создаются при старте приложения.
     *
     * <p>Список вычисляется из ролей, а не задаётся отдельно: иначе таблица ролей и
     * поведение инициализатора разъедутся.
     */
    public static List<String> directoriesToCreate() {
        return ENTRIES.stream()
                .filter(Entry::directory)
                .filter(entry -> entry.role().createdAtStartup())
                .map(Entry::path)
                .toList();
    }

    /**
     * Роль пути.
     *
     * <p>Совпадение ищется по самому длинному префиксу: {@code logs/external/x.log}
     * относится к {@code logs/external}. Неизвестный путь — {@link Role#SECRET}.
     *
     * @param relativePath путь относительно корня workspace
     */
    public static Role roleOf(String relativePath) {
        String normalized = stripLeadingSeparators(relativePath);

        return ENTRIES.stream()
                .filter(entry -> matches(entry.path(), normalized))
                .max((left, right) -> Integer.compare(left.path().length(), right.path().length()))
                .map(Entry::role)
                .orElse(Role.SECRET);
    }

    /**
     * Проверяет, что путь можно положить в манифест профиля: он относительный и не
     * выходит за корень.
     *
     * @param path путь из манифеста или кандидат на упаковку
     * @return {@code true}, если путь безопасен
     */
    public static boolean isPortablePath(String path) {
        if (path == null || path.isBlank()) {
            return false;
        }
        String normalized = path.replace('\\', '/');
        if (normalized.startsWith("/") || normalized.contains(":")) {
            return false;
        }
        for (String segment : normalized.split("/")) {
            if ("..".equals(segment)) {
                return false;
            }
        }
        return !normalized.startsWith("./");
    }

    /** Путь к файлу пользовательской конфигурации внутри корня workspace. */
    public static Path configFile(Path workspaceRoot) {
        return workspaceRoot.resolve(CONFIG_FILE);
    }

    /** Каталог, куда складываются бэкапы профиля. */
    public static Path backupsDirectory(Path workspaceRoot) {
        return workspaceRoot.resolve("backups");
    }

    /** Каталог, в котором готовится восстановление между двумя фазами. */
    public static Path restoreDirectory(Path workspaceRoot) {
        return workspaceRoot.resolve(".restore");
    }

    /** Путь внутри workspace или {@code Optional#empty()}, если путь небезопасен. */
    public static Optional<Path> resolvePortable(Path workspaceRoot, String relativePath) {
        if (!isPortablePath(relativePath)) {
            return Optional.empty();
        }
        Path resolved = workspaceRoot.resolve(relativePath).normalize();
        return resolved.startsWith(workspaceRoot) ? Optional.of(resolved) : Optional.empty();
    }

    private static boolean matches(String entryPath, String candidate) {
        return candidate.equals(entryPath) || candidate.startsWith(entryPath + "/");
    }

    private static String stripLeadingSeparators(String path) {
        int index = 0;
        while (index < path.length() && (path.charAt(index) == '/' || path.charAt(index) == '\\')) {
            index++;
        }
        return path.substring(index);
    }
}
