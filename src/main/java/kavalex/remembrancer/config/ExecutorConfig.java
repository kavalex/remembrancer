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
 * <p>Все три бина — управляемые Spring {@code ThreadPoolTask*} без {@code Executors.new*}
 * (ENGINEERING §3.5). Каждый закрывается явным {@link PreDestroy} (§3.4: у каждого
 * владеемого ресурса должна быть явная точка освобождения, а не только inferred
 * {@code DisposableBean}).
 */
@Configuration
public class ExecutorConfig {

    private ThreadPoolTaskExecutor preFlightExecutor;
    private ThreadPoolTaskExecutor chatExecutor;
    private ThreadPoolTaskScheduler sessionTimeoutScheduler;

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
