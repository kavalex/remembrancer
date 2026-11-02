package kavalex.remembrancer.storage;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;

/**
 * Сборка {@link HikariDataSource} с общими для writer- и read-пулов настройками
 * (ENGINEERING §8, «дублирование конфигурации»).
 *
 * <p>Различаются только имя пула и {@code maximumPoolSize}; таймауты, {@code minimumIdle}
 * и {@code autoCommit} совпадают и заданы здесь один раз.
 *
 * <p>Флаг {@code readOnly} не выставляется: Xerial {@code SQLiteConnection} не позволяет
 * изменить read-only после создания соединения (DECISIONS 00/05), read-only —
 * ответственность сервисов.
 */
final class HikariPoolFactory {

    private static final long CONNECTION_TIMEOUT_MS = 30_000;
    private static final long IDLE_TIMEOUT_MS = 600_000;
    private static final long MAX_LIFETIME_MS = 1_800_000;

    private HikariPoolFactory() {
    }

    /**
     * Создаёт пул поверх {@link SqliteVecDataSource}.
     *
     * @param poolName      имя пула в логах и метриках
     * @param maxPoolSize   максимальное число соединений
     * @param dataSource    источник соединений (уже применяет {@code vec0} и {@code PRAGMA})
     */
    static HikariDataSource create(String poolName, int maxPoolSize, SqliteVecDataSource dataSource) {
        HikariConfig config = new HikariConfig();
        config.setPoolName(poolName);
        config.setDataSource(dataSource);
        config.setMaximumPoolSize(maxPoolSize);
        config.setMinimumIdle(1);
        config.setConnectionTimeout(CONNECTION_TIMEOUT_MS);
        config.setIdleTimeout(IDLE_TIMEOUT_MS);
        config.setMaxLifetime(MAX_LIFETIME_MS);
        config.setAutoCommit(true);
        return new HikariDataSource(config);
    }
}
