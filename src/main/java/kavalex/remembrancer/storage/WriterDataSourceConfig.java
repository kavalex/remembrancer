package kavalex.remembrancer.storage;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

/**
 * Writer-pool — единственный писатель в SQLite (шаг 00-05, D-CONCURRENCY).
 *
 * <p>{@code maximumPoolSize=1} сериализует запись на уровне пула: SQLite допускает
 * только одну writer-сессию, WAL даёт параллельные чтения. Пул помечен
 * {@link Primary}: он используется везде, где {@link javax.sql.DataSource}
 * инжектируется без квалификатора (Flyway, будущий {@code @Transactional}).
 *
 * <p>Соединения берутся у {@link SqliteVecDataSource} (уже умеет загружать {@code vec0}
 * и применять обязательные {@code PRAGMA} на каждое соединение).
 *
 * <p><b>Жизненный цикл (ENGINEERING §3.4):</b> {@link HikariDataSource} реализует
 * {@link java.io.Closeable}, поэтому Spring закрывает пул сам (inferred destroy method).
 */
@Configuration
public class WriterDataSourceConfig {

    @Bean
    @Primary
    public HikariDataSource writerDataSource(
            SqliteVecDataSource sqliteVecDataSource,
            @Value("${remembrancer.db.writer.max-pool-size:1}") int maxPoolSize
    ) {
        HikariConfig config = new HikariConfig();
        config.setPoolName("WriterPool");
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
