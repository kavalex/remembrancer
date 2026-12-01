package kavalex.remembrancer.i18n;

import kavalex.remembrancer.properties.RemembrancerProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.Locale;
import java.util.ResourceBundle;

/**
 * Регистрирует {@link ResourceBundle} с UI-строками (шаг 00-06).
 *
 * <p>Язык задаётся настройкой {@code remembrancer.locale} (default {@code ru}).
 * Добавление языка — новый файл {@code messages_<lang>.properties} без изменений кода
 * (FR-I18N-03).
 *
 * <p><b>Один источник языка</b> (аудит 2026-11-20): раньше язык читался здесь через
 * {@code @Value}, а в {@link RemembrancerProperties} лежал второй, неиспользуемый
 * дефолт {@code ru}. Теперь берётся {@code properties.locale()} — правило
 * «дефолт в одном месте» (ENGINEERING §8) соблюдается.
 */
@Configuration
public class I18nConfig {

    @Bean
    public ResourceBundle uiMessages(RemembrancerProperties properties) {
        return ResourceBundle.getBundle("messages", Locale.forLanguageTag(properties.locale()));
    }
}
