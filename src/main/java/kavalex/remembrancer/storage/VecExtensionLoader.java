package kavalex.remembrancer.storage;

import org.springframework.stereotype.Component;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

/**
 * Загружает расширение sqlite-vec ({@code vec0}) в конкретное соединение SQLite
 * (D-SQLITE-VEC-EXTENSION: {@code enableLoadExtension(true)} + {@code load_extension}).
 *
 * <p>{@code load_extension} действует на уровне соединения — каждое новое соединение
 * требует повторной загрузки. В шаге 00-05 бин будет вызываться для каждого нового
 * соединения пула через {@code connection-init-sql}.
 *
 * <p>{@code SQLiteConnection.loadExtension(path)} в sqlite-jdbc 3.53.2.1 отсутствует
 * (проверено javap) → используется raw SQL {@code SELECT load_extension('...')}.
 * PreparedStatement здесь невозможен: {@code load_extension} не поддерживает параметры,
 * поэтому путь экранируется вручную (путь формируется приложением, не user input).
 */
@Component
public class VecExtensionLoader {

    private final NativeLibraryLoader nativeLibraryLoader;

    public VecExtensionLoader(NativeLibraryLoader nativeLibraryLoader) {
        this.nativeLibraryLoader = nativeLibraryLoader;
    }

    /**
     * Загружает {@code vec0} в указанное соединение.
     *
     * @throws SQLException если расширение не найдено или load_extension вернул ошибку
     */
    public void load(Connection connection) throws SQLException {
        String path = nativeLibraryLoader.loadVec0();
        String escapedPath = path.replace("'", "''");
        try (Statement statement = connection.createStatement()) {
            statement.execute("SELECT load_extension('" + escapedPath + "')");
        } catch (SQLException e) {
            throw new SQLException("Не удалось загрузить расширение sqlite-vec: " + path, e);
        }
    }

    /** Версия sqlite-vec, например {@code v0.1.9}. Требует загруженного vec0. */
    public String vecVersion(Connection connection) throws SQLException {
        return queryString(connection, "SELECT vec_version()");
    }

    /** Версия встроенного SQLite-движка драйвера. */
    public String sqliteVersion(Connection connection) throws SQLException {
        return queryString(connection, "SELECT sqlite_version()");
    }

    private String queryString(Connection connection, String sql) throws SQLException {
        try (Statement statement = connection.createStatement();
             ResultSet resultSet = statement.executeQuery(sql)) {
            if (!resultSet.next()) {
                throw new SQLException("Пустой результат запроса: " + sql);
            }
            return resultSet.getString(1);
        }
    }
}
