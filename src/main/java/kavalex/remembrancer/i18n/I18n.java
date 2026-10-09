package kavalex.remembrancer.i18n;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ResourceBundle;

/**
 * Обёртка над {@link ResourceBundle} для использования в JavaFX-компонентах (шаг 00-06).
 *
 * <p>Все UI-строки — в {@code messages_<lang>.properties} (FR-I18N). При отсутствии
 * ключа возвращается сам ключ в угловых скобках, чтобы не падать в UI.
 */
@Component
@RequiredArgsConstructor
public class I18n {

    private final ResourceBundle bundle;

    public String get(String key) {
        return bundle.containsKey(key) ? bundle.getString(key) : "!" + key + "!";
    }
}
