package kavalex.remembrancer.services;

import kavalex.remembrancer.properties.RemembrancerProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * Единая точка запуска фоновых задач после стартовой инициализации (аудит фазы 06).
 *
 * <p>Раньше каждый из трёх мониторов планировал себя сам в {@code @PostConstruct}
 * и добавлял «магические» 30 секунд к первому тику: бины создаются до
 * {@code ApplicationRunner}, в котором {@code StartupInitializer} применяет миграции.
 * Это оставляло окно, в котором задачи уже запланированы, а таблиц ещё нет.
 *
 * <p>Теперь {@code StartupInitializer} вызывает
 * {@code start()} в конце {@code run()}, когда Flyway уже отработал, прерванные
 * операции возвращены в очередь, а аварийная сессия закрыта. Периоды берутся из
 * {@code RemembrancerProperties.Background}, а не из констант в коде.
 * {@code SmartLifecycle} здесь не подходит: его {@code start()} выполняется до
 * {@code ApplicationRunner}, то есть снова до миграций.
 *
 * <p>Порядок важен: сначала включается планировщик очереди ({@code started = true}),
 * затем монитор доступности (pre-flight уже делал HTTP-запрос, поэтому повторного
 * запроса при старте нет), и наконец монитор таймаута сессии.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BackgroundJobsStarter {

    private final PendingRetryScheduler pendingRetryScheduler;
    private final ResourceMonitor resourceMonitor;
    private final SessionEndService sessionEndService;
    private final RemembrancerProperties properties;

    public void start() {
        RemembrancerProperties.Background background = properties.background();
        Duration retry = background.retry();
        Duration resourceCheck = background.resourceCheck();
        Duration sessionTimeout = background.sessionTimeout();

        pendingRetryScheduler.start(retry);
        resourceMonitor.start(resourceCheck);
        sessionEndService.startTimeoutMonitor(sessionTimeout);
        log.info("Фоновые задачи запущены: retry={}, resource={}, session-timeout={}",
                retry, resourceCheck, sessionTimeout);
    }
}
