package kavalex.remembrancer.services;

import kavalex.remembrancer.storage.WorkspaceInitializer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Пользовательские настройки в профиле (шаг F1): чтение, запись, приоритеты.
 *
 * <p>Отдельно проверяется, что чтение не трогает реальный {@code ~/.remembrancer}:
 * именно из-за этого отказались от {@code spring.config.import}.
 */
class UserSettingsServiceTest {

    @TempDir
    Path workspace;

    @Test
    void missingFileIsNormal() {
        UserSettingsService service = service();

        assertTrue(service.read().isEmpty());
        assertFalse(service.exists());
    }

    @Test
    void writtenValueIsReadBack() {
        UserSettingsService service = service();

        assertTrue(service.write("remembrancer.locale", "en"));

        assertEquals(Map.of("remembrancer.locale", "en"), service.read());
        assertTrue(service.exists());
    }

    @Test
    void workspaceKeyIsRejected() {
        UserSettingsService service = service();

        assertFalse(service.write("remembrancer.workspace", "/tmp/elsewhere"),
                "ключ, задающий расположение профиля, в профиль не пишется");
        assertTrue(service.read().isEmpty());
    }

    @Test
    void writeIfAbsentKeepsUserValue() {
        UserSettingsService service = service();
        service.write("remembrancer.locale", "ru");

        assertFalse(service.writeIfAbsent("remembrancer.locale", "en"));
        assertEquals("ru", service.read().get("remembrancer.locale"));
    }

    @Test
    void resolveFallsBackToDefault() {
        UserSettingsService service = service();

        assertEquals("ru", service.resolve("remembrancer.locale", "ru"));

        service.write("remembrancer.locale", "en");
        assertEquals("en", service.resolve("remembrancer.locale", "ru"));
    }

    @Test
    void envNameUsesSpringRelaxedBinding() {
        assertEquals("REMEMBRANCER_SESSION_TIMEOUT_MINUTES",
                UserSettingsService.envName("remembrancer.session.timeout-minutes"));
    }

    @Test
    void settingsAreYamlNotJson() throws IOException {
        UserSettingsService service = service();
        service.write("remembrancer.locale", "ru");

        String content = Files.readString(service.configFile());
        assertTrue(content.contains("remembrancer.locale"), "файл читается человеком: " + content);
        assertFalse(content.trim().startsWith("{"), "это YAML, а не JSON");
    }

    private UserSettingsService service() {
        WorkspaceInitializer initializer = mock(WorkspaceInitializer.class);
        when(initializer.getWorkspaceRoot()).thenReturn(workspace);
        return new UserSettingsService(initializer, new com.fasterxml.jackson.databind.ObjectMapper(
                new com.fasterxml.jackson.dataformat.yaml.YAMLFactory()));
    }
}
