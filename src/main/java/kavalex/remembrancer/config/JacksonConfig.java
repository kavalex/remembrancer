package kavalex.remembrancer.config;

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
 */
@Configuration
public class JacksonConfig {

    @Bean
    public ObjectMapper objectMapper() {
        return new ObjectMapper();
    }
}
