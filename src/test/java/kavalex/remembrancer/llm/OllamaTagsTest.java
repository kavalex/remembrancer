package kavalex.remembrancer.llm;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Тесты сопоставления моделей Ollama (фаза 6, шаг 06-01).
 *
 * <p>Смысл: в {@code /api/tags} модель, скачанная без явного тега, лежит как
 * {@code nomic-embed-text:latest}, а в конфигурации указано {@code nomic-embed-text}.
 * Без нормализации pre-flight сообщал бы о несуществующей модели и не пустил бы
 * приложение.
 */
class OllamaTagsTest {

    @Test
    void hasModel_findsExactName() {
        OllamaTags tags = new OllamaTags(true, null, List.of("qwen2.5:14b", "qwen2.5:7b"));

        assertTrue(tags.hasModel("qwen2.5:14b"));
        assertFalse(tags.hasModel("qwen2.5:32b"));
    }

    @Test
    void hasModel_matchesModelInstalledAsLatest() {
        OllamaTags tags = new OllamaTags(true, null, List.of("nomic-embed-text:latest"));

        assertTrue(tags.hasModel("nomic-embed-text"));
    }

    @Test
    void hasModel_doesNotMixDifferentTags() {
        OllamaTags tags = new OllamaTags(true, null, List.of("qwen2.5:latest"));

        assertFalse(tags.hasModel("qwen2.5:14b"));
    }

    @Test
    void hasModel_blankAndNull_areFalse() {
        OllamaTags tags = new OllamaTags(true, null, List.of("qwen2.5:14b"));

        assertFalse(tags.hasModel(null));
        assertFalse(tags.hasModel("  "));
    }
}
