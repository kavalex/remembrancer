package kavalex.remembrancer.storage;

import com.zaxxer.hikari.HikariDataSource;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.DependsOn;
import org.springframework.stereotype.Component;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

/**
 * Диагностический лог состояния хранилища после старта (шаг 00-05, §11).
 *
 * <p>Печатает размеры пулов, фактические значения {@code PRAGMA} и признак
 * активной обработки. Упрощает отладку шагов 00-06 (pre-flight) и 00-07 (чат).
 *
 * <p>Выполняется после Flyway и очистки {@code processing}, чтобы отражать
 * итоговое состояние.
 */
@Component
@DependsOn({"flywayRunner", "processingRepository"})
public class PoolHealthCheck {

    private static final Logger log = LoggerFactory.getLogger(PoolHealthCheck.class);

    private final HikariDataSource writerDataSource;
    private final HikariDataSource readDataSource;
    private final ProcessingRepository processingRepository;

    public PoolHealthCheck(
            HikariDataSource writerDataSource,
            @Qualifier("readDataSource") HikariDataSource readDataSource,
            ProcessingRepository processingRepository) {
        this.writerDataSource = writerDataSource;
        this.readDataSource = readDataSource;
        this.processingRepository = processingRepository;
    }

    @PostConstruct
    void logStatus() {
        logPool("Writer pool", writerDataSource);
        logPool("Read pool  ", readDataSource);
        logPragmas();
        log.info("processing: active={}", processingRepository.isActive() ? 1 : 0);
    }

    private void logPool(String label, HikariDataSource dataSource) {
        int active = 0;
        int idle = 0;
        var poolMXBean = dataSource.getHikariPoolMXBean();
        if (poolMXBean != null) {
            active = poolMXBean.getActiveConnections();
            idle = poolMXBean.getIdleConnections();
        }
        log.info("{}: maxPoolSize={}, active={}, idle={}",
                label, dataSource.getMaximumPoolSize(), active, idle);
    }

    private void logPragmas() {
        try (Connection connection = writerDataSource.getConnection()) {
            log.info("PRAGMA: journal_mode={}, busy_timeout={}, synchronous={}, foreign_keys={}",
                    pragma(connection, "PRAGMA journal_mode"),
                    pragma(connection, "PRAGMA busy_timeout"),
                    pragma(connection, "PRAGMA synchronous"),
                    pragma(connection, "PRAGMA foreign_keys"));
        } catch (SQLException e) {
            throw new IllegalStateException("Не удалось прочитать PRAGMA-состояние", e);
        }
    }

    private String pragma(Connection connection, String sql) {
        try (Statement statement = connection.createStatement();
             ResultSet resultSet = statement.executeQuery(sql)) {
            return resultSet.next() ? resultSet.getString(1) : "?";
        } catch (SQLException e) {
            throw new IllegalStateException("Не удалось выполнить " + sql, e);
        }
    }
}
