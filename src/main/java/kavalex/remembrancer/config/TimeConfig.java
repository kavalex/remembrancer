package kavalex.remembrancer.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

/**
 * Единые часы приложения (шаг 06-03).
 *
 * <p>Очередь отложенных операций считает паузы backoff от «сейчас», и проверять это
 * поведение нужно детерминированно: с {@link Instant#now()} тест зависел бы от
 * реального времени. Поэтому сервисы очереди получают {@link Clock} из контекста, а
 * тесты подставляют фиксированный.
 *
 * <p>Отдельный бин, а не статический вызов, — иначе подменить время в тестах нельзя
 * (ENGINEERING §3.5: именованные управляемые ресурсы вместо скрытых статических).
 */
@Configuration
public class TimeConfig {

    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }
}
