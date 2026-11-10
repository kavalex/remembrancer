package kavalex.remembrancer.llm;

import kavalex.remembrancer.storage.PromptInitializer;
import kavalex.remembrancer.storage.WorkspaceInitializer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Тесты {@link PromptLoader} (05-audit-55).
 *
 * <p>Проверяется цепочка источников: файл в workspace → шаблон из classpath (его
 * материализует {@link PromptInitializer}) → встроенный дефолт вызывающего. Заодно
 * это тест на <b>настоящую</b> зависимость: загрузчик больше не держит инициализатор
 * мёртвым полем ради порядка бинов.
 */
class PromptLoaderTest {

    @TempDir
    Path workspace;

    private PromptInitializer promptInitializer;
    private PromptLoader loader;

    @BeforeEach
    void setUp() {
        WorkspaceInitializer workspaceInitializer = mock(WorkspaceInitializer.class);
        when(workspaceInitializer.getWorkspaceRoot()).thenReturn(workspace);
        promptInitializer = new PromptInitializer(workspaceInitializer);
        promptInitializer.init();
        loader = new PromptLoader(promptInitializer);
    }

    @Test
    void load_readsWorkspaceFile() throws IOException {
        Files.writeString(workspace.resolve("prompts").resolve("dialog.md"), "Пользовательский промпт");

        assertThat(loader.load("dialog", "дефолт")).isEqualTo("Пользовательский промпт");
    }

    @Test
    void load_restoresTemplateWhenFileWasDeletedDuringSession() throws IOException {
        Path dialog = workspace.resolve("prompts").resolve("dialog.md");
        Files.delete(dialog);

        String prompt = loader.load("dialog", "короткий дефолт");

        // Восстановлен канонический шаблон из classpath, а не встроенный short-fallback.
        assertThat(Files.exists(dialog)).isTrue();
        assertThat(prompt).contains("Remembrancer").isNotEqualTo("короткий дефолт");
    }

    @Test
    void load_unknownTask_fallsBackWithoutTouchingClasspath() {
        assertThat(loader.load("нет-такой-задачи", "дефолт")).isEqualTo("дефолт");
        assertThat(Files.exists(workspace.resolve("prompts").resolve("нет-такой-задачи.md"))).isFalse();
    }
}
