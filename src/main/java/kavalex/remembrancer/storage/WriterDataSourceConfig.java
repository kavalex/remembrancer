package kavalex.remembrancer.storage;

import com.zaxxer.hikari.HikariDataSource;
import kavalex.remembrancer.properties.RemembrancerProperties;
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
 * и применять обязательные {@code PRAGMA} на каждое соединение). Общие настройки пула
 * собраны в {@link HikariPoolFactory}.
 *
 * <p><b>Жизненный цикл (ENGINEERING §3.4):</b> {@link HikariDataSource} реализует
 * {@link java.io.Closeable}, поэтому Spring закрывает пул сам (inferred destroy method).
 */
@Configuration
public class WriterDataSourceConfig {

    /**
     * @param sqliteVecDataSource соединения с загруженным {@code vec0}
     * @param properties          конфигурация: размер пула — {@code remembrancer.db.writer.max-pool-size}
     * @return writer-пул
     */
    @Bean
    @Primary
    public HikariDataSource writerDataSource(
            SqliteVecDataSource sqliteVecDataSource,
            RemembrancerProperties properties
    ) {
        return HikariPoolFactory.create("WriterPool", properties.db().writer().maxPoolSize(),
                sqliteVecDataSource);
    }
}
