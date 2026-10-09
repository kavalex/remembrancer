package kavalex.remembrancer.storage;

import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.sqlite.SQLiteConfig;
import org.sqlite.SQLiteConnection;
import org.sqlite.SQLiteDataSource;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;

/**
 * Минимальный {@link javax.sql.DataSource} для SQLite (шаг 00-03).
 *
 * <p>Создаёт {@link SQLiteConfig} один раз ({@code enableLoadExtension(true)}),
 * возвращает соединения с уже загруженным {@code vec0}. Путь к БД —
 * {@code <workspace>/remembrancer.db}.
 *
 * <p>Появление бина типа {@code DataSource} подавляет автоконфигурацию HikariCP
 * ({@code @ConditionalOnMissingBean(DataSource)} в Boot 4.1) — критерий №8.
 * Пул соединений появится в шаге 00-05.
 *
 * <p>Соединения не держатся как поля: открываются/закрываются только в момент
 * проверки (п.9 шага 00-03). Управление соединениями — шаг 00-05.
 */
@Component
public class SqliteDataSource extends SQLiteDataSource {

    private static final Logger log = LoggerFactory.getLogger(SqliteDataSource.class);

    private final VecExtensionLoader vecExtensionLoader;
    private final Path dbPath;

    public SqliteDataSource(WorkspaceInitializer workspace, VecExtensionLoader vecExtensionLoader) {
        this.vecExtensionLoader = vecExtensionLoader;
        this.dbPath = workspace.getDbPath();

        SQLiteConfig config = new SQLiteConfig();
        config.enableLoadExtension(true);
        // Обязательные PRAGMA (шаг 00-05, D-CONCURRENCY). Применяются Xerial на каждом
        // соединении при создании — Hikari connectionInitSql не поддерживает несколько
        // операторов сразу (Xerial выполняет только первый), поэтому задаём их здесь.
        config.setJournalMode(SQLiteConfig.JournalMode.WAL);
        config.setBusyTimeout(5000);
        config.setSynchronous(SQLiteConfig.SynchronousMode.NORMAL);
        config.enforceForeignKeys(true);
        setConfig(config);
        setUrl("jdbc:sqlite:" + dbPath);
    }

    /**
     * Startup-проверка (до открытия окна, п.6): открыть соединение, загрузить vec0,
     * выполнить {@code SELECT vec_version()}, вывести диагностику (п.7).
     * При любой ошибке — ERROR и прерывание старта (D-FAIL-FAST).
     */
    @PostConstruct
    void verifyAtStartup() {
        try (Connection connection = getConnection(null, null)) {
            String sqliteVersion = vecExtensionLoader.sqliteVersion(connection);
            String vecVersion = vecExtensionLoader.vecVersion(connection);
            log.info("SQLite version: {}", sqliteVersion);
            log.info("sqlite-vec version: {}", vecVersion);
            log.info("DB path: {}", dbPath.toAbsolutePath());
            log.info("Workspace: {}", dbPath.getParent().toAbsolutePath());
        } catch (SQLException e) {
            log.error("Проверка SQLite/sqlite-vec при старте не пройдена: {}", e.getMessage(), e);
            throw new IllegalStateException("Проверка SQLite/sqlite-vec при старте не пройдена", e);
        }
    }

    /**
     * Каждое новое соединение требует повторной загрузки {@code vec0}
     * ({@code load_extension} действует на уровне соединения).
     */
    @Override
    public SQLiteConnection getConnection(String user, String password) throws SQLException {
        SQLiteConnection connection = super.getConnection(user, password);
        try {
            vecExtensionLoader.load(connection);
            return connection;
        } catch (SQLException | RuntimeException e) {
            try {
                connection.close();
            } catch (SQLException suppressed) {
                e.addSuppressed(suppressed);
            }
            throw e;
        }
    }
}
