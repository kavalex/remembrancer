package kavalex.remembrancer.services;

import kavalex.remembrancer.properties.RemembrancerProperties;
import kavalex.remembrancer.storage.WorkspaceInitializer;
import kavalex.remembrancer.web.OllamaTags;
import kavalex.remembrancer.web.OllamaTagsClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.ai.model.ollama.autoconfigure.OllamaChatProperties;
import org.springframework.ai.model.ollama.autoconfigure.OllamaConnectionProperties;

import javax.sql.DataSource;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

@ExtendWith(MockitoExtension.class)
class StartupCheckerTest {

    @Mock
    private DataSource dataSource;

    @Mock
    private WorkspaceInitializer workspaceInitializer;

    @Mock
    private RemembrancerProperties properties;

    @Mock
    private RemembrancerProperties.Preflight preflight;

    @Mock
    private RemembrancerProperties.Preflight.Checks checks;

    @Mock
    private RemembrancerProperties.Llm llm;

    @Mock
    private OllamaTagsClient ollamaTagsClient;

    private StartupChecker checker;

    @BeforeEach
    void setUp() throws Exception {
        OllamaConnectionProperties connectionProperties = new OllamaConnectionProperties();
        connectionProperties.setBaseUrl("http://localhost:11434");
        OllamaChatProperties chatProperties = new OllamaChatProperties();
        chatProperties.setModel("qwen2.5:14b-instruct");

        checker = new StartupChecker(
                dataSource,
                workspaceInitializer,
                properties,
                ollamaTagsClient,
                connectionProperties,
                chatProperties);

        Connection connection = mock(Connection.class);
        Statement statement = mock(Statement.class);
        ResultSet resultSet = mock(ResultSet.class);
        DatabaseMetaData metaData = mock(DatabaseMetaData.class);
        lenient().when(dataSource.getConnection()).thenReturn(connection);
        lenient().when(connection.createStatement()).thenReturn(statement);
        lenient().when(connection.getMetaData()).thenReturn(metaData);
        lenient().when(metaData.getDatabaseProductVersion()).thenReturn("3.40.0");
        lenient().when(statement.executeQuery("SELECT 1")).thenReturn(resultSet);
        lenient().when(resultSet.next()).thenReturn(true);
        lenient().when(statement.executeQuery("SELECT vec_version()")).thenReturn(resultSet);
        lenient().when(resultSet.getString(1)).thenReturn("v0.1.9");
    }

    @Test
    void check_workspaceMissing_returnsFail() throws Exception {
        Path tempDir = Files.createTempDirectory("remembrancer-test");
        Files.delete(tempDir);
        lenient().when(workspaceInitializer.getWorkspaceRoot()).thenReturn(tempDir);
        lenient().when(properties.getPreflight()).thenReturn(preflight);
        lenient().when(preflight.getChecks()).thenReturn(checks);
        lenient().when(checks.isLlm()).thenReturn(true);
        lenient().when(properties.getLlm()).thenReturn(llm);
        lenient().when(llm.getProvider()).thenReturn("ollama");
        lenient().when(ollamaTagsClient.fetch()).thenReturn(new OllamaTags(false, "Connection refused", List.of()));

        CheckResult result = checker.check();

        assertFalse(result.ok());
        assertTrue(result.failedCritical().contains(StartupChecker.WORKSPACE));
    }

    @Test
    void check_ollamaNotRunning_returnsFail() throws Exception {
        Path tempDir = Files.createTempDirectory("remembrancer-test");
        lenient().when(workspaceInitializer.getWorkspaceRoot()).thenReturn(tempDir);
        lenient().when(properties.getPreflight()).thenReturn(preflight);
        lenient().when(preflight.getChecks()).thenReturn(checks);
        lenient().when(checks.isLlm()).thenReturn(true);
        lenient().when(properties.getLlm()).thenReturn(llm);
        lenient().when(llm.getProvider()).thenReturn("ollama");
        lenient().when(ollamaTagsClient.fetch()).thenReturn(new OllamaTags(false, "Connection refused", List.of()));

        CheckResult result = checker.check();

        assertFalse(result.ok());
        assertTrue(result.failedCritical().contains(StartupChecker.LLM));
    }

    @Test
    void check_allValid_returnsOk() throws Exception {
        Path tempDir = Files.createTempDirectory("remembrancer-test");
        lenient().when(workspaceInitializer.getWorkspaceRoot()).thenReturn(tempDir);
        lenient().when(properties.getPreflight()).thenReturn(preflight);
        lenient().when(preflight.getChecks()).thenReturn(checks);
        lenient().when(checks.isLlm()).thenReturn(true);
        lenient().when(checks.isModels()).thenReturn(true);
        lenient().when(properties.getLlm()).thenReturn(llm);
        lenient().when(llm.getProvider()).thenReturn("ollama");
        lenient().when(ollamaTagsClient.fetch()).thenReturn(new OllamaTags(true, null, List.of("qwen2.5:14b-instruct")));

        CheckResult result = checker.check();

        assertTrue(result.ok());
    }
}
