package kavalex.remembrancer.storage;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Read-pool — параллельные чтения во время записи (шаг 00-05, D-CONCURRENCY).
 *
 * <p>{@code maximumPoolSize=4–8} (по умолчанию 4) обслуживает {@code SearchService},
 * {@code RetrievalService} и т. п. Инжектится явно через
 * {@code @Qualifier("readDataSource")}; без квалификатора Spring отдаст
 * {@code @Primary} writer-pool.
 *
 * <p>Соединения берутся у {@link SqliteVecDataSource} (уже умеет загружать {@code vec0}
 * и применять обязательные {@code PRAGMA} на каждое соединение). Флаг {@code readOnly}
 * на пуле не выставлен: Xerial {@code SQLiteConnection} не позволяет менять read-only
 * после создания соединения (см. DECISIONS 00/05); read-only — ответственность сервисов
 * (шаг 00-05, §4).
 *
 * <p><b>Жизненный цикл (ENGINEERING §3.4):</b> {@link HikariDataSource} реализует
 * {@link java.io.Closeable}, поэтому Spring закрывает пул сам (inferred destroy method).
 */
@Configuration
public class ReadDataSourceConfig {

    @Bean("readDataSource")
    public HikariDataSource readDataSource(
            SqliteVecDataSource sqliteVecDataSource,
            @Value("${remembrancer.db.read.max-pool-size:4}") int maxPoolSize
    ) {
        HikariConfig config = new HikariConfig();
        config.setPoolName("ReadPool");
        config.setDataSource(sqliteVecDataSource);
        config.setMaximumPoolSize(maxPoolSize);
        config.setMinimumIdle(1);
        config.setConnectionTimeout(30_000);
        config.setIdleTimeout(600_000);
        config.setMaxLifetime(1_800_000);
        config.setAutoCommit(true);
        return new HikariDataSource(config);
    }
}
