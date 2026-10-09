package kavalex.remembrancer.i18n;

import org.springframework.beans.factory.annotation.Value;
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
 */
@Configuration
public class I18nConfig {

    @Bean
    public ResourceBundle uiMessages(@Value("${remembrancer.locale:ru}") String locale) {
        return ResourceBundle.getBundle("messages", Locale.forLanguageTag(locale));
    }
}
