package kavalex.remembrancer.storage;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;
import java.util.Map;

/**
 * Манифест профиля — опись содержимого архива (шаг F2 фундамента переноса).
 *
 * <p>Без манифеста архив — просто zip: нельзя отличить профиль от чужого файла,
 * нельзя проверить целостность и нельзя понять, совместима ли версия схемы. Манифест
 * лежит в корне архива под именем {@link #FILE_NAME}.
 *
 * <p>Версий две. {@code schemaVersion} читается из таблицы {@code schema_version} — это
 * то, что видит пользователь и что пишет {@link FlywayRunner}. {@code flywayVersion} —
 * максимум из {@code flyway_schema_history}: {@code FlywayRunner} намеренно сводит
 * версию к мажорной части, поэтому подверсии миграций без второго поля были бы
 * потеряны, и профиль «старее/новее» определялся бы неверно.
 *
 * <p>Пути в {@code components} — только относительные к корню workspace, проверяются
 * {@link WorkspaceLayout#isPortablePath(String)}. Секреты в опись не попадают.
 *
 * @param format        идентификатор формата, {@link #FORMAT}
 * @param createdAt     момент создания снимка
 * @param appVersion    версия приложения, создавшего профиль
 * @param schemaVersion версия схемы БД из таблицы {@code schema_version}
 * @param flywayVersion максимальная применённая миграция Flyway
 * @param components    опись файлов с контрольными суммами
 * @param plugins       закладка под плагины: идентификаторы и версии активных плагинов
 * @param flags         что включено в профиль — для восстановления и диагностики
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record WorkspaceManifest(
        @JsonProperty("format") String format,
        @JsonProperty("createdAt") String createdAt,
        @JsonProperty("appVersion") String appVersion,
        @JsonProperty("schemaVersion") Integer schemaVersion,
        @JsonProperty("flywayVersion") Integer flywayVersion,
        @JsonProperty("components") List<Component> components,
        @JsonProperty("plugins") List<PluginEntry> plugins,
        @JsonProperty("flags") Flags flags) {

    /** Текущая версия формата профиля. */
    public static final String FORMAT = "remembrancer-profile/1";

    /** Имя файла манифеста в корне архива. */
    public static final String FILE_NAME = "workspace-manifest.json";

    /**
     * Один файл в описи.
     *
     * @param path   путь относительно корня workspace
     * @param role   роль данных ({@link WorkspaceLayout.Role})
     * @param sha256 контрольная сумма содержимого
     * @param size   размер в байтах
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Component(
            @JsonProperty("path") String path,
            @JsonProperty("role") String role,
            @JsonProperty("sha256") String sha256,
            @JsonProperty("size") long size) {
    }

    /**
     * Плагин в описи.
     *
     * @param id      идентификатор плагина
     * @param version версия плагина
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record PluginEntry(
            @JsonProperty("id") String id,
            @JsonProperty("version") String version) {
    }

    /**
     * Что включено в профиль.
     *
     * @param includesArchives включены ли архивы сессий
     * @param includesModels   включены ли ONNX-модели (по умолчанию нет)
     * @param includesScratch  включена ли пользовательская зона {@code scratch/}
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Flags(
            @JsonProperty("includesArchives") boolean includesArchives,
            @JsonProperty("includesModels") boolean includesModels,
            @JsonProperty("includesScratch") boolean includesScratch) {

        /** Флаги по умолчанию: архивы включены, модели и scratch — нет. */
        public static Flags defaults() {
            return new Flags(true, false, false);
        }
    }

    /** Опись компонентов по пути — для быстрой проверки при восстановлении. */
    public Map<String, Component> componentsByPath() {
        return components == null
                ? Map.of()
                : components.stream()
                        .collect(java.util.stream.Collectors.toMap(
                                Component::path, component -> component, (left, right) -> right));
    }

    /** Версия для сравнения профилей; при отсутствии поля — 0. */
    public int versionForComparison() {
        if (flywayVersion != null) {
            return flywayVersion;
        }
        return schemaVersion == null ? 0 : schemaVersion;
    }

    /** Минимальная проверка: формат совпадает и обязательные поля заполнены. */
    public boolean isWellFormed() {
        return FORMAT.equals(format)
                && components != null
                && schemaVersion != null;
    }
}
