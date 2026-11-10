package kavalex.remembrancer.storage;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.flywaydb.core.api.output.MigrateResult;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Применяет Flyway-миграции при старте (шаг 00-04).
 *
 * <p>Миграции запускаются программно: используется {@code @Primary} writer
 * {@link DataSource} ({@link SqliteVecDataSource} через пул), поэтому соединение уже
 * содержит загруженное расширение {@code vec0} (D-SQLITE-VEC-EXTENSION) — это
 * требуется, чтобы миграция могла создать виртуальную таблицу {@code vec_embeddings}
 * (D-VEC0-ALTER-DESTRUCTIVE).
 *
 * <p>Автоконфигурация Flyway в Boot отключена ({@code spring.flyway.enabled=false}),
 * чтобы миграция не выполнялась дважды. Запуск {@link #migrate()} оркестрируется
 * {@code StartupInitializer} (ApplicationRunner) после подъёма контекста.
 * При любой ошибке — ERROR и прерывание старта (D-FAIL-FAST).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class FlywayRunner {

    private final DataSource dataSource;

    /**
     * Применяет миграции, обновляет {@code schema_version}, печатает диагностику.
     * При любой ошибке — ERROR и прерывание старта (D-FAIL-FAST).
     */
    public void migrate() {
        try {
            Flyway flyway = Flyway.configure()
                    .dataSource(dataSource)
                    .locations("classpath:db/migration")
                    .baselineOnMigrate(false)
                    .validateOnMigrate(true)
                    .load();

            MigrateResult result = flyway.migrate();
            int version = currentVersion(flyway);
            updateSchemaVersion(version);
            logDiagnostics(version, result);
        } catch (RuntimeException e) {
            log.error("Flyway: миграция не удалась, запуск прерывается: {}", e.getMessage(), e);
            throw new IllegalStateException("Flyway: миграция не удалась", e);
        }
    }

    /**
     * Текущая версия схемы по истории Flyway (0, если нет применённых).
     *
     * <p>В {@code schema_version.version} — колонка {@code INTEGER}, поэтому пишется только
     * мажорная часть. Если появится версионированная подверсия ({@code V2_1__…}), полный
     * номер остаётся доступен через {@code flyway.info().current().getVersion().getVersion()},
     * а факт потери точности фиксируется WARN в логе — иначе расхождение будет незаметным.
     */
    int currentVersion(Flyway flyway) {
        var current = flyway.info().current();
        if (current == null || current.getVersion() == null) {
            return 0;
        }
        return schemaVersion(current.getVersion());
    }

    /**
     * Извлекает мажорную часть версии миграции для записи в {@code schema_version}.
     *
     * @param version версия применённой миграции
     * @return мажорная часть (например, {@code 2} для {@code V2} и {@code V2_1})
     */
    static int schemaVersion(MigrationVersion version) {
        String full = version.getVersion();
        if (full != null && full.contains(".")) {
            int major = version.getMajor().intValueExact();
            log.warn("Flyway: схема V{}, в schema_version пишется major={} (полная версия — через flyway.info())",
                    full, major);
            return major;
        }
        return version.getMajor().intValueExact();
    }

    /**
     * Пишет текущую версию в таблицу {@code schema_version} (FR-V-01).
     */
    private void updateSchemaVersion(int version) {
        String sql = "INSERT OR REPLACE INTO schema_version(version, applied_at) VALUES (?, ?)";
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setInt(1, version);
            statement.setString(2, Instant.now().toString());
            statement.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("Не удалось обновить таблицу schema_version", e);
        }
    }

    private void logDiagnostics(int version, MigrateResult result) {
        log.info("Flyway: {} migration(s) applied", result.migrationsExecuted);
        log.info("Schema version: {}", version);
        log.info("Tables: {}", String.join(", ", listTables()));
    }

    private List<String> listTables() {
        List<String> tables = new ArrayList<>();
        String sql = "SELECT name FROM sqlite_master WHERE type IN ('table','view') "
                + "AND name NOT LIKE 'sqlite_%' ORDER BY name";
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement();
             ResultSet resultSet = statement.executeQuery(sql)) {
            while (resultSet.next()) {
                tables.add(resultSet.getString(1));
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Не удалось прочитать список таблиц", e);
        }
        return tables;
    }
}
