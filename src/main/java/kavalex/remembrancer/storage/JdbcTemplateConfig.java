package kavalex.remembrancer.storage;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;

import javax.sql.DataSource;

/**
 * Два {@link JdbcTemplate}: writer (единственный писатель) и read (параллельные чтения)
 * — шаг 04-00, D-CONCURRENCY, D-READ-POOL-JDBCTEMPLATE.
 *
 * <p><b>Почему оба бина объявлены явно.</b> Boot-автоконфигурация
 * ({@code JdbcTemplateConfiguration}) создаёт {@code JdbcTemplate} под условием
 * {@code @ConditionalOnMissingBean(JdbcOperations.class)}, то есть на <i>любой</i> бин этого типа.
 * Как только объявлен read-шаблон, автоконфигурация отключается и без явного writer-бина
 * в контексте не осталось бы ни одного {@code JdbcTemplate}. Поэтому writer-бин объявлен здесь
 * с {@link Primary}.
 *
 * <p><b>Правило выбора пула</b> (ENGINEERING §1):
 * <ul>
 *     <li>запись и чтение <b>внутри</b> {@code transactionTemplate.execute(...)} /
 *         {@code @Transactional} — только {@code jdbcTemplate} (writer-pool):
 *         иначе соединение не увидит незакоммиченных данных своей транзакции;</li>
 *     <li>самостоятельные чтения для отображения и поиска — {@code readJdbcTemplate}
 *         (read-pool, {@code maximumPoolSize=4}), чтобы поиск не вставал в очередь
 *         за записью (NFR-PF-04).</li>
 * </ul>
 *
 * <p>Управление транзакциями — на writer-pool, и менеджер объявлен <b>явно</b> (05-audit-27):
 * раньше он полагался на автоконфигурацию поверх {@code @Primary} {@link DataSource}, то есть
 * критичная инфраструктура держалась на условии {@code @ConditionalOnSingleCandidate}.
 * В проекте, где DataSource/Flyway/ChatClient уже выведены из автоконфигурации, скрытая
 * зависимость того же класса неуместна. Read-only транзакции не используются — чтения
 * нетранзакционные.
 */
@Configuration
public class JdbcTemplateConfig {

    /**
     * Writer-шаблон по умолчанию: все записи и все чтения внутри транзакций.
     *
     * @param dataSource {@code @Primary} writer-pool ({@code maximumPoolSize=1})
     * @return шаблон поверх writer-пула
     */
    @Bean
    @Primary
    public JdbcTemplate jdbcTemplate(@Qualifier("writerDataSource") DataSource dataSource) {
        return new JdbcTemplate(dataSource);
    }

    /**
     * Read-шаблон для самостоятельных чтений ({@code maximumPoolSize=4}).
     *
     * @param dataSource read-pool
     * @return шаблон поверх read-пула
     */
    @Bean("readJdbcTemplate")
    public JdbcTemplate readJdbcTemplate(@Qualifier("readDataSource") DataSource dataSource) {
        return new JdbcTemplate(dataSource);
    }

    /**
     * Менеджер транзакций поверх writer-пула.
     *
     * <p>Все {@code @Transactional(propagation = MANDATORY)} репозиториев и
     * {@code TransactionTemplate} оркестраторов работают через этот бин. Явное объявление
     * делает зависимость видимой и не даёт автоконфигурации «угадать» пул по
     * {@code @Primary}, если в контексте появится третий {@link DataSource}.
     *
     * @param dataSource {@code @Primary} writer-pool
     * @return менеджер транзакций writer-пула
     */
    @Bean
    @Primary
    public PlatformTransactionManager transactionManager(
            @Qualifier("writerDataSource") DataSource dataSource) {
        return new JdbcTransactionManager(dataSource);
    }
}
