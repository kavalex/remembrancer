package kavalex.remembrancer.i18n;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Проверяет, что все бандлы сообщений содержат одинаковый набор ключей (шаг 05-06).
 *
 * <p>{@link I18n#get(String)} для отсутствующего ключа молча возвращает {@code "!key!"},
 * поэтому пропущенный перевод не ломает ни один тест — расхождение можно заметить только
 * явной проверкой. Тест сравнивает наборы ключей {@code messages.properties} (базовый,
 * русский по умолчанию), {@code messages_ru.properties} и {@code messages_en.properties}.
 */
class I18nBundleParityTest {

    private static final String BASE = "messages.properties";
    private static final String RU = "messages_ru.properties";
    private static final String EN = "messages_en.properties";

    @Test
    void allBundlesContainSameKeys() throws IOException {
        Set<String> base = keys(BASE);

        assertTrue(base.size() > 100, "базовый бандл подозрительно мал: " + base.size());
        assertEquals(base, keys(RU), "набор ключей messages_ru.properties отличается от базового");
        assertEquals(base, keys(EN), "набор ключей messages_en.properties отличается от базового");
    }

    /**
     * Базовый бандл — fallback для любой локали, кроме {@code ru}/{@code en}, поэтому
     * его значения должны совпадать с русскими (аудит 2026-11-20: базовый бандл разошёлся
     * с русским на 21 строку, и пользователь с неподдерживаемой локалью видел устаревший
     * текст). Сравнение только наборов ключей этого не ловило.
     */
    @Test
    void baseBundleHasSameValuesAsRussian() throws IOException {
        Properties base = load(BASE);
        Properties ru = load(RU);

        for (String key : ru.stringPropertyNames()) {
            assertEquals(ru.getProperty(key), base.getProperty(key),
                    "значение ключа '" + key + "' в базовом бандле отличается от русского");
        }
    }

    private static Properties load(String resource) throws IOException {
        Properties properties = new Properties();
        try (InputStream in = I18nBundleParityTest.class.getClassLoader().getResourceAsStream(resource)) {
            if (in == null) {
                throw new IllegalStateException("Бандл не найден в classpath: " + resource);
            }
            try (Reader reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
                properties.load(reader);
            }
        }
        return properties;
    }

    private static Set<String> keys(String resource) throws IOException {
        Properties properties = new Properties();
        try (InputStream in = I18nBundleParityTest.class.getClassLoader().getResourceAsStream(resource)) {
            if (in == null) {
                throw new IllegalStateException("Бандл не найден в classpath: " + resource);
            }
            try (Reader reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
                properties.load(reader);
            }
        }
        return new TreeSet<>(properties.stringPropertyNames());
    }
}
