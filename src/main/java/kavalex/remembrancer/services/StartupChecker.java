package kavalex.remembrancer.services;

import kavalex.remembrancer.llm.LlmRuntimeInfo;
import kavalex.remembrancer.properties.RemembrancerProperties;
import kavalex.remembrancer.storage.SessionRepository;
import kavalex.remembrancer.storage.SqliteHealthProbe;
import kavalex.remembrancer.storage.WorkspaceInitializer;
import kavalex.remembrancer.storage.WorkspaceLayout;
import kavalex.remembrancer.llm.OllamaTags;
import kavalex.remembrancer.llm.OllamaTagsClient;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Базовый pre-flight (шаг 00-06, WORKFLOWS §3 WF-1 / WF-12; расширенные проверки —
 * фаза 6, шаг 06-01).
 *
 * <p>Проверки: workspace, SQLite, {@code vec0}, доступность Ollama, модели, NLI,
 * seed-строки {@code soul}/{@code user_profile}, версия схемы, состав таблиц,
 * внешние CLI, незакрытая сессия прошлого запуска, свободное место на диске.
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
    public static final String NLI = "nli";
    public static final String SEED_ROWS = "seed-rows";
    public static final String SCHEMA_VERSION = "schema-version";
    public static final String TABLES = "tables";
    public static final String EXTERNAL_CLI = "external-cli";
    public static final String CRASH_SESSION = "crash-session";
    public static final String FREE_DISK = "free-disk";
    public static final String RESTORE = "restore";

    private static final long MIN_FREE_BYTES = 1024L * 1024 * 1024; // 1 GB

    /**
     * Провайдеры LLM, поддерживаемые текущей сборкой.
     *
     * <p>D-A6 перечисляет {@code ollama | openai | anthropic}, но в коде есть только
     * Ollama: стартеры облачных провайдеров не подключены, {@code ChatModel} создаётся
     * из {@code spring.ai.ollama.*}. Поэтому значение {@code remembrancer.llm.provider}
     * проверяется явно: иначе конфигурация {@code provider: openai} молча оставила бы
     * приложение на локальной модели — скрытый fallback вопреки D-FAIL-FAST.
     */
    private static final Set<String> SUPPORTED_PROVIDERS = Set.of("ollama");

    /**
     * Интерпретаторы, запрещённые в whitelist внешних инструментов (I-28).
     */
    private static final Set<String> FORBIDDEN_TOOLS = Set.of("sh", "bash", "python", "node");

    /**
     * Таблицы, наличие которых обязательно (создаются миграцией {@code V1__init.sql}).
     */
    private static final List<String> REQUIRED_TABLES =
            List.of("processing", "pending_operations", "knowledge");

    /**
     * Число проверок в {@link #check(Consumer)} (05-audit-29).
     *
     * <p>Используется splash'ем как знаменатель прогресса: ручная копия числа разъезжалась
     * с реализацией при добавлении проверки, и полоса тихо не доходила до 100%.
     */
    public static final int CHECKS = 13;

    private final SqliteHealthProbe sqliteHealthProbe;
    private final WorkspaceInitializer workspaceInitializer;
    private final RemembrancerProperties properties;
    private final OllamaTagsClient ollamaTagsClient;
    private final LlmRuntimeInfo llmRuntimeInfo;
    private final SessionRepository sessionRepository;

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
     * Выполняет все базовые проверки; каждая завершённая проверка передаётся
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
        add(items, listener, checkNli());
        add(items, listener, checkSeedRows());
        add(items, listener, checkSchemaVersion());
        add(items, listener, checkTables());
        add(items, listener, checkExternalTools());
        add(items, listener, checkCrashSession());
        add(items, listener, checkFreeDisk());
        add(items, listener, checkRestore());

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
                    "workspace: директория не найдена (" + path + ")",
                    "Создайте директорию: mkdir -p \"" + path + "\"");
        }
        if (!Files.isWritable(path)) {
            return new CheckItem(WORKSPACE, CheckCategory.CRITICAL, CheckStatus.FAIL,
                    "workspace: нет прав на запись (" + path + ")",
                    "Выдайте права на запись: chmod u+w \"" + path + "\"");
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
                    "sqlite: недоступна (" + e.getMessage() + ")",
                    "Проверьте права на рабочую директорию и целостность файла БД "
                            + workspaceInitializer.getWorkspaceRoot().resolve("remembrancer.db"));
        }
    }

    private CheckItem checkVec0() {
        try {
            String version = sqliteHealthProbe.vecVersion();
            return new CheckItem(SQLITE_VEC, CheckCategory.CRITICAL, CheckStatus.OK,
                    "sqlite-vec: OK (" + version + ")");
        } catch (RuntimeException e) {
            return new CheckItem(SQLITE_VEC, CheckCategory.CRITICAL, CheckStatus.FAIL,
                    "sqlite-vec: недоступен (" + e.getMessage() + ")",
                    "Проверьте нативные библиотеки sqlite-vec в каталоге app/native "
                            + "рядом с workspace и пересоберите приложение, если файлов нет.");
        }
    }

    private CheckItem checkLlm(OllamaTags tags) {
        if (!properties.preflight().checks().llm()) {
            return new CheckItem(LLM, CheckCategory.INFO, CheckStatus.OK,
                    "llm: проверка отключена настройкой remembrancer.preflight.checks.llm");
        }
        String provider = properties.llm().provider();
        if (!SUPPORTED_PROVIDERS.contains(provider.toLowerCase(Locale.ROOT))) {
            return new CheckItem(LLM, CheckCategory.CRITICAL, CheckStatus.FAIL,
                    "llm: провайдер «" + provider + "» не поддерживается этой сборкой "
                            + "(доступен: ollama). Облачные провайдеры ещё не реализованы — "
                            + "верните remembrancer.llm.provider: ollama.",
                    "В файле application.yml укажите remembrancer.llm.provider: ollama");
        }
        if (tags.reachable()) {
            return new CheckItem(LLM, CheckCategory.CRITICAL, CheckStatus.OK,
                    "llm: OK (" + provider + " @ " + baseUrl() + ")");
        }
        return new CheckItem(LLM, CheckCategory.CRITICAL, CheckStatus.FAIL,
                "llm: Ollama недоступна (" + baseUrl() + "). Запустите `ollama serve`.",
                "Запустите Ollama командой `ollama serve` (или откройте Ollama.app) "
                        + "и повторите проверку.");
    }

    private CheckItem checkModel(OllamaTags tags) {
        if (!properties.preflight().checks().models()) {
            return new CheckItem(MODEL, CheckCategory.INFO, CheckStatus.OK,
                    "model " + model() + ": проверка отключена");
        }
        if (!tags.reachable()) {
            return new CheckItem(MODEL, CheckCategory.CRITICAL, CheckStatus.FAIL,
                    "model " + model() + ": не удалось проверить (" + tags.error() + ")",
                    "Сначала верните доступность Ollama, затем повторите проверку.");
        }
        List<String> required = requiredModels();
        List<String> missing = required.stream()
                .filter(name -> !tags.hasModel(name))
                .toList();
        if (!missing.isEmpty()) {
            return new CheckItem(MODEL, CheckCategory.CRITICAL, CheckStatus.FAIL,
                    "model: не найдена: " + String.join(", ", missing)
                            + ". Выполните `ollama pull <model>`",
                    "Установите недостающие модели: "
                            + missing.stream().map(name -> "ollama pull " + name)
                            .collect(java.util.stream.Collectors.joining(", ")));
        }
        return new CheckItem(MODEL, CheckCategory.CRITICAL, CheckStatus.OK,
                "model: OK (" + String.join(", ", required) + ")");
    }

    /**
     * Модели, без которых приложение работать не может.
     *
     * <ul>
     *   <li>диалоговая — {@code spring.ai.ollama.chat.model};</li>
     *   <li>LLM-судья — входной guardrail и оценка уверенности: вызывается на каждой
     *       реплике и на каждом ответе;</li>
     *   <li>суммаризатор — вызывается при завершении сессии;</li>
     *   <li>модель эмбеддингов — без неё не сохраняются ни саммари, ни артефакты,
     *       ни знания.</li>
     * </ul>
     *
     * <p>Раньше проверялась только диалоговая модель: при отсутствующем судье
     * приложение проходило pre-flight, а ошибка «model not found» прилетала из Ollama
     * уже посреди диалога. Теперь отсутствие любой из моделей видно на старте —
     * по D-FAIL-FAST.
     */
    private List<String> requiredModels() {
        List<String> models = new ArrayList<>();
        models.add(model());
        addIfAbsent(models, properties.judge().model());
        addIfAbsent(models, properties.tasks().summarize().model());
        addIfAbsent(models, llmRuntimeInfo.embeddingModel());
        return models;
    }

    private static void addIfAbsent(List<String> models, String candidate) {
        if (candidate != null && !candidate.isBlank() && !models.contains(candidate)) {
            models.add(candidate);
        }
    }

    /**
     * NLI-модель (фаза 7).
     *
     * <p><b>Отклонение от D-NLI-CRITICAL-IF-REFLECTION.</b> По спецификации проверка NLI
     * критична при {@code remembrancer.reflection.enabled=true}, а значение по умолчанию —
     * {@code true}. Но сама подсистема NLI появится только в фазе 7, и модели в сборке
     * нет: буквальное следование спецификации заблокировало бы старт приложения на
     * несуществующей функции. Поэтому проверка критична, когда модель <b>установлена</b>
     * (тогда она обязана быть читаемой), и информационна, когда модели нет: рефлексия
     * ещё не работает и ломаться нечему. Отклонение записано в {@code ralph/DECISIONS.md}.
     */
    private CheckItem checkNli() {
        if (!properties.reflection().enabled()) {
            return new CheckItem(NLI, CheckCategory.INFO, CheckStatus.OK,
                    "nli: проверка отключена (remembrancer.reflection.enabled=false)");
        }
        Optional<Path> model = workspaceInitializer.nliModelFile();
        if (model.isEmpty()) {
            return new CheckItem(NLI, CheckCategory.INFO, CheckStatus.OK,
                    "nli: модель не установлена — подсистема рефлексии появится в фазе 7");
        }
        Path path = model.get();
        if (!Files.isReadable(path) || fileSize(path) == 0) {
            return new CheckItem(NLI, CheckCategory.CRITICAL, CheckStatus.FAIL,
                    "nli: модель " + path.getFileName() + " не читается или пуста",
                    "Скачайте модель заново в " + path.getParent()
                            + " или отключите рефлексию (remembrancer.reflection.enabled=false).");
        }
        return new CheckItem(NLI, CheckCategory.CRITICAL, CheckStatus.OK,
                "nli: OK (" + path.getFileName() + ")");
    }

    private static long fileSize(Path path) {
        try {
            return Files.size(path);
        } catch (java.io.IOException e) {
            return 0;
        }
    }

    /**
     * Seed-строки {@code soul} и {@code user_profile} (I-3, D-F6).
     *
     * <p>Штатно их создаёт миграция {@code V1__init.sql}. Если строки удалили
     * внешним образом (правка БД в обход приложения) — они восстанавливаются из
     * дефолта: без {@code soul} ассистент лишается характера, без
     * {@code user_profile} — профиля.
     */
    private CheckItem checkSeedRows() {
        try {
            if (sqliteHealthProbe.seedRowsPresent()) {
                return new CheckItem(SEED_ROWS, CheckCategory.CRITICAL, CheckStatus.OK,
                        "seed-rows: OK (soul, user_profile)");
            }
            sqliteHealthProbe.restoreSeedRows();
            if (sqliteHealthProbe.seedRowsPresent()) {
                return new CheckItem(SEED_ROWS, CheckCategory.CRITICAL, CheckStatus.OK,
                        "seed-rows: восстановлены после внешнего удаления (soul, user_profile)");
            }
            return new CheckItem(SEED_ROWS, CheckCategory.CRITICAL, CheckStatus.FAIL,
                    "seed-rows: не удалось восстановить soul / user_profile",
                    "Восстановите базу из резервной копии либо вставьте seed-строки вручную "
                            + "(id = 1) в таблицы soul и user_profile.");
        } catch (RuntimeException e) {
            return new CheckItem(SEED_ROWS, CheckCategory.CRITICAL, CheckStatus.FAIL,
                    "seed-rows: недоступны (" + e.getMessage() + ")",
                    "Проверьте права на файл БД: " + workspaceInitializer.getWorkspaceRoot()
                            .resolve("remembrancer.db"));
        }
    }

    /**
     * Версия схемы БД (таблица {@code schema_version}, не {@code db_schema_version}).
     *
     * <p>Если база старее ожидаемой — значит миграции не применились (например, БД
     * скопировали из другой сборки). Если новее — сборка отстала от базы.
     */
    private CheckItem checkSchemaVersion() {
        try {
            int applied = sqliteHealthProbe.appliedSchemaVersion();
            int expected = sqliteHealthProbe.expectedSchemaVersion();
            if (applied == expected) {
                return new CheckItem(SCHEMA_VERSION, CheckCategory.CRITICAL, CheckStatus.OK,
                        "schema-version: OK (" + applied + ")");
            }
            return new CheckItem(SCHEMA_VERSION, CheckCategory.CRITICAL, CheckStatus.FAIL,
                    "schema-version: в базе " + applied + ", ожидается " + expected
                            + " — пересоздайте workspace или перенесите базу из этой сборки",
                    "Перенесите файл remembrancer.db из сборки с версией схемы " + expected
                            + " или пересоздайте workspace.");
        } catch (RuntimeException e) {
            return new CheckItem(SCHEMA_VERSION, CheckCategory.CRITICAL, CheckStatus.FAIL,
                    "schema-version: недоступна (" + e.getMessage() + ")");
        }
    }

    /**
     * Наличие таблиц {@code processing}, {@code pending_operations} и {@code knowledge}.
     *
     * <p>Таблица {@code knowledge} проверяется только на существование: её наполнение —
     * забота {@code KnowledgeInitializer} (D-F5, I-33).
     */
    private CheckItem checkTables() {
        try {
            Set<String> tables = sqliteHealthProbe.tableNames();
            List<String> missing = REQUIRED_TABLES.stream()
                    .filter(table -> !tables.contains(table))
                    .toList();
            if (!missing.isEmpty()) {
                return new CheckItem(TABLES, CheckCategory.CRITICAL, CheckStatus.FAIL,
                        "tables: отсутствуют " + String.join(", ", missing));
            }
            return new CheckItem(TABLES, CheckCategory.CRITICAL, CheckStatus.OK,
                    "tables: OK (" + String.join(", ", REQUIRED_TABLES) + ")");
        } catch (RuntimeException e) {
            return new CheckItem(TABLES, CheckCategory.CRITICAL, CheckStatus.FAIL,
                    "tables: недоступен список (" + e.getMessage() + ")");
        }
    }

    /**
     * Внешние CLI из whitelist: должны существовать и запускаться (I-28).
     *
     * <p>Пустой whitelist — проверка не выполняется: внешние инструменты появятся
     * в фазе 15. Интерпретаторы в whitelist запрещены (I-28) — такая конфигурация
     * отклоняется сразу, а не при первом запуске инструмента.
     */
    private CheckItem checkExternalTools() {
        List<String> allowed = properties.externalTools().allowed();
        if (allowed.isEmpty()) {
            return new CheckItem(EXTERNAL_CLI, CheckCategory.INFO, CheckStatus.OK,
                    "external-cli: whitelist пуст — проверка не выполняется");
        }
        List<String> problems = new ArrayList<>();
        for (String tool : allowed) {
            String name = Path.of(tool).getFileName().toString();
            if (FORBIDDEN_TOOLS.contains(name)) {
                problems.add(tool + " (интерпретатор запрещён, I-28)");
                continue;
            }
            if (!isExecutable(tool)) {
                problems.add(tool + " (не найден в PATH)");
            }
        }
        if (!problems.isEmpty()) {
            return new CheckItem(EXTERNAL_CLI, CheckCategory.CRITICAL, CheckStatus.FAIL,
                    "external-cli: " + String.join("; ", problems),
                    "Исправьте remembrancer.external-tools.allowed: укажите существующие "
                            + "исполняемые файлы, интерпретаторы (sh, bash, python, node) запрещены.");
        }
        return new CheckItem(EXTERNAL_CLI, CheckCategory.CRITICAL, CheckStatus.OK,
                "external-cli: OK (" + String.join(", ", allowed) + ")");
    }

    /**
     * Ищет исполняемый файл: сначала как путь, затем по {@code PATH}.
     */
    private static boolean isExecutable(String tool) {
        Path direct = Paths.get(tool);
        if (direct.isAbsolute() || tool.contains("/")) {
            return Files.isExecutable(direct);
        }
        String path = System.getenv("PATH");
        if (path == null || path.isBlank()) {
            return false;
        }
        for (String directory : path.split(java.io.File.pathSeparator)) {
            if (directory.isBlank()) {
                continue;
            }
            if (Files.isExecutable(Paths.get(directory).resolve(tool))) {
                return true;
            }
        }
        return false;
    }

    /**
     * Незакрытая сессия прошлого запуска (FR-RP-05).
     *
     * <p>Обычно её закрывает crash-recovery при старте. Если сессия всё же активна —
     * recovery не справился (например, упала суммаризация), и об этом стоит знать.
     */
    private CheckItem checkCrashSession() {
        try {
            if (sessionRepository.findActive().isEmpty()) {
                return new CheckItem(CRASH_SESSION, CheckCategory.WARNING, CheckStatus.OK,
                        "crash-session: незакрытых сессий нет");
            }
            return new CheckItem(CRASH_SESSION, CheckCategory.WARNING, CheckStatus.WARN,
                    "crash-session: осталась незакрытая сессия прошлого запуска");
        } catch (RuntimeException e) {
            return new CheckItem(CRASH_SESSION, CheckCategory.WARNING, CheckStatus.WARN,
                    "crash-session: не удалось проверить (" + e.getMessage() + ")");
        }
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

    /**
     * Проверяет, что подготовленное восстановление профиля не осталось неприменённым.
     *
     * <p>Каталог {@code .restore/} применяется в {@code WorkspaceInitializer} до открытия
     * соединений, то есть раньше этой проверки. Если он всё ещё на месте — применение
     * упало, и следующий старт снова попробует заменить БД. Молча продолжать нельзя:
     * пользователь должен увидеть, что его данные не восстановлены.
     */
    private CheckItem checkRestore() {
        try {
            Path restoreDir = WorkspaceLayout.restoreDirectory(workspaceInitializer.getWorkspaceRoot());
            if (!Files.exists(restoreDir)) {
                return new CheckItem(RESTORE, CheckCategory.WARNING, CheckStatus.OK,
                        "restore: незавершённых восстановлений нет");
            }
            return new CheckItem(RESTORE, CheckCategory.WARNING, CheckStatus.WARN,
                    "restore: подготовленное восстановление не применилось (" + restoreDir + ")",
                    "Проверьте журнал запуска; при повторном сбое удалите каталог "
                            + "«" + restoreDir + "» и восстановите профиль заново");
        } catch (RuntimeException e) {
            return new CheckItem(RESTORE, CheckCategory.WARNING, CheckStatus.WARN,
                    "restore: не удалось проверить (" + e.getMessage() + ")");
        }
    }
}
