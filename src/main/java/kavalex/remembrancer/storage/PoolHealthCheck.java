package kavalex.remembrancer.storage;

import com.zaxxer.hikari.HikariDataSource;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

/**
 * Диагностический лог состояния хранилища после старта (шаг 00-05, §11).
 *
 * <p>Печатает размеры пулов, фактические значения {@code PRAGMA} и признак
 * активной обработки. Выполняется на {@link ApplicationReadyEvent} — после того,
 * как {@code StartupInitializer} применил миграции и очистил висящую {@code processing},
 * то есть отражает итоговое состояние. Диагностика не прерывает старт: ошибки
 * чтения только логируются (ENGINEERING §3.4).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PoolHealthCheck {

    @Qualifier("writerDataSource")
    private final HikariDataSource writerDataSource;

    @Qualifier("readDataSource")
    private final HikariDataSource readDataSource;

    private final ProcessingRepository processingRepository;

    @EventListener(ApplicationReadyEvent.class)
    public void logStatus() {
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
            log.warn("Не удалось прочитать PRAGMA-состояние: {}", e.getMessage());
        }
    }

    private String pragma(Connection connection, String sql) {
        try (Statement statement = connection.createStatement();
             ResultSet resultSet = statement.executeQuery(sql)) {
            return resultSet.next() ? resultSet.getString(1) : "?";
        } catch (SQLException e) {
            log.warn("Не удалось выполнить {}: {}", sql, e.getMessage());
            return "?";
        }
    }
}
