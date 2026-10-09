package kavalex.remembrancer.services;

import kavalex.remembrancer.config.RemembrancerProperties;
import kavalex.remembrancer.storage.WorkspaceInitializer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Базовый pre-flight (шаг 00-06, WORKFLOWS §3 WF-1 / WF-12).
 *
 * <p>Проверки: workspace, SQLite, {@code vec0}, доступность Ollama, наличие модели,
 * свободное место на диске. Полный pre-flight (GLiNER2.5-Decide, NLI, внешние CLI,
 * {@code schema_version}, восстановительные действия) появится в Phase 6.
 *
 * <p>Метод {@link #check()} синхронный и не бросает исключений: сбой возвращается
 * как {@link CheckResult}, чтобы splash мог открыть {@code DiagnosticScreen} (I-24).
 */
@Component
public class StartupChecker {

    public static final String WORKSPACE = "workspace";
    public static final String SQLITE = "sqlite";
    public static final String SQLITE_VEC = "sqlite-vec";
    public static final String LLM = "llm";
    public static final String MODEL = "model";
    public static final String FREE_DISK = "free-disk";

    private static final long MIN_FREE_BYTES = 1024L * 1024 * 1024; // 1 GB
    private static final Duration HTTP_TIMEOUT = Duration.ofSeconds(3);

    private final DataSource dataSource;
    private final WorkspaceInitializer workspaceInitializer;
    private final RemembrancerProperties properties;
    private final String baseUrl;
    private final String model;
    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(HTTP_TIMEOUT)
            .build();

    public StartupChecker(DataSource dataSource,
                          WorkspaceInitializer workspaceInitializer,
                          RemembrancerProperties properties,
                          @Value("${spring.ai.ollama.base-url:http://localhost:11434}") String baseUrl,
                          @Value("${spring.ai.ollama.chat.options.model:qwen2.5:14b-instruct}") String model) {
        this.dataSource = dataSource;
        this.workspaceInitializer = workspaceInitializer;
        this.properties = properties;
        this.baseUrl = baseUrl;
        this.model = model;
    }

    /** Выполняет все базовые проверки без промежуточного оповещения. */
    public CheckResult check() {
        return check(item -> {
        });
    }

    /**
     * Выполняет базовые проверки; каждая завершённая проверка передаётся
     * {@code listener} (splash обновляет прогресс через {@code Platform.runLater}).
     */
    public CheckResult check(Consumer<CheckItem> listener) {
        List<CheckItem> items = new ArrayList<>();
        add(items, listener, checkWorkspace());
        add(items, listener, checkSqlite());
        add(items, listener, checkVec0());
        TagResult tags = queryOllamaTags();
        add(items, listener, checkLlm(tags));
        add(items, listener, checkModel(tags));
        add(items, listener, checkFreeDisk());

        List<String> failedCritical = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        for (CheckItem item : items) {
            if (item.category() == CheckCategory.CRITICAL && item.status() == CheckStatus.FAIL) {
                failedCritical.add(item.name());
            }
            if (item.status() == CheckStatus.WARN) {
                warnings.add(item.name());
            }
        }
        return new CheckResult(failedCritical.isEmpty(), items, failedCritical, warnings);
    }

    private static void add(List<CheckItem> items, Consumer<CheckItem> listener, CheckItem item) {
        items.add(item);
        listener.accept(item);
    }

    private CheckItem checkWorkspace() {
        Path path = workspaceInitializer.getWorkspaceRoot();
        if (!Files.isDirectory(path)) {
            return new CheckItem(WORKSPACE, CheckCategory.CRITICAL, CheckStatus.FAIL,
                    "workspace: директория не найдена (" + path + ")");
        }
        if (!Files.isWritable(path)) {
            return new CheckItem(WORKSPACE, CheckCategory.CRITICAL, CheckStatus.FAIL,
                    "workspace: нет прав на запись (" + path + ")");
        }
        return new CheckItem(WORKSPACE, CheckCategory.CRITICAL, CheckStatus.OK,
                "workspace: OK (" + path + ")");
    }

    private CheckItem checkSqlite() {
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery("SELECT 1")) {
            rs.next();
            String version = connection.getMetaData().getDatabaseProductVersion();
            return new CheckItem(SQLITE, CheckCategory.CRITICAL, CheckStatus.OK,
                    "sqlite: OK (version " + version + ")");
        } catch (Exception e) {
            return new CheckItem(SQLITE, CheckCategory.CRITICAL, CheckStatus.FAIL,
                    "sqlite: недоступна (" + e.getMessage() + ")");
        }
    }

    private CheckItem checkVec0() {
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery("SELECT vec_version()")) {
            if (!rs.next() || rs.getString(1) == null) {
                return new CheckItem(SQLITE_VEC, CheckCategory.CRITICAL, CheckStatus.FAIL,
                        "sqlite-vec: vec_version() не вернул значение");
            }
            return new CheckItem(SQLITE_VEC, CheckCategory.CRITICAL, CheckStatus.OK,
                    "sqlite-vec: OK (" + rs.getString(1) + ")");
        } catch (Exception e) {
            return new CheckItem(SQLITE_VEC, CheckCategory.CRITICAL, CheckStatus.FAIL,
                    "sqlite-vec: недоступен (" + e.getMessage() + ")");
        }
    }

    private CheckItem checkLlm(TagResult tags) {
        if (!properties.getPreflight().getChecks().isLlm()) {
            return new CheckItem(LLM, CheckCategory.INFO, CheckStatus.OK,
                    "llm: проверка отключена настройкой remembrancer.preflight.checks.llm");
        }
        if (tags.reachable()) {
            return new CheckItem(LLM, CheckCategory.CRITICAL, CheckStatus.OK,
                    "llm: OK (" + properties.getLlm().getProvider() + " @ " + baseUrl + ")");
        }
        return new CheckItem(LLM, CheckCategory.CRITICAL, CheckStatus.FAIL,
                "llm: Ollama недоступна (" + baseUrl + "). Запустите `ollama serve`.");
    }

    private CheckItem checkModel(TagResult tags) {
        if (!properties.getPreflight().getChecks().isModels()) {
            return new CheckItem(MODEL, CheckCategory.INFO, CheckStatus.OK,
                    "model " + model + ": проверка отключена");
        }
        if (!tags.reachable()) {
            return new CheckItem(MODEL, CheckCategory.CRITICAL, CheckStatus.FAIL,
                    "model " + model + ": не удалось проверить (" + tags.error() + ")");
        }
        if (tags.modelPresent()) {
            return new CheckItem(MODEL, CheckCategory.CRITICAL, CheckStatus.OK,
                    "model " + model + ": OK");
        }
        return new CheckItem(MODEL, CheckCategory.CRITICAL, CheckStatus.FAIL,
                "model " + model + ": не найдена. Выполните `ollama pull " + model + "`");
    }

    private CheckItem checkFreeDisk() {
        try {
            Path path = workspaceInitializer.getWorkspaceRoot();
            long freeBytes = Files.getFileStore(path).getUsableSpace();
            if (freeBytes < MIN_FREE_BYTES) {
                return new CheckItem(FREE_DISK, CheckCategory.WARNING, CheckStatus.WARN,
                        "free disk: " + (freeBytes / (1024 * 1024)) + " MB (<1 GB)");
            }
            return new CheckItem(FREE_DISK, CheckCategory.WARNING, CheckStatus.OK,
                    "free disk: OK (" + (freeBytes / (1024 * 1024 * 1024)) + " GB)");
        } catch (Exception e) {
            return new CheckItem(FREE_DISK, CheckCategory.WARNING, CheckStatus.WARN,
                    "free disk: не удалось определить (" + e.getMessage() + ")");
        }
    }

    private TagResult queryOllamaTags() {
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + "/api/tags"))
                    .timeout(HTTP_TIMEOUT)
                    .GET()
                    .build();
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                return new TagResult(false, "HTTP " + response.statusCode(), false);
            }
            // Толерантная проверка без JSON-парсера: имя модели встречается в ответе как "name":"<model>".
            boolean present = response.body().contains("\"" + model + "\"");
            return new TagResult(true, null, present);
        } catch (Exception e) {
            return new TagResult(false, e.getMessage(), false);
        }
    }

    private record TagResult(boolean reachable, String error, boolean modelPresent) {
    }
}
