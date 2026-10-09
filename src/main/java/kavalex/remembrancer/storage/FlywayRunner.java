package kavalex.remembrancer.storage;

import jakarta.annotation.PostConstruct;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.output.MigrateResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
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
 * <p>Миграции запускаются программно (см. §9–§10 шага): используется тот же
 * {@link DataSource} ({@link SqliteDataSource}), что и остальное приложение,
 * поэтому соединение уже содержит загруженное расширение {@code vec0}
 * (D-SQLITE-VEC-EXTENSION) — это требуется, чтобы миграция могла создать
 * виртуальную таблицу {@code vec_embeddings} (D-VEC0-ALTER-DESTRUCTIVE).
 *
 * <p>Автоконфигурация Flyway в Boot отключена ({@code spring.flyway.enabled=false}),
 * чтобы миграция не выполнялась дважды (наш runner + {@code FlywayMigrationInitializer}).
 *
 * <p>Порядок: {@code FlywayRunner} зависит от {@code DataSource}, который зависит
 * от {@link WorkspaceInitializer} ({@code @Order(HIGHEST_PRECEDENCE)}) и
 * {@link VecExtensionLoader}, — к моменту миграции workspace создан, {@code vec0}
 * доступен. При любой ошибке — ERROR и прерывание старта (D-FAIL-FAST).
 */
@Component
public class FlywayRunner {

    private static final Logger log = LoggerFactory.getLogger(FlywayRunner.class);

    private final DataSource dataSource;

    public FlywayRunner(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    /**
     * Применяет миграции, обновляет {@code schema_version}, печатает диагностику.
     * При любой ошибке — ERROR и прерывание старта (D-FAIL-FAST).
     */
    @PostConstruct
    void migrate() {
        try {
            Flyway flyway = Flyway.configure()
                    .dataSource(dataSource)
                    .locations("classpath:db/migration")
                    .baselineOnMigrate(false)
                    .validateOnMigrate(true)
                    .load();

            var result = flyway.migrate();
            int version = currentVersion(flyway);
            updateSchemaVersion(version);
            logDiagnostics(version, result);
        } catch (RuntimeException e) {
            log.error("Flyway: миграция не удалась, запуск прерывается: {}", e.getMessage(), e);
            throw new IllegalStateException("Flyway: миграция не удалась", e);
        }
    }

    /** Текущая версия схемы по истории Flyway (0, если нет применённых). */
    private int currentVersion(Flyway flyway) {
        var current = flyway.info().current();
        if (current == null || current.getVersion() == null) {
            return 0;
        }
        return Integer.parseInt(current.getVersion().getVersion());
    }

    /** Пишет текущую версию в таблицу {@code schema_version} (FR-V-01). */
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
