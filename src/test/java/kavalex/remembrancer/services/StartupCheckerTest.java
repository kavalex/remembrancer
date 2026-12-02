package kavalex.remembrancer.services;

import kavalex.remembrancer.llm.LlmRuntimeInfo;
import kavalex.remembrancer.properties.RemembrancerProperties;
import kavalex.remembrancer.storage.SessionRepository;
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
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;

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

    @Mock
    private SessionRepository sessionRepository;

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
                null, null, null, null, null, null, null);
    }

    @BeforeEach
    void setUp() {
        properties = preflightOn();

        checker = new StartupChecker(
                sqliteHealthProbe,
                workspaceInitializer,
                properties,
                ollamaTagsClient,
                llmRuntimeInfo,
                sessionRepository);

        // Диагностика хранилища вынесена в порт storage (05-audit-13): SQL-детали больше
        // не проверяются в тесте сервиса, только маппинг результата в CheckItem.
        lenient().when(sqliteHealthProbe.productVersion()).thenReturn("3.40.0");
        lenient().when(sqliteHealthProbe.vecVersion()).thenReturn("v0.1.9");
        lenient().when(llmRuntimeInfo.baseUrl()).thenReturn("http://localhost:11434");
        lenient().when(llmRuntimeInfo.chatModel()).thenReturn("qwen2.5:14b");
        lenient().when(llmRuntimeInfo.embeddingModel()).thenReturn("nomic-embed-text");

        // Проверки фазы 6 (шаг 06-01): seed-строки, версия схемы, состав таблиц.
        lenient().when(sqliteHealthProbe.seedRowsPresent()).thenReturn(true);
        lenient().when(sqliteHealthProbe.appliedSchemaVersion()).thenReturn(2);
        lenient().when(sqliteHealthProbe.expectedSchemaVersion()).thenReturn(2);
        lenient().when(sqliteHealthProbe.tableNames())
                .thenReturn(Set.of("processing", "pending_operations", "knowledge"));
        lenient().when(sessionRepository.findActive()).thenReturn(Optional.empty());
        lenient().when(workspaceInitializer.nliModelFile()).thenReturn(Optional.empty());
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
                true, null, List.of("qwen2.5:14b", "qwen2.5:7b", "nomic-embed-text")));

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
                true, null, List.of("qwen2.5:14b", "nomic-embed-text")));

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
                null, null, null, null, null, null, null);
        StartupChecker checkerWithOpenAi = new StartupChecker(
                sqliteHealthProbe,
                workspaceInitializer,
                unsupported,
                ollamaTagsClient,
                llmRuntimeInfo,
                sessionRepository);
        Path tempDir = Files.createTempDirectory("remembrancer-test");
        lenient().when(workspaceInitializer.getWorkspaceRoot()).thenReturn(tempDir);
        lenient().when(ollamaTagsClient.fetch()).thenReturn(new OllamaTags(true, null, List.of("qwen2.5:14b-instruct")));

        CheckResult result = checkerWithOpenAi.check();

        assertFalse(result.ok());
        assertTrue(result.failedCritical().contains(StartupChecker.LLM));
    }

    /**
     * Seed-строки удалили внешним образом — pre-flight восстанавливает их из дефолта
     * (D-F6) и не блокирует старт.
     */
    @Test
    void check_seedRowsMissing_areRestored() throws Exception {
        Path tempDir = Files.createTempDirectory("remembrancer-test");
        lenient().when(workspaceInitializer.getWorkspaceRoot()).thenReturn(tempDir);
        lenient().when(ollamaTagsClient.fetch()).thenReturn(new OllamaTags(
                true, null, List.of("qwen2.5:14b", "qwen2.5:7b", "nomic-embed-text")));
        lenient().when(sqliteHealthProbe.seedRowsPresent()).thenReturn(false, true);

        CheckResult result = checker.check();

        assertTrue(result.ok());
        verify(sqliteHealthProbe).restoreSeedRows();
    }

    /**
     * Восстановить seed-строки не удалось — это критично: без души и профиля ассистент
     * работает вслепую.
     */
    @Test
    void check_seedRowsNotRestored_returnsFail() throws Exception {
        Path tempDir = Files.createTempDirectory("remembrancer-test");
        lenient().when(workspaceInitializer.getWorkspaceRoot()).thenReturn(tempDir);
        lenient().when(ollamaTagsClient.fetch()).thenReturn(new OllamaTags(
                true, null, List.of("qwen2.5:14b", "qwen2.5:7b", "nomic-embed-text")));
        lenient().when(sqliteHealthProbe.seedRowsPresent()).thenReturn(false);

        CheckResult result = checker.check();

        assertFalse(result.ok());
        assertTrue(result.failedCritical().contains(StartupChecker.SEED_ROWS));
    }

    /**
     * Версия схемы в базе не совпадает с ожидаемой — миграции не применились.
     */
    @Test
    void check_schemaVersionMismatch_returnsFail() throws Exception {
        Path tempDir = Files.createTempDirectory("remembrancer-test");
        lenient().when(workspaceInitializer.getWorkspaceRoot()).thenReturn(tempDir);
        lenient().when(ollamaTagsClient.fetch()).thenReturn(new OllamaTags(
                true, null, List.of("qwen2.5:14b", "qwen2.5:7b", "nomic-embed-text")));
        lenient().when(sqliteHealthProbe.appliedSchemaVersion()).thenReturn(1);

        CheckResult result = checker.check();

        assertFalse(result.ok());
        assertTrue(result.failedCritical().contains(StartupChecker.SCHEMA_VERSION));
    }

    /**
     * Обязательная таблица отсутствует — база повреждена.
     */
    @Test
    void check_missingTable_returnsFail() throws Exception {
        Path tempDir = Files.createTempDirectory("remembrancer-test");
        lenient().when(workspaceInitializer.getWorkspaceRoot()).thenReturn(tempDir);
        lenient().when(ollamaTagsClient.fetch()).thenReturn(new OllamaTags(
                true, null, List.of("qwen2.5:14b", "qwen2.5:7b", "nomic-embed-text")));
        lenient().when(sqliteHealthProbe.tableNames()).thenReturn(Set.of("processing", "knowledge"));

        CheckResult result = checker.check();

        assertFalse(result.ok());
        assertTrue(result.failedCritical().contains(StartupChecker.TABLES));
    }

    /**
     * Без модели эмбеддингов не сохраняются ни саммари, ни артефакты, ни знания —
     * модель тоже обязательна.
     */
    @Test
    void check_embeddingModelMissing_returnsFail() throws Exception {
        Path tempDir = Files.createTempDirectory("remembrancer-test");
        lenient().when(workspaceInitializer.getWorkspaceRoot()).thenReturn(tempDir);
        lenient().when(ollamaTagsClient.fetch()).thenReturn(new OllamaTags(
                true, null, List.of("qwen2.5:14b", "qwen2.5:7b")));

        CheckResult result = checker.check();

        assertFalse(result.ok());
        assertTrue(result.failedCritical().contains(StartupChecker.MODEL));
    }

    /**
     * Интерпретатор в whitelist внешних инструментов запрещён (I-28) — конфигурация
     * отклоняется на старте, а не при первом запуске инструмента.
     */
    @Test
    void check_forbiddenExternalTool_returnsFail() throws Exception {
        RemembrancerProperties withTools = new RemembrancerProperties(
                "build/test-workspace",
                null, null, null, null, null, null, null, null, null,
                new RemembrancerProperties.Preflight(new RemembrancerProperties.Preflight.Checks(true, true)),
                null, null,
                new RemembrancerProperties.ExternalTools(List.of("bash"), List.of("PATH"), 1),
                null, null, null, null);
        StartupChecker checkerWithTools = new StartupChecker(
                sqliteHealthProbe, workspaceInitializer, withTools,
                ollamaTagsClient, llmRuntimeInfo, sessionRepository);
        Path tempDir = Files.createTempDirectory("remembrancer-test");
        lenient().when(workspaceInitializer.getWorkspaceRoot()).thenReturn(tempDir);
        lenient().when(ollamaTagsClient.fetch()).thenReturn(new OllamaTags(
                true, null, List.of("qwen2.5:14b", "qwen2.5:7b", "nomic-embed-text")));

        CheckResult result = checkerWithTools.check();

        assertFalse(result.ok());
        assertTrue(result.failedCritical().contains(StartupChecker.EXTERNAL_CLI));
    }

    /**
     * NLI-модели нет (рефлексия — фаза 7) — старт не блокируется: ломаться нечему.
     */
    @Test
    void check_nliModelAbsent_doesNotBlock() throws Exception {
        Path tempDir = Files.createTempDirectory("remembrancer-test");
        lenient().when(workspaceInitializer.getWorkspaceRoot()).thenReturn(tempDir);
        lenient().when(ollamaTagsClient.fetch()).thenReturn(new OllamaTags(
                true, null, List.of("qwen2.5:14b", "qwen2.5:7b", "nomic-embed-text")));

        CheckResult result = checker.check();

        assertTrue(result.ok());
        assertTrue(result.items().stream()
                .anyMatch(item -> item.name().equals(StartupChecker.NLI)
                        && item.status() == CheckStatus.OK));
    }

    /**
     * Незакрытая сессия прошлого запуска — предупреждение, а не блокировка.
     */
    @Test
    void check_unfinishedSession_isWarning() throws Exception {
        Path tempDir = Files.createTempDirectory("remembrancer-test");
        lenient().when(workspaceInitializer.getWorkspaceRoot()).thenReturn(tempDir);
        lenient().when(ollamaTagsClient.fetch()).thenReturn(new OllamaTags(
                true, null, List.of("qwen2.5:14b", "qwen2.5:7b", "nomic-embed-text")));
        lenient().when(sessionRepository.findActive())
                .thenReturn(Optional.of(new kavalex.remembrancer.storage.SessionRow(
                        "session-1", java.time.Instant.now(), null, null,
                        "qwen2.5:14b", 3, null, null, false)));

        CheckResult result = checker.check();

        assertTrue(result.ok());
        assertTrue(result.warnings().contains(StartupChecker.CRASH_SESSION));
    }
}
