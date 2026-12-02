package kavalex.remembrancer.storage;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.sqlite.SQLiteConfig;
import org.sqlite.SQLiteDataSource;

import javax.sql.DataSource;
import java.io.PrintWriter;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.util.logging.Logger;

/**
 * {@link DataSource} SQLite с загруженным расширением {@code vec0} (шаг 00-03, 00-05).
 *
 * <p>Реализует {@link DataSource} через композицию вендорного
 * {@link org.sqlite.SQLiteDataSource} (не наследование): вендорный тип не протекает
 * в API приложения (ENGINEERING §1). Настраивает {@link SQLiteConfig}
 * ({@code enableLoadExtension(true)} + обязательные PRAGMA), каждое соединение
 * получает {@code vec0} через {@link VecExtensionLoader}.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SqliteVecDataSource implements DataSource {

    private final VecExtensionLoader vecExtensionLoader;
    private final WorkspaceInitializer workspace;

    private SQLiteDataSource delegate;
    private Path dbPath;

    /**
     * Инициализация вендорного делегата (ENGINEERING §3.4: конфигурация ресурса — в
     * {@code @PostConstruct}, а не в конструкторе бина с инжекцией через Lombok).
     */
    @jakarta.annotation.PostConstruct
    void initDelegate() {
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

        this.delegate = new SQLiteDataSource(config);
        this.delegate.setUrl("jdbc:sqlite:" + dbPath);
        // Две отдельные @PostConstruct-инструкции в одном бине не имеют гарантированного
        // порядка (на практике он меняется при добавлении новых бинов). Вызываем проверку
        // явно, чтобы delegate никогда не был null.
        verifyAtStartup();
    }

    /**
     * Startup-проверка (до открытия окна): открыть соединение, загрузить vec0,
     * выполнить {@code SELECT vec_version()}, вывести диагностику.
     * При любой ошибке — ERROR и прерывание старта (D-FAIL-FAST).
     */
    void verifyAtStartup() {
        try (Connection connection = getConnection()) {
            log.info("SQLite version: {}", vecExtensionLoader.sqliteVersion(connection));
            log.info("sqlite-vec version: {}", vecExtensionLoader.vecVersion(connection));
            log.info("DB path: {}", dbPath.toAbsolutePath());
            log.info("Workspace: {}", dbPath.getParent().toAbsolutePath());
        } catch (SQLException e) {
            throw new IllegalStateException("Проверка SQLite/sqlite-vec при старте не пройдена", e);
        }
    }

    /**
     * Каждое новое соединение требует повторной загрузки {@code vec0}
     * ({@code load_extension} действует на уровне соединения).
     */
    @Override
    public Connection getConnection() throws SQLException {
        return loadVecExtension(delegate.getConnection());
    }

    @Override
    public Connection getConnection(String username, String password) throws SQLException {
        return loadVecExtension(delegate.getConnection(username, password));
    }

    private Connection loadVecExtension(Connection connection) throws SQLException {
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

    @Override
    public PrintWriter getLogWriter() throws SQLException {
        return delegate.getLogWriter();
    }

    @Override
    public void setLogWriter(PrintWriter out) throws SQLException {
        delegate.setLogWriter(out);
    }

    @Override
    public void setLoginTimeout(int seconds) throws SQLException {
        delegate.setLoginTimeout(seconds);
    }

    @Override
    public int getLoginTimeout() throws SQLException {
        return delegate.getLoginTimeout();
    }

    @Override
    public Logger getParentLogger() throws SQLFeatureNotSupportedException {
        return delegate.getParentLogger();
    }

    @Override
    public <T> T unwrap(Class<T> iface) throws SQLException {
        return delegate.unwrap(iface);
    }

    @Override
    public boolean isWrapperFor(Class<?> iface) throws SQLException {
        return delegate.isWrapperFor(iface);
    }
}
