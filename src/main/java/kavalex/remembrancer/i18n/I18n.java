package kavalex.remembrancer.i18n;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.text.MessageFormat;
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

    /**
     * Возвращает строку по ключу с форматированием через {@link MessageFormat}.
     *
     * <p>Форматирование — в локали бандла, а не в локали JVM (аудит 2026-11-20):
     * {@code MessageFormat.format(String, Object...)} берёт
     * {@code Locale.getDefault(Locale.Category.FORMAT)}, и при {@code locale=en} на
     * русской машине числа выходили с русским разделителем разрядов.
     *
     * @param key  ключ в {@code messages_<lang>.properties}
     * @param args аргументы для {@code {0}}, {1}}, …
     * @return отформатированная строка
     */
    public String get(String key, Object... args) {
        return new MessageFormat(get(key), bundle.getLocale()).format(args);
    }
}
