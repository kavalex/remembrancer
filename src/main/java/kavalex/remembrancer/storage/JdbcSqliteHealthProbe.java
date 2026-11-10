package kavalex.remembrancer.storage;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

/**
 * JDBC-реализация {@link SqliteHealthProbe} (шаг 00-06).
 *
 * <p>Использует {@code @Primary} writer {@link DataSource}: соединение уже содержит
 * загруженное расширение {@code vec0} (D-SQLITE-VEC-EXTENSION), поэтому
 * {@code vec_version()} проверяет именно ту конфигурацию, с которой работает запись.
 *
 * <p>Соединение открывается на каждый вызов ({@code try-with-resources}); проверки
 * выполняются один раз при старте, поэтому пул не перегружается.
 */
@Repository
@RequiredArgsConstructor
public class JdbcSqliteHealthProbe implements SqliteHealthProbe {

    private final DataSource dataSource;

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
}
