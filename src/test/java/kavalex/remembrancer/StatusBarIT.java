package kavalex.remembrancer;

import kavalex.remembrancer.i18n.I18n;
import kavalex.remembrancer.ui.StatusBar;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * Тест шага 01-05: бин {@link StatusBar} и ключи i18n статус-бара.
 *
 * <p>JavaFX-контролы не строятся (нужен инициализированный toolkit) — контролы создаются
 * лениво в {@code getRoot()}/сеттерах. Проверяются наличие бина и строки (FR-I18N-01;
 * «Ollama: OK» — критерий фазы, ROADMAP §4).
 */
@SpringBootTest(classes = RemembrancerConfig.class,
        properties = "remembrancer.workspace=build/step-0105-workspace")
class StatusBarIT {

    @Autowired
    private StatusBar statusBar;

    @Autowired
    private I18n i18n;

    @Test
    void statusBarBeanIsPresent() {
        assertNotNull(statusBar);
    }

    @Test
    void statusKeysAreLocalized() {
        assertEquals("Ollama: OK", i18n.get("status.llm.ok"));
        assertEquals("Ollama: ERROR", i18n.get("status.llm.error"));
        assertFalse(i18n.get("status.llm.unknown").startsWith("!status"));
        assertFalse(i18n.get("status.model").startsWith("!status"));
        assertEquals("Модель: qwen2.5:14b", String.format(i18n.get("status.model"), "qwen2.5:14b"));
    }
}
