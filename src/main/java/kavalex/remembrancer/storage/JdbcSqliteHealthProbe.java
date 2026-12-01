package kavalex.remembrancer.storage;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import javax.sql.DataSource;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.HashSet;
import java.util.Set;

/**
 * JDBC-реализация {@link SqliteHealthProbe} (шаг 00-06; проверки версии схемы, seed-строк
 * и состава таблиц — фаза 6, шаг 06-01).
 *
 * <p>Использует {@code @Primary} writer {@link DataSource}: соединение уже содержит
 * загруженное расширение {@code vec0} (D-SQLITE-VEC-EXTENSION), поэтому
 * {@code vec_version()} проверяет именно ту конфигурацию, с которой работает запись.
 *
 * <p>Соединение открывается на каждый вызов ({@code try-with-resources}); проверки
 * выполняются один раз при старте, поэтому пул не перегружается.
 */
@Slf4j
@Repository
@RequiredArgsConstructor
public class JdbcSqliteHealthProbe implements SqliteHealthProbe {

    /** Каталог миграций в classpath — источник ожидаемой версии схемы. */
    private static final String MIGRATIONS_PATTERN = "classpath:db/migration/V*.sql";

    /** Разделитель между версией и описанием в имени файла миграции. */
    private static final String MIGRATION_SEPARATOR = "__";

    /** Момент времени, который пишется в восстановленные seed-строки. */
    private static final String SEED_TIMESTAMP = "2026-01-01T00:00:00Z";

    private final DataSource dataSource;

    /** Writer-шаблон: в нём и читаются, и пишутся seed-строки. */
    private final JdbcTemplate jdbcTemplate;

    @Override
    public String productVersion() {
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery("SELECT 1")) {
            rs.next();
            return connection.getMetaData().getDatabaseProductVersion();
        } catch (SQLException e) {
            throw new IllegalStateException("SQLite недоступна: " + e.getMessage(), e);
        }
    }

    @Override
    public String vecVersion() {
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery("SELECT vec_version()")) {
            if (!rs.next() || rs.getString(1) == null) {
                throw new IllegalStateException("sqlite-vec: vec_version() не вернул значение");
            }
            return rs.getString(1);
        } catch (SQLException e) {
            throw new IllegalStateException("sqlite-vec недоступен: " + e.getMessage(), e);
        }
    }

    @Override
    public int appliedSchemaVersion() {
        Integer version = jdbcTemplate.queryForObject(
                "SELECT MAX(version) FROM schema_version", Integer.class);
        return version == null ? 0 : version;
    }

    @Override
    public int expectedSchemaVersion() {
        Resource[] migrations;
        try {
            migrations = new PathMatchingResourcePatternResolver()
                    .getResources(MIGRATIONS_PATTERN);
        } catch (IOException e) {
            throw new IllegalStateException("Не удалось прочитать список миграций: " + e.getMessage(), e);
        }
        int max = 0;
        for (Resource migration : migrations) {
            String name = migration.getFilename();
            if (name == null) {
                continue;
            }
            int separator = name.indexOf(MIGRATION_SEPARATOR);
            if (separator <= 0) {
                continue;
            }
            try {
                max = Math.max(max, Integer.parseInt(name.substring(0, separator)));
            } catch (NumberFormatException ignored) {
                // Имя миграции не разбирается как версия — пропускаем.
            }
        }
        return max;
    }

    @Override
    public Set<String> tableNames() {
        Set<String> names = new HashSet<>(
                jdbcTemplate.queryForList("SELECT name FROM sqlite_master WHERE type = 'table'",
                        String.class));
        return names;
    }

    @Override
    public boolean seedRowsPresent() {
        Integer soul = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM soul WHERE id = 1",
                Integer.class);
        Integer profile = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM user_profile WHERE id = 1", Integer.class);
        return soul != null && soul > 0 && profile != null && profile > 0;
    }

    @Override
    public void restoreSeedRows() {
        if (jdbcTemplate.queryForObject("SELECT COUNT(*) FROM soul WHERE id = 1", Integer.class) == 0) {
            jdbcTemplate.update("INSERT INTO soul (id, content, version, updated) VALUES (1, ?, 1, ?)",
                    readSeed("db/seed/soul.md"), SEED_TIMESTAMP);
            log.warn("Seed-строка soul (id=1) отсутствовала — восстановлена (D-F6)");
        }
        if (jdbcTemplate.queryForObject("SELECT COUNT(*) FROM user_profile WHERE id = 1",
                Integer.class) == 0) {
            jdbcTemplate.update("INSERT INTO user_profile (id, content, updated) VALUES (1, ?, ?)",
                    readSeed("db/seed/user_profile.md"), SEED_TIMESTAMP);
            log.warn("Seed-строка user_profile (id=1) отсутствовала — восстановлена (D-F6)");
        }
    }

    /**
     * Читает дефолт seed-строки из classpath.
     *
     * <p>Текст дублирует миграцию {@code V1__init.sql}, но миграция заморожена: Flyway
     * проверяет её контрольную сумму, поэтому изменить seed в SQL нельзя. Изменяемый
     * источник дефолта — ресурс {@code db/seed/*.md}.
     */
    private String readSeed(String resource) {
        try (InputStream in = getClass().getClassLoader().getResourceAsStream(resource)) {
            if (in == null) {
                throw new IllegalStateException("Ресурс дефолта не найден в classpath: " + resource);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("Не удалось прочитать дефолт seed-строки " + resource, e);
        }
    }
}
