package kavalex.remembrancer.config;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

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
    @Primary
    public ObjectMapper objectMapper() {
        return new ObjectMapper()
                .findAndRegisterModules()
                .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
    }

    /**
     * Маппер для пользовательских настроек {@code config/remembrancer.yml} (шаг F1
     * фундамента переноса).
     *
     * <p>Отдельный бин, а не {@code new YAMLMapper()} в сервисе: конфигурация маппера —
     * тоже конфигурация (ENGINEERING §3.5). JSON-маппер здесь не годится — файл
     * редактируется человеком и обязан оставаться YAML.
     */
    @Bean
    public ObjectMapper yamlMapper() {
        return new ObjectMapper(new YAMLFactory())
                .findAndRegisterModules()
                .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
    }
}
