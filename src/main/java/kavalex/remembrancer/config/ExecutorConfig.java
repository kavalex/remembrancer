package kavalex.remembrancer.config;

import jakarta.annotation.PreDestroy;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

/**
 * Именованные пулы потоков приложения (ENGINEERING §3.5).
 *
 * <p>{@code preFlightExecutor} — pre-flight и повтор диагностики; {@code chatExecutor} —
 * вызовы LLM из чат-формы. Оба однопоточные и демонические: фоновые задачи не должны
 * удерживать JVM.
 *
 * <p>{@code sessionTimeoutScheduler} — демонический планировщик монитора таймаута
 * неактивности сессии (шаг 01-04, WF-2 §4.1).
 *
 * <p>{@code resourceMonitorScheduler} и {@code pendingScheduler} — планировщики фазы 6
 * (шаг 06-04): первый опрашивает доступность LLM, второй повторяет отложенные
 * операции. Они разведены намеренно: обработка очереди занимает время (суммаризация —
 * HTTP-вызов к модели), и в общем пуле она заблокировала бы проверку доступности.
 *
 * <p>Все бины — управляемые Spring {@code ThreadPoolTask*} без {@code Executors.new*}
 * (ENGINEERING §3.5). Каждый закрывается явным {@link PreDestroy} (§3.4: у каждого
 * владеемого ресурса должна быть явная точка освобождения, а не только inferred
 * {@code DisposableBean}).
 */
@Configuration
public class ExecutorConfig {

    private ThreadPoolTaskExecutor preFlightExecutor;
    private ThreadPoolTaskExecutor chatExecutor;
    private ThreadPoolTaskScheduler sessionTimeoutScheduler;
    private ThreadPoolTaskScheduler resourceMonitorScheduler;
    private ThreadPoolTaskScheduler pendingScheduler;

    @Bean("preFlightExecutor")
    public ThreadPoolTaskExecutor preFlightExecutor() {
        this.preFlightExecutor = singleThreadExecutor("pre-flight-");
        return this.preFlightExecutor;
    }

    @Bean("chatExecutor")
    public ThreadPoolTaskExecutor chatExecutor() {
        this.chatExecutor = singleThreadExecutor("chat-llm-");
        return this.chatExecutor;
    }

    @Bean("sessionTimeoutScheduler")
    public ThreadPoolTaskScheduler sessionTimeoutScheduler() {
        ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(1);
        scheduler.setDaemon(true);
        scheduler.setThreadNamePrefix("session-timeout-scheduler-");
        scheduler.initialize();
        this.sessionTimeoutScheduler = scheduler;
        return scheduler;
    }

    /**
     * Планировщик монитора доступности LLM (шаг 06-04).
     */
    @Bean("resourceMonitorScheduler")
    public ThreadPoolTaskScheduler resourceMonitorScheduler() {
        ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(1);
        scheduler.setDaemon(true);
        scheduler.setThreadNamePrefix("resource-monitor-scheduler-");
        scheduler.initialize();
        this.resourceMonitorScheduler = scheduler;
        return scheduler;
    }

    /**
     * Планировщик auto-retry очереди отложенных операций (шаг 06-04).
     *
     * <p>Отдельный от монитора: обработка очереди выполняет HTTP-вызовы к модели и
     * занимает секунды-минуты, а монитор должен опрашивать доступность независимо.
     */
    @Bean("pendingScheduler")
    public ThreadPoolTaskScheduler pendingScheduler() {
        ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(1);
        scheduler.setDaemon(true);
        scheduler.setThreadNamePrefix("pending-retry-scheduler-");
        scheduler.initialize();
        this.pendingScheduler = scheduler;
        return scheduler;
    }

    /**
     * Явное закрытие пулов (ENGINEERING §3.4/§3.5). {@code shutdown()} не блокирует
     * остановку контекста дольше разумного: пулы демонические и однопоточные.
     */
    @PreDestroy
    void shutdown() {
        shutdownQuietly(preFlightExecutor);
        shutdownQuietly(chatExecutor);
        if (sessionTimeoutScheduler != null) {
            sessionTimeoutScheduler.shutdown();
        }
        if (resourceMonitorScheduler != null) {
            resourceMonitorScheduler.shutdown();
        }
        if (pendingScheduler != null) {
            pendingScheduler.shutdown();
        }
    }

    private static void shutdownQuietly(ThreadPoolTaskExecutor executor) {
        if (executor != null) {
            executor.shutdown();
        }
    }

    private ThreadPoolTaskExecutor singleThreadExecutor(String threadNamePrefix) {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(1);
        executor.setMaxPoolSize(1);
        executor.setThreadNamePrefix(threadNamePrefix);
        executor.setDaemon(true);
        executor.initialize();
        return executor;
    }
}
