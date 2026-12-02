package kavalex.remembrancer.storage;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * План восстановления, подготовленный сервисом и применяемый при следующем старте
 * (шаг F3/F4 фундамента переноса).
 *
 * <p>Файл JSON лежит по пути {@link WorkspaceLayout#restoreDirectory(java.nio.file.Path)}
 * {@code /plan.json}. Его наличие — единственный признак того, что старт должен не
 * просто открыть БД, а сначала восстановить профиль.
 *
 * <p>Записывается в первой фазе (приложение работает), читается во второй — до открытия
 * первого соединения с БД. Между фазами приложение обязано завершиться: иначе данные,
 * записанные после подготовки, будут потеряны при замене БД.
 *
 * @param sourceArchive путь к исходному архиву (только для сообщений и журнала)
 * @param stagedDir     каталог со распакованными файлами, относительно корня workspace
 * @param schemaVersion версия схемы восстанавливаемой БД
 * @param flywayVersion версия миграций восстанавливаемой БД
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record RestorePlan(
        @JsonProperty("sourceArchive") String sourceArchive,
        @JsonProperty("stagedDir") String stagedDir,
        @JsonProperty("schemaVersion") Integer schemaVersion,
        @JsonProperty("flywayVersion") Integer flywayVersion,
        @JsonProperty("components") List<Component> components) {

    /** Имя файла плана в каталоге восстановления. */
    public static final String FILE_NAME = "plan.json";

    /** Имя каталога со распакованными файлами внутри каталога восстановления. */
    public static final String STAGED_DIRECTORY = "staged";

    /**
     * Компонент к применению.
     *
     * @param path    путь относительно корня workspace
     * @param role    роль данных
     * @param staged  путь внутри staged-каталога
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Component(
            @JsonProperty("path") String path,
            @JsonProperty("role") String role,
            @JsonProperty("staged") String staged) {
    }
}
