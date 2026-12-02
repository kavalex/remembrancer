package kavalex.remembrancer.config;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Единый {@link ObjectMapper} приложения (C-01).
 *
 * <p>Автоконфигурация Jackson в Spring Boot включается только вместе с веб-слоем;
 * это десктоп-приложение без {@code spring-boot-starter-web}, поэтому бин объявлен
 * явно. Один настроенный экземпляр вместо {@code new ObjectMapper()} в каждом классе
 * (ENGINEERING §3.5).
 *
 * <p>Настройки (05-audit-36): {@code findAndRegisterModules()} подключает найденные в
 * classpath модули (в частности, типы даты/времени), а неизвестные поля не ломают разбор —
 * формат ответов Ollama и архивных файлов может расширяться, и падать из-за нового поля
 * не нужно. Потребители: {@code services/SessionArchiveService} и другие компоненты,
 * разбирающие JSON локальных архивов (ответ Ollama разбирается самим Spring AI).
 */
@Configuration
public class JacksonConfig {

    @Bean
    public ObjectMapper objectMapper() {
        return new ObjectMapper()
                .findAndRegisterModules()
                .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
    }
}
