package kavalex.remembrancer.services;

import kavalex.remembrancer.llm.LlmRuntimeInfo;
import kavalex.remembrancer.properties.RemembrancerProperties;
import kavalex.remembrancer.storage.SqliteHealthProbe;
import kavalex.remembrancer.storage.WorkspaceInitializer;
import kavalex.remembrancer.llm.OllamaTags;
import kavalex.remembrancer.llm.OllamaTagsClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.lenient;

@ExtendWith(MockitoExtension.class)
class StartupCheckerTest {

    @Mock
    private SqliteHealthProbe sqliteHealthProbe;

    @Mock
    private WorkspaceInitializer workspaceInitializer;

    private RemembrancerProperties properties;

    @Mock
    private OllamaTagsClient ollamaTagsClient;

    @Mock
    private LlmRuntimeInfo llmRuntimeInfo;

    private StartupChecker checker;

    /**
     * Снимок конфигурации с включёнными pre-flight проверками; {@code llm=models=true}.
     * Записи неизменяемы, поэтому тестам не нужны моки на секции конфигурации.
     */
    private static RemembrancerProperties preflightOn() {
        return new RemembrancerProperties(
                "build/test-workspace",
                null, null, null, null, null, null, null, null, null,
                new RemembrancerProperties.Preflight(new RemembrancerProperties.Preflight.Checks(true, true)),
                null, null, null, null, null, null);
    }

    @BeforeEach
    void setUp() {
        properties = preflightOn();

        checker = new StartupChecker(
                sqliteHealthProbe,
                workspaceInitializer,
                properties,
                ollamaTagsClient,
                llmRuntimeInfo);

        // Диагностика хранилища вынесена в порт storage (05-audit-13): SQL-детали больше
        // не проверяются в тесте сервиса, только маппинг результата в CheckItem.
        lenient().when(sqliteHealthProbe.productVersion()).thenReturn("3.40.0");
        lenient().when(sqliteHealthProbe.vecVersion()).thenReturn("v0.1.9");
        lenient().when(llmRuntimeInfo.baseUrl()).thenReturn("http://localhost:11434");
        lenient().when(llmRuntimeInfo.chatModel()).thenReturn("qwen2.5:14b-instruct");
    }

    @Test
    void check_workspaceMissing_returnsFail() throws Exception {
        Path tempDir = Files.createTempDirectory("remembrancer-test");
        Files.delete(tempDir);
        lenient().when(workspaceInitializer.getWorkspaceRoot()).thenReturn(tempDir);
        lenient().when(ollamaTagsClient.fetch()).thenReturn(new OllamaTags(false, "Connection refused", List.of()));

        CheckResult result = checker.check();

        assertFalse(result.ok());
        assertTrue(result.failedCritical().contains(StartupChecker.WORKSPACE));
    }

    @Test
    void check_ollamaNotRunning_returnsFail() throws Exception {
        Path tempDir = Files.createTempDirectory("remembrancer-test");
        lenient().when(workspaceInitializer.getWorkspaceRoot()).thenReturn(tempDir);
        lenient().when(ollamaTagsClient.fetch()).thenReturn(new OllamaTags(false, "Connection refused", List.of()));

        CheckResult result = checker.check();

        assertFalse(result.ok());
        assertTrue(result.failedCritical().contains(StartupChecker.LLM));
    }

    @Test
    void check_sqliteUnavailable_returnsFail() throws Exception {
        Path tempDir = Files.createTempDirectory("remembrancer-test");
        lenient().when(workspaceInitializer.getWorkspaceRoot()).thenReturn(tempDir);
        lenient().when(ollamaTagsClient.fetch()).thenReturn(new OllamaTags(true, null, List.of("qwen2.5:14b-instruct")));
        lenient().when(sqliteHealthProbe.productVersion())
                .thenThrow(new IllegalStateException("SQLite нет"));

        CheckResult result = checker.check();

        assertFalse(result.ok());
        assertTrue(result.failedCritical().contains(StartupChecker.SQLITE));
    }

    @Test
    void check_vec0Unavailable_returnsFail() throws Exception {
        Path tempDir = Files.createTempDirectory("remembrancer-test");
        lenient().when(workspaceInitializer.getWorkspaceRoot()).thenReturn(tempDir);
        lenient().when(ollamaTagsClient.fetch()).thenReturn(new OllamaTags(true, null, List.of("qwen2.5:14b-instruct")));
        lenient().when(sqliteHealthProbe.vecVersion())
                .thenThrow(new IllegalStateException("vec0 нет"));

        CheckResult result = checker.check();

        assertFalse(result.ok());
        assertTrue(result.failedCritical().contains(StartupChecker.SQLITE_VEC));
    }

    @Test
    void check_allValid_returnsOk() throws Exception {
        Path tempDir = Files.createTempDirectory("remembrancer-test");
        lenient().when(workspaceInitializer.getWorkspaceRoot()).thenReturn(tempDir);
        lenient().when(ollamaTagsClient.fetch()).thenReturn(new OllamaTags(
                true, null, List.of("qwen2.5:14b-instruct", "qwen2.5:7b")));

        CheckResult result = checker.check();

        assertTrue(result.ok());
    }

    /**
     * Отсутствующая модель судьи или суммаризатора — тоже критичный сбой: без них
     * диалог падает уже во время работы, поэтому pre-flight проверяет все модели,
     * а не только диалоговую.
     */
    @Test
    void check_judgeModelMissing_returnsFail() throws Exception {
        Path tempDir = Files.createTempDirectory("remembrancer-test");
        lenient().when(workspaceInitializer.getWorkspaceRoot()).thenReturn(tempDir);
        lenient().when(ollamaTagsClient.fetch()).thenReturn(new OllamaTags(
                true, null, List.of("qwen2.5:14b-instruct")));

        CheckResult result = checker.check();

        assertFalse(result.ok());
        assertTrue(result.failedCritical().contains(StartupChecker.MODEL));
    }

    /**
     * Провайдер, которого нет в сборке, — критичная ошибка конфигурации, а не тихий
     * переход на локальную модель (D-FAIL-FAST).
     */
    @Test
    void check_unsupportedProvider_returnsFail() throws Exception {
        RemembrancerProperties unsupported = new RemembrancerProperties(
                "build/test-workspace",
                null, new RemembrancerProperties.Llm("openai"), null, null, null, null, null, null, null,
                new RemembrancerProperties.Preflight(new RemembrancerProperties.Preflight.Checks(true, true)),
                null, null, null, null, null, null);
        StartupChecker checkerWithOpenAi = new StartupChecker(
                sqliteHealthProbe,
                workspaceInitializer,
                unsupported,
                ollamaTagsClient,
                llmRuntimeInfo);
        Path tempDir = Files.createTempDirectory("remembrancer-test");
        lenient().when(workspaceInitializer.getWorkspaceRoot()).thenReturn(tempDir);
        lenient().when(ollamaTagsClient.fetch()).thenReturn(new OllamaTags(true, null, List.of("qwen2.5:14b-instruct")));

        CheckResult result = checkerWithOpenAi.check();

        assertFalse(result.ok());
        assertTrue(result.failedCritical().contains(StartupChecker.LLM));
    }
}
