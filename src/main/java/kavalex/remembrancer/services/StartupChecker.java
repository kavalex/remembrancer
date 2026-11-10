package kavalex.remembrancer.services;

import kavalex.remembrancer.llm.LlmRuntimeInfo;
import kavalex.remembrancer.properties.RemembrancerProperties;
import kavalex.remembrancer.storage.SqliteHealthProbe;
import kavalex.remembrancer.storage.WorkspaceInitializer;
import kavalex.remembrancer.llm.OllamaTags;
import kavalex.remembrancer.llm.OllamaTagsClient;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Базовый pre-flight (шаг 00-06, WORKFLOWS §3 WF-1 / WF-12).
 *
 * <p>Проверки: workspace, SQLite, {@code vec0}, доступность Ollama, наличие модели,
 * свободное место на диске. Полный pre-flight (NLI, внешние CLI,
 * {@code schema_version}, восстановительные действия) появится в Phase 6.
 *
 * <p>Метод {@link #check()} синхронный и не бросает исключений: сбой возвращается
 * как {@link CheckResult}, чтобы splash мог открыть {@code DiagnosticScreen} (I-24).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class StartupChecker {

    public static final String WORKSPACE = "workspace";
    public static final String SQLITE = "sqlite";
    public static final String SQLITE_VEC = "sqlite-vec";
    public static final String LLM = "llm";
    public static final String MODEL = "model";
    public static final String FREE_DISK = "free-disk";

    private static final long MIN_FREE_BYTES = 1024L * 1024 * 1024; // 1 GB

    /**
     * Число проверок в {@link #check(Consumer)} (05-audit-29).
     *
     * <p>Используется splash'ем как знаменатель прогресса: ручная копия числа разъезжалась
     * с реализацией при добавлении проверки, и полоса тихо не доходила до 100%.
     */
    public static final int CHECKS = 6;

    private final SqliteHealthProbe sqliteHealthProbe;
    private final WorkspaceInitializer workspaceInitializer;
    private final RemembrancerProperties properties;
    private final OllamaTagsClient ollamaTagsClient;
    private final LlmRuntimeInfo llmRuntimeInfo;

    private String baseUrl() {
        return llmRuntimeInfo.baseUrl();
    }

    private String model() {
        return llmRuntimeInfo.chatModel();
    }

    /**
     * Выполняет все базовые проверки без промежуточного оповещения.
     */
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
        OllamaTags tags = ollamaTagsClient.fetch();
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
        try {
            String version = sqliteHealthProbe.productVersion();
            return new CheckItem(SQLITE, CheckCategory.CRITICAL, CheckStatus.OK,
                    "sqlite: OK (version " + version + ")");
        } catch (RuntimeException e) {
            return new CheckItem(SQLITE, CheckCategory.CRITICAL, CheckStatus.FAIL,
                    "sqlite: недоступна (" + e.getMessage() + ")");
        }
    }

    private CheckItem checkVec0() {
        try {
            String version = sqliteHealthProbe.vecVersion();
            return new CheckItem(SQLITE_VEC, CheckCategory.CRITICAL, CheckStatus.OK,
                    "sqlite-vec: OK (" + version + ")");
        } catch (RuntimeException e) {
            return new CheckItem(SQLITE_VEC, CheckCategory.CRITICAL, CheckStatus.FAIL,
                    "sqlite-vec: недоступен (" + e.getMessage() + ")");
        }
    }

    private CheckItem checkLlm(OllamaTags tags) {
        if (!properties.preflight().checks().llm()) {
            return new CheckItem(LLM, CheckCategory.INFO, CheckStatus.OK,
                    "llm: проверка отключена настройкой remembrancer.preflight.checks.llm");
        }
        if (tags.reachable()) {
            return new CheckItem(LLM, CheckCategory.CRITICAL, CheckStatus.OK,
                    "llm: OK (" + properties.llm().provider() + " @ " + baseUrl() + ")");
        }
        return new CheckItem(LLM, CheckCategory.CRITICAL, CheckStatus.FAIL,
                "llm: Ollama недоступна (" + baseUrl() + "). Запустите `ollama serve`.");
    }

    private CheckItem checkModel(OllamaTags tags) {
        if (!properties.preflight().checks().models()) {
            return new CheckItem(MODEL, CheckCategory.INFO, CheckStatus.OK,
                    "model " + model() + ": проверка отключена");
        }
        if (!tags.reachable()) {
            return new CheckItem(MODEL, CheckCategory.CRITICAL, CheckStatus.FAIL,
                    "model " + model() + ": не удалось проверить (" + tags.error() + ")");
        }
        if (tags.hasModel(model())) {
            return new CheckItem(MODEL, CheckCategory.CRITICAL, CheckStatus.OK,
                    "model " + model() + ": OK");
        }
        return new CheckItem(MODEL, CheckCategory.CRITICAL, CheckStatus.FAIL,
                "model " + model() + ": не найдена. Выполните `ollama pull " + model() + "`");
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
}
