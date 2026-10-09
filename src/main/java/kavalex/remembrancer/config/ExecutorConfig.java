package kavalex.remembrancer.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/**
 * Именованные пулы потоков приложения (ENGINEERING §3.5).
 *
 * <p>{@code preFlightExecutor} — pre-flight и повтор диагностики; {@code chatExecutor} —
 * вызовы LLM из чат-формы. Оба однопоточные и демонические: фоновые задачи не должны
 * удерживать JVM. Закрываются Spring автоматически при остановке контекста — ручной
 * {@code @PreDestroy} не требуется.
 */
@Configuration
public class ExecutorConfig {

    @Bean("preFlightExecutor")
    public ThreadPoolTaskExecutor preFlightExecutor() {
        return singleThreadExecutor("pre-flight-");
    }

    @Bean("chatExecutor")
    public ThreadPoolTaskExecutor chatExecutor() {
        return singleThreadExecutor("chat-llm-");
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
