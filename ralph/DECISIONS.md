# Ralph Loop: DECISIONS.md

Файл для описания отклонений от плана: если агенту нужно изменить файл,
не указанный в шаге, принять архитектурное решение, не описанное
в документации, пропустить опциональный шаг или отложить обязательный.

**Важно:** это НЕ основной `DECISIONS.md` в корне репозитория. Основной
`DECISIONS.md` фиксирует решения, принятые при актуализации документации.
Этот файл — лог отклонений Ralph loop от `phases/INDEX.md` во время
реализации.

## Формат записи

```markdown
## <phase>/<step> — <краткое описание>

**Дата:** <ISO-8601>
**Тип:** deviated | skipped-optional | deferred | additional-file | architectural
**Причина:** ...
**Что изменено:** ...
**Альтернативы:** ...
```

## Записи

## 00/02 — временное отключение datasource и Flyway в application.yml

**Дата:** 2026-10-08T14:45:00+03:00
**Тип:** additional-file
**Причина:** `application.yml` создан Spring Initializr в шаге `00-01` и содержит
`spring.datasource.*`. На шаге `00-02` действует критерий завершения №9:
«Никаких ресурсов (SQLite, Flyway, ONNX) не инициализируется». Проверено запуском
теста: с datasource + `spring-boot-starter-flyway` автоконфигурация Flyway выполняется
при старте контекста (`Database: jdbc:sqlite:...`, `No migrations found`,
`Schema "main" is up to date`, создаётся `flyway_schema_history`), а пул Hikari
открывает соединение с SQLite. Это противоречит шагу (`SQLite` — `00-03`,
`Flyway` — `00-04`; `application.yml` — `00-06`).
**Что изменено:** в `application.yml`:
1. `spring.autoconfigure.exclude` — исключён `JdbcChatMemoryRepositoryAutoConfiguration`
   (при создании бина `jdbcChatMemoryRepository` метод `JdbcChatMemoryRepositoryDialect.from(DataSource)`
   вызывает `JdbcUtils.extractDatabaseMetaData` → открывает соединение с SQLite при старте;
   fallback `InMemoryChatMemoryRepository` из `ChatMemoryAutoConfiguration` подхватывается автоматически).
2. `spring.ai.model.chat: none` — `OllamaChatAutoConfiguration` (`@ConditionalOnProperty(
   spring.ai.model.chat=ollama, matchIfMissing=true)`) перестаёт создавать бин `ChatModel`
   (критерий №8: «нет ChatModel и ChatClient»). Снимается в `00-06`.
3. `spring.sql.init.mode: never` — схема только через Flyway.
4. `spring.flyway.enabled: false` — включается в `00-04`.
5. Блок `spring.datasource.*` оставлен: без него Spring Boot 4.1 падает
   (HikariCP в classpath ⇒ `PooledDataSourceCondition` матчится и без url,
   «Failed to determine a suitable driver class» — проверено запуском).
   Пул Hikari ленивый: без запроса соединения файл SQLite не открывается.
**Альтернативы:** исключить `DataSourceAutoConfiguration` (падает ветка
`jdbcChatMemoryRepository` → нужны ещё исключения; сложнее откатывать); удалить
`application.yml` (Boot 4.1 всё равно упадёт без url при Hikari в classpath);
удалить Hikari из зависимостей (нужен с `00-03`).
**Восстановление:** исключение chat-memory-jdbc — в `01-01`; `spring.ai.model.chat` —
в `00-06`; `spring.flyway.enabled` — в `00-04`.

## 00/03 — временное исключение JdbcTemplateAutoConfiguration

**Дата:** 2026-10-08T15:35:00+03:00
**Тип:** additional-file
**Причина:** критерий завершения шага `00-03` №7: «Никаких `@Repository`, `JdbcTemplate`,
Flyway-миграций, таблиц — они появятся в `00-04`». Собственный бин `SqliteDataSource`
подавляет автоконфигурацию Hikari (критерий №8 выполнен), но
`JdbcTemplateAutoConfiguration` (`@ConditionalOnSingleCandidate(DataSource)`) всё равно
создаёт бин `jdbcTemplate` — проверено тестом контекста (beans: `[jdbcTemplate]`).
**Что изменено:** в `application.yml` в `spring.autoconfigure.exclude` добавлен
`org.springframework.boot.jdbc.autoconfigure.JdbcTemplateAutoConfiguration` (FQCN в
Boot 4.1 проверен по spring-boot-jdbc-4.1.1.jar).
**Альтернативы:** оставить бин (неактивный, dormant) — риск при строгой трактовке критерия №7;
убрать `spring-boot-starter-jdbc` — нужен с `00-04` (Flyway-стартер тянет jdbc).
**Восстановление:** снимается в `00-04` (Flyway и JDBC-доступ).

## 00/03 — Launcher для обхода перехвата JVM-лаунчером

**Дата:** 2026-10-09T11:10:00+03:00
**Тип:** architectural
**Причина:** при `mainClass = RemembrancerApplication` (`extends javafx.application.Application`)
на macOS 15 + Java 25.0.4.1 + JavaFX 25.0.2 процесс java стартовал, но `init()` не вызывался,
Spring-контекст не поднимался, окно не регистрировалось в WindowServer (проверено:
`osascript ... get name of every window of process "java"` возвращал пустой список;
jstack показывал, что JavaFX Application Thread уже в `_runLoop`, но потока
`JavaFX-Launcher` не было — JVM-лаунчер `sun.launcher.LauncherHelper$FXHelper`
не передал управление в `init()`).
**Что изменено:**
1. Создан `src/main/java/kavalex/remembrancer/Launcher.java` — main-класс, не наследующий
   `Application`. JVM-лаунчер не перехватывает запуск, `launch(args)` вызывается изнутри
   нашего `main()`, JavaFX инициализируется штатно.
2. В `build.gradle.kts`: `mainClass = "kavalex.remembrancer.Launcher"`.
3. Удалён `-XstartOnFirstThread` из `JavaExec.jvmArgs` — не нужен при classpath-запуске.
**Альтернативы:** понижение JavaFX до 21 LTS (предположительно работает, но откат от
свежей версии нежелателен); module-path запуск из IDE (не помогает при `installDist`).
**Восстановление:** в Phase 13 jpackage создаст `.app`-бандл с `Info.plist`
(`NSPrincipalClass = NSApplication`, `CFBundleName = Remembrancer`) — точка входа будет
нативный macOS-лаунчер, `Launcher` остаётся безвредной обёрткой.
**Проверено:** `./gradlew installDist && ./build/install/remembrancer/bin/remembrancer`
→ окно открывается, `isShowing=true`, закрытие окна → `stop()` → exit 0 за ~1 сек.

## 00/04 — восстановление clobbered docs/DATA_MODEL.md

**Дата:** 2026-10-09T12:30:00+03:00
**Тип:** deviated
**Причина:** коммит `faa6867` («Phase 0 / step 00-02») вместе с кодом заменил
`docs/DATA_MODEL.md` содержимым `docs/REQUIREMENTS.md` (тот же H1
«# REQUIREMENTS.md — Remembrancer», 465 строк); исходный DATA_MODEL (727 строк,
§3.1–§3.18 — полная схема SQLite) сохранился только в git (`e280796:docs/DATA_MODEL.md`).
Шаг `00-04` требует схему из `DATA_MODEL §3` — без неё шаг невыполним
(`docs/*.md` — SSOT схемы). Остальные docs не пострадали (проверено: у каждого
H1 соответствует имени файла).
**Что изменено:** `git checkout e280796 -- docs/DATA_MODEL.md` — восстановлен
исходный DATA_MODEL. Другие файлы docs не трогались.
**Альтернативы:** восстанавливать только раздел §3 вручную (дольше, риск
расхождений); оставить как есть и писать схему по фрагментам (нарушает SSOT).
**Восстановление:** не требуется — файл приведён к состоянию до clobber.

## 00/05 — PRAGMA через SQLiteConfig; пул без readOnly; processing без NOT NULL step

**Дата:** 2026-10-09T12:19:00+03:00
**Тип:** deviated (три уточнения к шагу 00-05)

**1. Обязательные PRAGMA задаются в `SQLiteConfig`, а не через `HikariConfig.setConnectionInitSql`.**
Шаг 00-05 §5 предписывает `connection-init-sql` со списком `PRAGMA`. Проверено
экспериментально (временный `Step0005CriteriaTest`): Xerial `Statement.execute`
выполняет только **первую** инструкцию из строки, разделённой `;` — применялся
только `PRAGMA journal_mode=WAL`, а `busy_timeout` оставался дефолтным `3000`.
Согласно §5 шага это допускается: «если нет, использовать `SQLiteConfig` (из `00-03`)».
Поэтому обязательные PRAGMA (`journal_mode=WAL`, `busy_timeout=5000`,
`synchronous=NORMAL`, `foreign_keys=ON`) заданы в `SQLiteDataSource` через
`SQLiteConfig` — Xerial применяет их на каждом соединении обоих пулов.
`WriterDataSourceConfig`/`ReadDataSourceConfig` не используют `connectionInitSql`.
**Проверено:** `PRAGMA` на соединениях обоих пулов = `wal/5000/1/1`.

## 00/05 (2) — read-pool без флага Hikari readOnly

**Тип:** deviated
**Причина:** HikariCP при `readOnly=true` вызывает `Connection.setReadOnly(true)`;
Xerial `SQLiteConnection.setReadOnly` бросает `SQLException`, если соединение создано
без `SQLiteConfig.setReadOnly(true)` → падение старта read-пула. ОС-level read-only
для WAL-БД неустойчив (SQLite требует доступа к `-shm`/`-wal`).
**Что сделано:** read-пул создаётся без флага `readOnly`. Семантика «только чтение» —
ответственность сервисов (шаг `00-05` §4 прямо называет `readOnly` подсказкой).
**Альтернативы:** отдельный `SQLiteDataSource` с `SQLiteConfig.setReadOnly(true)` —
риск с WAL и усложнение; отклонено.
**Восстановление:** позже (Phase 1+) при необходимости — per-connection read-only.

## 00/05 (3) — processing: единственная строка создаётся UPSERT'ом; step не обнуляется

**Тип:** deviated
**Причина:** схема `DATA_MODEL §3.15` (`V1__init.sql`) задаёт `processing.step TEXT NOT NULL`
и не задаёт seed-строку. Формулировка шага «`clear()`: `UPDATE ... SET step=NULL`»
противоречит NOT NULL.
**Что сделано:** `ProcessingRepository.setActive(step, sessionId)` делает UPSERT строки
`id=1`; `clear()` снимает `active`, `session_id`, `pid`, но не трогает `step`
(остаётся последний валидный шаг; актуальность определяется `active`). Пустая таблица —
норма (`isActive()=false`). `@PostConstruct` очистки висящей записи выполняется после
Flyway (`@DependsOn("flywayRunner")`).
**Восстановление:** если в дальнейших шагах потребуется `step=NULL`, изменить схему
(`V2`-миграция с nullable `step`) — не в этом шаге.

## 00/06 — pre-flight, ChatClient, i18n, дефолтные промпты

**Дата:** 2026-10-09T12:36:00+03:00
**Тип:** deviated (уточнения к шагу 00-06)

**1. Пакеты приведены к проекту.** В шаге пути заданы как `com.example.remembrancer.*`;
проект использует `kavalex.remembrancer.*` (groupId). `ChatClientConfig` размещён в
новом пакете `kavalex.remembrancer.core`; `StartupChecker` + `CheckItem`/`CheckResult`/
`CheckCategory`/`CheckStatus` — в `services`; `I18n`/`I18nConfig` — в `i18n`;
`PromptInitializer` — в `storage`; `SplashScreen`/`DiagnosticScreen`/`MainWindowReadyEvent` — в `ui`.

**2. `remembrancer.workspace` = `${user.home}/.remembrancer`, а не `${user.home}/`.**
Шаг 00-06 §1 приводит `${user.home}/`, но рабочая директория проекта (путь БД из
`00-04`/`V1__init.sql`, `WorkspaceInitializer`) — `~/.remembrancer`. Оставлено
`${user.home}/.remembrancer`, чтобы не менять путь БД и не трогать `WorkspaceInitializer`
(вне области шага).

**3. Проверка LLM/модели — без JSON-парсера.** `spring-boot-starter-json`/Jackson в
classpath нет (в проекте нет web-стартера), поэтому `StartupChecker` дергает
`GET {spring.ai.ollama.base-url}/api/tags` через JDK `HttpClient` (timeout 3s) и ищет
имя модели толерантной подстрокой `"<model>"`. Эндпоинт и способ — по Риску 2 шага,
проверяются в spike `00-08`. `HttpClient.connectTimeout` = 3s.

**4. Splash управляет открытием `MainWindow`.** Введено событие `MainWindowReadyEvent`;
`MainWindow` теперь слушает его (а не `StageReadyEvent`), чтобы окно не открывалось до
успешного pre-flight (Риск 3). `SplashScreen` — `@Component`, слушает `StageReadyEvent`,
выполняет `StartupChecker.check(...)` в daemon-`ExecutorService`, обновляет UI только
через `Platform.runLater`; при успехе публикует `MainWindowReadyEvent`, при провале —
открывает `DiagnosticScreen` (кнопки «Повторить»/«Выход»; повтор при успехе публикует
`MainWindowReadyEvent`). `ApplicationShutdownEvent` остался как был (отдельный `Stage`
подтверждён в `00-04`).

**5. Дефолтный шаблон промпта — только `dialog.md`** (как в §8). `PromptInitializer`
(@Order `HIGHEST_PRECEDENCE + 200`) копирует `classpath:/prompts-templates/dialog.md` в
`workspace/prompts/`, не перезаписывая существующий файл (D-A3). В `0-06` `ChatClientConfig`
читает `dialog.md`; при отсутствии — встроенная заготовка.

**6. `RemembrancerProperties`** (`@ConfigurationProperties(prefix="remembrancer")`)
зарегистрирован через `@ConfigurationPropertiesScan("kavalex.remembrancer")` на
`RemembrancerConfig`. Поля покрывают namespace `remembrancer.*` из §1 (workspace, locale,
llm, session, reflection, knowledge, decision, preflight, pending, external-tools,
websearch, images).

**7. Локальное окружение: модели `qwen2.5:14b-instruct` в Ollama нет** (есть `qwen2.5:14b`).
Конфиг оставлен по документации (`qwen2.5:14b-instruct`). Ветка успеха pre-flight
проверена запуском `./gradlew run --args="--spring.ai.ollama.chat.options.model=qwen2.5:14b"`
(лог `Pre-flight пройден`); дефолтный запуск даёт `DiagnosticScreen` (`Pre-flight не
пройден: [model]`). Код не менялся.

**8. Добавлен базовый `messages.properties`** (копия ru) для устойчивого fallback
`ResourceBundle` при неизвестной локали; `messages_ru.properties`/`messages_en.properties`
— по шагу (FR-I18N-01/03).

**Проверка:** `./gradlew test` — SUCCESS; временный `Step0006CriteriaTest` (удалён)
`STEP0006-CRITERIA-OK chatModel=OllamaChatModel llmStatus=OK dialogPrompt=true`;
GUI-прогоны: успех→`MainWindow`, провал модели → `DiagnosticScreen`.

## 00/07 — чат-форма (`ChatView` + `ChatController`)

**1. Пакет** — `kavalex.remembrancer.ui` (в шаге `com.example.remembrancer.ui`;
адаптация под groupId проекта, как в 00/06).

**2. Ленивое построение JavaFX-контролов.** `ChatView` — `@Component`, но контролы
(`TextArea`, `TextField`, `Button`, `Label`) создаются не в конструкторе, а лениво в
`ensureBuilt()` при первом обращении (`getRoot()`/`consumeInput()`/…). Причина: Spring
поднимает контекст в `RemembrancerApplication.init()`, когда JavaFX toolkit ещё не
инициализирован; создание контролов в конструкторе падает
(`ExceptionInInitializerError` → `PlatformImpl` `IllegalStateException`). В тестах
(без JavaFX) контекст также не должен создавать контролы. `ChatController` в
конструкторе лишь регистрирует действие (`chatView.onSend(this::send)`) — без сборки UI.

**3. Отправка.** `dialogChatClient.prompt().user(text).call().content()` в
daemon-`ExecutorService` (`chat-llm`), обновление UI — только через `Platform.runLater`
(Риск 1/3). На время запроса `sendButton` и `inputField` отключаются (`setBusy`).
Пустой ввод игнорируется (`consumeInput()` → `""`). Ошибка LLM — в `errorLabel` +
ERROR в лог, в `pending_operations` не пишется (D-DIALOG-NO-QUEUE, I-22); очереди на
этом шаге нет.

**4. MainWindow** инжектит `ChatView` и ставит `chatView.getRoot()` в центр сцены
(вместо прежнего `Label`).

**5. Исправлена опечатка в `messages_en.properties`:** строка
`error.sqlite: cannot open database connection.` заменена на
`error.sqlite=Failed to open the database. Check workspace permissions.` (было `:` вместо `=`; ключ не читался).

**Проверка:** `./gradlew test` — SUCCESS. Временный `Step0007CriteriaTest` (удалён):
`STEP0007-CRITERIA-OK chat.send=Отправить` (бины `ChatView`, `ChatController`,
`MainWindow`, `dialogChatClient`; ключи i18n) и `STEP0007-LLM-OK answer=Париж`
(round-trip к Ollama с `qwen2.5:14b`). GUI-прогон
`./gradlew run --args="--spring.ai.ollama.chat.options.model=qwen2.5:14b"` →
`Pre-flight пройден`, окно с чат-формой строится без исключений.

## Spike внешних зависимостей (Phase 0, шаг 00-08)

Дата: 2026-10-09
Окружение: macOS 27.0.1 (build 26A434), arm64, Apple M4 Pro, 24 GB RAM; Temurin OpenJDK 25.0.4.1+1 LTS.

Все семь spike'ов выполнены. Подробные отчёты — в `spikes/<name>/RESULT.md`. Ни один spike не
дал жёсткого FAIL, блокирующего фазу; для Spike 1 зафиксировано превышение ориентиров по latency/RAM.

### 1. GLiNER2.5-Decide (ONNX) + tokenizer
- Гипотеза: модель `onnx-community/GLiNER2.5-Decide-ONNX` (Apache-2.0) доступна и лицензионно
  совместима; DeBERTa-v3-large ONNX загружается и исполняется в ONNX Runtime Java (CPU); токенизатор
  реализуем в Java; latency ~385 мс p50 @64 токена (spike 00/08); RAM ~1.5 GB.
- Результат: **PASS** (с оговоркой по latency/RAM).
- Факты: ORT 1.20.0, `load_ms=253`; RSS после загрузки ~284 MB, после warm-up ~1.79 GB,
  финальный ~2.68 GB. Latency p50: S=8 → 301 мс, S=16 → 277 мс, S=32 → 395 мс,
  **S=64 → 385.5 мс (min 373 / max 447)**, S=128 → 504 мс, S=256 → 733 мс, S=512 → 1367 мс.
  Токенизатор: DJL `ai.djl.huggingface:tokenizers:0.21.0-0.38.0` грузит `tokenizer.json`
  (`tokenizer_load_ms=277`, `maxLength=512`, `truncation=LONGEST_FIRST`), корректные DeBERTa-v3
  BPE-id и special-token'ы, decode round-trip работает. Модель ≈832 MB fp16, ~340M параметров.
- Следствие: выбрать реализацию токенизатора — **DJL `ai.djl.huggingface:tokenizers`** (для шага
  `03-02`); собственная реализация не требуется. Измеренная latency (~2.3× от ориентира) и RAM
  (~1.8 GB) — эксплуатационная заметка: `D-GLINER-PARALLEL-GUARDRAILS` остаётся применимым
  (~0.4 c параллельно генерации), но требование к RAM приложения повысить либо оценить
  меньшую/квантованную модель в Phase 3. Переизмерить на целевом железе.

### 2. sqlite-vec в jpackage
- Гипотеза: собранный через jpackage `app-image` находит `vec0.dylib` и `load_extension` работает.
- Результат: **PASS**.
- Факты: macOS arm64 app-image (Temurin 25.0.4.1, sqlite-jdbc 3.53.2.1, `vec0.dylib` из
  `src/main/resources/app/native/macos-aarch64/`). `SELECT vec_version()` → `v0.1.9`; KNN
  виртуальной таблицы `vec0` вернул `{rowid=1,distance=0.0} {rowid=3,distance=1.4142135381698608}`.
  Ошибок SIP/AMFI нет (jpackage ad-hoc подписывает bundle и переподписывает dylib; hardened-runtime
  флага нет). Нефатальное предупреждение Java 25 JEP 472 о native access.
- Следствие: изменений в `NativeLibraryLoader`/jpackage-сборке не требуется. Резолвить dylib из
  каталога приложения (`codeSource.getLocation()` / `jpackage.app-path`), а не из temp-распаковки.
  При будущей подписи Developer ID + hardened runtime — подписывать dylib тем же Team ID либо
  включить entitlement `com.apple.security.cs.disable-library-validation`. Добавить
  `--enable-native-access=ALL-UNNAMED` в `--java-options`.

### 3. NLI (`cointegrated/rubert-base-cased-nli-threeway`) ONNX
- Гипотеза: модель конвертируется в ONNX, токенизатор реализуем в Java, ORT Java выполняет 3-way NLI.
- Результат: **PASS**.
- Факты: `model.onnx` (711.7 MB, BERT `BertForSequenceClassification`, 12 слоёв, hidden 768,
  vocab 119547), ORT 1.20.0 CPU, `load_ms≈193`. Входы `input_ids`/`attention_mask`/`token_type_ids`
  INT64, выход `logits` `[-1,3]`, `id2label={0 entailment,1 contradiction,2 neutral}`. Чисто-Java
  `BertWordPieceTokenizer` (do_lower_case, strip_accents, truncation right @512) даёт корректные
  id. Точность 8/10 на ручных русских парах (обе ошибки — сложные neutral, где contradiction
  0.536/0.462 и 0.577/0.421). Latency p50 **4 мс** (min 3 / max 7), tokenize ~0.026 мс.
- Следствие: NLI реализуется в процессе (ORT Java + Java-токенизатор), Python в runtime не нужен
  (NFR-P-06 соблюдён). Поддерживает `D-NO-FALLBACK-REFLECTION`; latency не критична. При настройке
  порогов в Phase 7 учесть близкие neutral/contradiction.

### 4. PlantUML ELK (SVG без Graphviz)
- Гипотеза: ELK встроен (≥1.2024.6), Graphviz не нужен для sequence/activity/mindmap, SVG headless.
- Результат: **PASS** (премиса про mindmap уточнена).
- Факты: PlantUML 1.2026.7, Graphviz **не установлен**; sequence/activity/mindmap/class рендерятся
  в валидный headless SVG (803/56/7/110 мс). ELK присутствует в jar (`org/eclipse/elk/**` +
  `net/sourceforge/plantuml/elk/**`). «Using ELK» в логе отсутствует (в 1.2026.7 не логируется).
- Следствие: зависимость от ELK **не нужна для mindmap** (использует собственный layout —
  фальсифицировано удалением ELK-классов: `mindmap.svg` байт-идентичен). Реальный потребитель ELK —
  **class**-диаграмма (без ELK падает, т.к. `dot` отсутствует). Оставить встроенный ELK-jar;
  Graphviz можно не устанавливать.

### 5. JFreeChart → SVG (JFreeSVG)
- Гипотеза: JFreeChart + JFreeSVG дают валидный SVG headless; PNG без доп. зависимостей.
- Результат: **PASS**.
- Факты: JFreeChart 1.5.6 + `org.jfree:org.jfree.svg:4.0`, `-Djava.awt.headless=true`.
  bar: `svgOk=true pngOk=true svgSize=15109 pngSize=16373`; line:
  `svgOk=true pngOk=true svgSize=17252 pngSize=19914`; оба SVG начинаются с XML/`<svg …>` и содержат
  векторную разметку (`<path>/<rect>/<line>`), не растр.
- Следствие: `ChartService` (Phase 17) использует JFreeChart + JFreeSVG напрямую; headless и
  векторно; GraalJS/Batik не нужны. Зависимости уже объявлены в `build.gradle.kts`.

### 6. Whisper JNI (Java 25)
- Гипотеза: whisper-jni работает на Java 25, ggml-base грузится, нативы из JAR через `System.load`.
- Результат: **PASS**.
- Факты: whisper-jni 1.7.1, Temurin 25.0.4.1, macOS aarch64. ggml-base.bin 147,951,465 B
  (sha256 `60ed5bc3dd14eea856493d334349b405782ddcaf0028d4b5df4088345fba2efe`). Нативы
  распаковываются из JAR в temp и грузятся `System.load`, без `UnsatisfiedLinkError`/SIP-проблем.
  Расшифровки RU/EN/контрольные корректны; latency 94 мс (GPU/Metal) и ~254 мс (CPU) на 3.8 c аудио.
  Windows AVX2/FMA/F16C на macOS не проверяются (другая сборка нативов).
- Следствие: `SttService` реализуем на whisper-jni без jpackage-специфичных фиксов. Обязателен флаг
  `--enable-native-access=ALL-UNNAMED` (JEP 472). Native-библиотеки — из JAR; smoke-тест упакованного
  образа остаётся за шагом `13-05`.

### 7. chat_memory (Spring AI, фиксированная версия)
- Гипотеза: схема `SPRING_AI_CHAT_MEMORY` точно совпадает с ожидаемой Spring AI; Flyway создаёт
  таблицу; `JdbcChatMemoryRepository` читает/пишет; сохраняются только user/assistant (I-15).
- Результат: **PASS**.
- Факты: Spring AI 2.0.1. Постоянный интеграционный тест
  `src/test/java/kavalex/remembrancer/ChatMemoryIT.java` (4 теста) — зелёный, входит в `./gradlew build`
  через include `**/*IT.class`. PRAGMA-колонки ровно `[conversation_id, content, type, timestamp,
  sequence_id]`; CHECK на `type` отвергает `BOGUS`; порядок user/assistant по `sequence_id`
  соблюдается; `ToolResponseMessage` и `AssistantMessage` с tool-calls не персистятся (I-15);
  `saveAll` заменяет разговор (delete+insert в транзакции).
- Следствие: изменения схемы не требуются — `D-CHAT-MEMORY-SCHEMA-LOCK` подтверждён. Flyway-миграция
  Phase 0 создаёт таблицу в ожидаемом для Spring AI 2.0.1 виде; `initialize-schema=never` корректен.

### Итог
- Критичные зависимости (1 GLiNER/tokenizer, 3 NLI, 7 chat_memory) проверены — MVP Phase 1/3/7/8
  разблокированы.
- Поздние зависимости (2 sqlite-vec, 4 PlantUML, 5 JFreeChart, 6 Whisper) проверены — Phase 13/17/18
  разблокированы.
- Единственное числовое отклонение — latency/RAM GLiNER (Spike 1); зафиксировано выше, не блокирует.
- `spikes/` — временный каталог; удалён после шага в соответствии с критерием завершения (1.7 GB
  моделей/бинарников в git не коммитятся). На момент удаления в каждом каталоге был `RESULT.md` и
  логи; итоговые факты зафиксированы выше.

## 01/01 — запись реплик через `MessageService` (UI не обращается к репозиториям)

**Дата:** 2026-10-14T00:00:00+03:00
**Тип:** deviated
**Причина:** шаг `01-01` §6 предписывает `ChatController` инжектить `SessionService` **и
`MessageRepository`** напрямую. Это противоречит инженерному правилу слоёв
(`ENGINEERING.md §1`: `ui → services → storage`; запрет «`ui` обращается к `storage`
напрямую») и `ARCHITECTURE.md` §748 («UI → Оркестратор: `ChatController` … UI не
обращается к репозиториям напрямую»). Правило принудительно проверяется существующим
`ArchitectureTest#uiDoesNotDependOnStorage` — прямой инжект репозитория в `ui` сломал бы
`./gradlew build`.

**Что изменено:**
1. Добавлен `services/MessageService` — фасад над `storage.MessageRepository`
   (`append(sessionId, role, content)` со временем `Instant.now()`, `findBySessionId`).
2. `ui/ChatController` инжектит `SessionService` и **`MessageService`** (не репозиторий);
   использует `sessionService.sessionId()` (возвращает `String`, тип `storage.SessionRow`
   в `ui` не протекает).
3. `SessionService`/`MessageService` (слой `services`) зависят от `storage` — направление
   разрешено (`ENGINEERING §1`).

**Замечания:**
- `SessionRepository`/`MessageRepository` объявлены в `storage`, как в шаге и как уже
  сделано для `ProcessingRepository` (в проекте порты репозиториев лежат в `storage`,
  несмотря на рекомендацию `ENGINEERING §1` объявлять интерфейс в потребляющем слое;
  менять существующую конвенцию в этом шаге не стал).
- Логика «инкремент `message_count`» оставлена в `SessionService` (как в §3 шага);
  `MessageService` только пишет/читает `messages`.

**Альтернативы:** положить порты `SessionRepository`/`MessageRow` в `services` (расходится
с существующим `ProcessingRepository`); дать `SessionService` метод записи сообщений
(смешение ответственностей, но без нового класса). Отклонены.

**Проверка:** `ArchitectureTest` зелёный; `SessionPersistenceIT` покрывает критерии 1–5.

## 01/02 — операторы стриминга без `publishOn`

**Дата:** 2026-10-14T00:30:00+03:00
**Тип:** deviated (косметически)
**Причина:** шаг `01-02` §2 приводит ориентир с `.publishOn(Schedulers.fromExecutor(executor))`
и прямо оговаривает: «точный набор операторов … сверить с зафиксированной версией Spring AI;
цель — не блокировать JavaFX Application Thread и обновлять UI только через `Platform.runLater`».

**Решение:** `publishOn` не используется. `send()` (вызывается из FX-потока) запускает
подписку в `chatExecutor` (`executor.execute`), чанки приходят из реактивных потоков Ollama
и переадресуются в UI исключительно через `Platform.runLater(Runnable)` (FIFO сохраняет
порядок; поток чанков последователен по контракту Reactor). Полный текст накапливается в
реактивном колбэке, в FX-поток передаётся уже неизменяемая `String` (`answer.toString()`),
чтобы избежать гонок на `StringBuilder`. Обработка чанков реактивным потоком исключает
конкуренцию за единственный поток `chatExecutor` и снимает риск взаимной блокировки.

**Альтернативы:** `.publishOn(Schedulers.fromExecutor(executor))` на том же однопоточном
`chatExecutor`, что и внешний `execute` (избыточно, риск конкуренции за поток). Отклонено.

**Проверка:** временный живой тест `Step0102CriteriaTest` (удалён): 21 чанк, полный текст
(33 символа) совпал с `chat_memory` (`USER`+`ASSISTANT`, I-15). `./gradlew build` — SUCCESS.

## 01/03 — трактовка критерия 1 (`SessionService` в `ChatController`)

**Дата:** 2026-10-14T01:00:00+03:00
**Тип:** clarification
**Причина:** критерий 1 шага `01-03` гласит «`MessageRepository`/`SessionService` не вызываются
из `ChatController` напрямую», однако §4 того же шага предписывает `ChatController` вызывать
`rawPersistService.persistUser(sessionId, …)` — т.е. `ChatController` обязан знать `sessionId`,
единственный источник которого — `SessionService.sessionId()` (он же задаёт `conversationId`
для `MessageChatMemoryAdvisor`, D-B3).

**Решение:** запись (`MessageRepository.append` + инкремент `message_count`) полностью вынесена
из `ChatController` в `RawPersistService`; `MessageService` стал read-only. `ChatController`
обращается к `SessionService` исключительно за идентичностью сессии (`sessionId()`), что
необходимо для советника памяти и не является операцией записи. Критерий 1 трактуется как
запрет прямых **записей** (`append`/`incrementMessageCount`) из `ChatController`, а не как
запрет получения идентификатора сессии.

**Что изменено:**
1. Новый `services/RawPersistService` (единственная точка записи реплик): `persistUser`/
   `persistAssistant(sessionId, content, ts)` под `ConcurrencyGuard.withWriteLock` + транзакцией
   `TransactionTemplate` (writer-pool, `@Primary`). `TransactionTemplate`/`PlatformTransactionManager`
   предоставлены Spring Boot (verify, don't recreate — явные бины не создавались).
2. `services/MessageService` — read-only (метод `append` удалён).
3. `ui/ChatController` — вместо `messageService.append` + `sessionService.incrementMessageCount`
   вызывает `rawPersistService.persistUser/persistAssistant`; ошибка записи → `showError` +
   `setBusy(false)` (WF-1 §3.3).

**Проверка:** `RawPersistServiceIT` (2 теста: транзакционная пара + откат обеих операций при
сбое инкремента); `SessionPersistenceIT` обновлён на `RawPersistService`; `ArchitectureTest` зелёный.

## 01/04 — сигнатура `SessionArchiveService.archive(...)` и таймаут неактивности

**Дата:** 2026-10-14T10:40:00+03:00
**Тип:** deviated
**Причина:** три уточнения к шагу `01-04`.

**1. `archive(SessionRow, String)` → `archive(SessionRow, List<MessageRow>, String, Instant)`.
** Шаг §3 задаёт контракт `String archive(SessionRow session, String endReason)`, читающий
`messages` внутри. Такой контракт требует от вызывающего (`SessionEndService`) повторного
чтения `messages`, чтобы (а) решить, вызывать ли архивацию вообще (D-SESSION-WITHOUT-MESSAGES),
и (б) заполнить `message_count` фактическим числом реплик (§2). Реплики читаются **один раз**
в `SessionEndService` и передаются в архив; `endedAt` передаётся, чтобы `metadata.json.ended_at`
точно совпал с `sessions.ended_at` (одно значение `now()` на завершение). Содержимое и путь
ZIP не изменились (DATA_MODEL §4).

**2. Таймаут неактивности — существующее `remembrancer.session.timeout-minutes`, а не новое
`remembrancer.session.idle-timeout`.** Шаг §5.г предлагает добавить `remembrancer.session.idle-timeout`
(PT1H), но namespace уже содержит `remembrancer.session.timeout-minutes: 60` (шаг 00-06,
`RemembrancerProperties.Session.timeoutMinutes`). Добавление второго свойства с тем же смыслом
дублировало бы конфигурацию; переиспользовано существующее (по умолчанию 60 мин = 1 ч).

**3. Закрытие при shutdown — синхронный вызов `endSession("shutdown")` из слушателя
`ApplicationShutdownEvent`** (в `ChatController`, сразу после `dispose()` активной подписки).
Если процесс убит до срабатывания (kill -9), сессия закрывается как `crash` при следующем
старте (FR-RP-05) — оба варианта валидны (I-2). GUI-путь не покрыт автотестом (нет headless-JavaFX),
механизм проверен `SessionEndServiceIT` на уровне `SessionEndService`.

**Что изменено:**
1. `storage/SessionRepository` + `JdbcSessionRepository`: метод `closeSession(sessionId, endedAt,
   endReason, archivePath, messageCount)` — `UPDATE ... WHERE session_id=? AND ended_at IS NULL`
   (однократность, FR-RP-04).
2. Новый `services/SessionArchiveService` — сборка ZIP (`.zip.tmp` → `ATOMIC_MOVE`), формат
   `messages.json`/`metadata.json` по DATA_MODEL §4.
3. Новый `services/SessionEndService` — оркестратор (`processing=archive` → ZIP → `closeSession`
   под `ConcurrencyGuard`+`TransactionTemplate` → `clearHistory` → `processing.clear()`),
   `recoverCrashedSession()` для crash-сценария, периодический монитор таймаута.
4. `services/SessionService`: `clearHistory(sessionId)`, `touch()`/`lastActivityAt()`,
   `resetAfterSessionEnd()` (сброс кэша, чтобы после завершения следующий `sessionId()` создал
   новую сессию).
5. `config/ExecutorConfig`: демонический бин `sessionTimeoutScheduler`.
6. `ui/ChatView`: кнопка `endSessionButton` + `onEndSession(...)`, `showInfo`/`showSessionError`,
   `setBusy` отключает кнопку; `ui/ChatController`: `/end`, кнопка, `touch()`, shutdown-hook.
7. `config/StartupInitializer`: вызов `sessionEndService.recoverCrashedSession()` после Flyway и
   `clearStaleProcessing()`.
8. i18n `session.end.button`/`.done`/`.error` в ru/en/base.

**Проверка:** `SessionEndServiceIT` (5 тестов: архивация+закрытие, повторный триггер no-op без
перезаписи, пустая сессия без архива, crash-recovery, сбой архивации оставляет сессию активной
и `processing` активным). `./gradlew build` — SUCCESS (21 тест).

## 01/04 — shutdown-сценарий закрывается синхронно в слушателе события

**Дата:** 2026-10-14T10:41:00+03:00
**Тип:** clarification
**Причина:** критерий 9 шага `01-04` допускает: «сессия закрыта с `end_reason='shutdown'`
(или корректно закрыта при следующем старте как `crash` — допустимо, фиксируется в
`ralph/DECISIONS.md`)». GUI-shutdown нельзя проверить headless.
**Решение:** `ApplicationShutdownEvent` (публикуется `MainWindow` при закрытии окна) обрабатывается
синхронно в `ChatController.onShutdown`: сначала `dispose()` активной подписки, затем
`SessionEndService.endSession("shutdown")`. Тест на уровне `SessionEndService.endSession("shutdown")`
не отличался бы от `"user_command"` (та же ветка), поэтому отдельный автотест не добавлен.

## 00/xx — удалён недокументированный registerShutdownHook (Platform.exit при старте)

**Дата:** 2026-10-20 (аудит фаз 00–02)
**Тип:** audit-fix
**Проблема:** в `RemembrancerApplication` был недокументированный `@EventListener(ApplicationReadyEvent)`
метод `registerShutdownHook()`: `Platform.exit()` сразу при готовности контекста (ещё до `start()`,
на launcher-потоке) + `Runtime.addShutdownHook(context.close())`. Спека 00-02 предписывает
закрытие только через `stop() → context.close()`. Приложение работало лишь потому, что ранний
`Platform.exit()` в JavaFX 25 фактически no-op; поведение зависит от способа запуска (jpackage) и версии OpenJFX.
**Решение:** метод удалён полностью — эталонный pattern A (00-02). Завершение процесса:
implicit exit (закрытие последнего окна → `stop()` → `context.close()` → daemon-потоки гаснут).
**Проверка:** `./gradlew build` зелёный; ручной прогон при `remembrancer.preflight.checks.llm=false`
(без Ollama): окно открывается, закрытие окна завершает процесс < 1 c с exit code 0.

## 01/xx — сериализация всего потока закрытия сессии; cancel-then-end через порт DialogStreamControl

**Дата:** 2026-10-20 (аудит фаз 00–02)
**Тип:** audit-fix
**Проблема 1 (спека 01-04, риск 3):** под writer-lock был только `closeSession`; `setActive("archive")`,
чтение messages и ZIP шли вне лока, rowcount UPDATE игнорировался → двойной триггер
(таймаут-монитор × /end) давал двойную LLM-суммаризацию и дубликаты строк `summaries`.
**Решение 1:** `doEndActiveSession` целиком под `concurrencyGuard.withWriteLock`, активная сессия
повторно выбирается уже под локом — второй триггер получает `findActive()=empty` → no-op.
**Проблема 2 (спека 01-04, риск 5):** подписка стрима отменялась только при shutdown; ответ
ассистента мог дописаться и персиститься в закрытую сессию ПОСЛЕ архивации → архив без
полной переписки (нарушение FR-RP-03).
**Решение 2:** порт `services/DialogStreamControl { void abortAndPersistPartial(); }`,
реализация — `ChatController` (ui→services легально; `ObjectProvider` в `SessionEndService`
разрывает конструкторный цикл ChatController↔SessionEndService). `SessionEndService` зовёт порт
первым делом внутри лока: подписка отменяется, накопленный частичный ответ персистится
через `RawPersistService` (реентерантный лок) — снапшот messages всегда полный. Работает для
всех триггеров (кнопка /end, `/end`, таймаут, shutdown, crash-recovery).
**Проверка:** SessionEndServiceIT.doubleTrigger (2 потока → 1 summary-строка, 1 ZIP, 1 вызов
summarize); ChatControllerTest.abortActiveStream (dispose + персист частичного ответа);
`./gradlew build` — SUCCESS.

## 02/xx — бюджет транскрипта суммаризации; id саммари 16 hex

**Дата:** 2026-10-20 (аудит фаз 00–02)
**Тип:** audit-fix
**Проблема 1:** `renderTranscript` не ограничивал длину транскрипта → длинная сессия может
превысить num-ctx (16384) модели, суммаризация упадёт на стороне Ollama. Спека 02-01 молчала.
**Решение 1:** бюджет `remembrancer.tasks.summarize.transcript-max-chars` (дефолт 12000,
запас ниже num-ctx; дефолт только в `RemembrancerProperties`); при превышении берутся самые
поздние реплики (recent-first), строки-заглушки «(Ранние реплики опущены.)» перед списком;
реплика длиннее бюджета срезается с головы. Строка-заглушка — часть промпта для LLM (промпт-слой
русскоязычный per workspace/prompts/summarize.md), к UI-i18n отношения не имеет.
**Проблема 2:** id саммари — 8 hex при 16 hex у сессий; унифицировано до 16 hex (8 байт).
**Проверка:** SummarizationServiceTest (бюджет: in/out/перегруженная реплика/точное попадание;
негативный summarize → RuntimeException); SummaryServiceIT (регексы 16 hex, rollback-тест
FR-S-04); `./gradlew build` — SUCCESS.

## 03/01 — размещение конфигурации модели, ленивая загрузка, обёртка над OrtSession

**Дата:** 2026-10-20
**Тип:** architectural
**Причина:** спека 03-01 предлагает «DecisionModelConfig в пакете core», «бин OrtSession» и
warm-up «через @PostConstruct». Три отклонения от спеки — ради соответствия ENGINEERING
§1/§2/§3.4 и зелёного `./gradlew build` без файла модели на диске.
**Что изменено:**
1. `DecisionModelConfig` размещён в `config/` (а не `core/`): ENGINEERING §2 и
   ARCHITECTURE §20 — `@Configuration` только в `config/`.
2. Spring-бин — обёртка `DecisionModel`, а не сырой `OrtSession`: ENGINEERING §1 (вендорные
   типы `ai.onnxruntime.*` не выставляются наружу как бины и не протекают в API). Доступ к
   сессии/среде — package-private методы `session()`/`environment()` внутри пакета
   `decision` для шагов 03-02/03-03.
3. Загрузка ленивая (`@Bean @Lazy` + `DecisionModelInitializer` как `ApplicationRunner`), а не
   `@PostConstruct` (ENGINEERING §3.4: оркестрация — через `ApplicationRunner`). Модель
   ≈832 МБ отсутствует в git и на диске, поэтому бин создаётся только при наличии файла; иначе
   `DecisionModelInitializer` пишет WARN и откладывает критичность на pre-flight (Phase 6).
   Fail-fast (FR-JEV-06) сохраняется: при наличии файла отсутствие/повреждение → `IllegalStateException`
   со старта. `OrtEnvironment` — JVM-wide singleton ORT, намеренно не закрывается (закрытие
   сломало бы последующие `getEnvironment()`), закрывается только `OrtSession`.
**Альтернативы:** держать `OrtSession` бином — нарушает ENGINEERING §1; грузить модель в
`@PostConstruct` — уронит контекст без файла (красный `build`); закрывать `OrtEnvironment` —
риск для NLI (Phase 7) и повторных сессий.
**Проверка:** `./gradlew build` — SUCCESS (unit `DecisionModelTest`: missing/directory/corrupt
→ `IllegalStateException` с путём и подсказкой, resolve, дефолты секции; `DecisionModelIT`
пропускается без модели, при наличии проверяет load/warm-up/IO `input_ids`+`attention_mask`);
`git status` не показывает `*.onnx`; README копируется в `<workspace>/models/decision/`.

## 03/02 — версия DJL-токенизатора в Version Catalog (`0.38.0`, не `0.21.0-0.38.0`)

**Дата:** 2026-10-21
**Тип:** deviated (критерий завершения №2 шага `03-02`)
**Причина:** критерий требует в `gradle/libs.versions.toml` `djlTokenizers = "0.21.0-0.38.0"`.
Проверка `maven-metadata.xml` (`repo1.maven.org/maven2/ai/djl/huggingface/tokenizers/`)
показывает, что артефакт `ai.djl.huggingface:tokenizers` имеет версии `0.15.0 … 0.39.0`;
строки `0.21.0-0.38.0` среди них нет. Это нативная версия сборки tokenizers (из
`native/lib/tokenizers.properties`), попавшая в отчёт spike `00-08` как `0.21.0-0.38.0`.
`./gradlew dependencyInsight` подтверждает резолв `ai.djl.huggingface:tokenizers:0.38.0`.
**Что изменено:** `djlTokenizers = "0.38.0"` в `gradle/libs.versions.toml` (с комментарием,
поясняющим, что `0.21.0-0.38.0` — версия нативной сборки внутри jar). `build.gradle.kts`
использует `libs.djl.tokenizers`.
**Альтернативы:** указать `0.21.0-0.38.0` — сборка падает (артефакт не существует); поднять до
`0.39.0` — вне объёма шага и spike-факта. Отклонены.
**Проверка:** `./gradlew build` — SUCCESS; `DecisionTokenizerTest` (8 тестов) — зелёный.

## 03/02 — лог загрузки токенизатора: поле `tokenizer_load_ms`; тесты на реальном `tokenizer.json`

**Дата:** 2026-10-21
**Тип:** clarification
**Причина:** критерий №4 требует логировать `tokenizer_load_ms`. В реализации поле называлось
`load_ms`. Переименовано в `tokenizer_load_ms` в `DecisionTokenizer.open`.
**Замечание:** в `build/step-0302-workspace/models/decision/` присутствует реальный
`tokenizer.json` (8.3 МБ, каталог `build/` в `.gitignore`), поэтому тесты, требующие файла
(round-trip, CLS/SEP, обрезка 512, стабильность id), не пропускаются, а реально проходят:
`DecisionTokenizerTest` — 8/8 без скипов. Путь по умолчанию берётся из системного свойства
`remembrancer.test.decision-tokenizer` (иначе `build/step-0302-workspace/…`).

## 03/03 — контракт промпта и softmax внутри вопроса; срез [CLS]/[SEP]

**Дата:** 2026-10-21 (уточнено 2026-10-23 по `FIX-PLAN-2026-10-23.md` и `conversion/reference.json`)
**Тип:** deviated (критерии завершения шага `03-03`)
**Причина:** спека требует «логиты → softmax → `label, probability`» и «подготовка `OnnxTensor`
(карты входов по именам из лога 03-01)». Оба пункта уточнены по эталону Python-реализации
(`conversion/reference.json`, 6 кейсов) — перебор и догадки отменены.
**Что изменено:**
1. **Softmax внутри одного вопроса.** GLiNER2.5-Decide нормирует логиты меток **внутри вопроса**:
   `softmax(z)_i = exp(z_i − max) / Σ exp(z_j − max)`. Сумма вероятностей вопроса = 1 (допуск 1e-6).
   Межвопросной нормировки нет. Реализовано в `core/LogitConverters.softmax` (вычитание максимума
   обязательно — устойчивость к переполнению). Пороги WF-6 применяются к этой нормированной
   вероятности. Первоначальное решение «sigmoid, метки независимы» **отменено эталоном**.
2. **Форма промпта — по эталону.** Разметка: `([P] <задача> ([L] метка-1[L] метка-2 ) )`, блоки
   разделяются `[SEP_STRUCT]`, после последнего — `[SEP_TEXT]` и текст. Метка идёт **после** маркера
   (`[L] payments`), без хвостового `[L]`, блок задачи **не дублируется**. Текст **нормализуется**:
   нижний регистр, разбиение на слова/пунктуацию по правилам GLiNER `WhitespaceTokenSplitter`,
   добавление `.` при отсутствии `.`/`!`/`?`. Реализовано в `core/GlinerPrompt`
   (`build(List<Question>, String)`, `normalizeText`/`splitText`).
3. **Входы без `[CLS]`/`[SEP]`.** `DecisionTokenizer.Encoding` возвращает id со спец-токенами
   (`TemplateProcessing` `[CLS] A [SEP]`); модель ждёт последовательность **без** них, поэтому
   `DecisionService` срезает первый и последний элемент (`Arrays.copyOfRange`). Позиции маркеров —
   **точные индексы токенов `[L]`** в срезанной последовательности, **без числового смещения**;
   порядок = порядок меток вопроса; число позиций обязано совпадать с числом меток (иначе fail-fast).
   Переборное смещение `MARKER_POSITION_OFFSET` удалено.
4. **`score(String)` возвращает `double`, а не тип `Score`.** ARCHITECTURE §11 описывает
   `score(text, criterion)`, но оба потребителя (`03-06`, `WF-21`) используют
   `decisionService.score(text) → double`: типизировать здесь нечего, порог и так применяет
   вызывающий код. Отдельный тип `Score` не вводится. Для softmax вопрос `score` использует
   **две** метки `confident`/`unconfident`; возвращается P(confident).
5. **Зависимости внедряются через `ObjectProvider`.** Модель (≈832 МБ) и `tokenizer.json` — вне
   git, бины `03-01`/`03-02` объявлены `@Lazy` (см. их решения). Прямая конструкторная инъекция
   создала бы их на старте контекста и уронила `./gradlew build` без модели. `ObjectProvider`
   позволяет сервису существовать всегда, а инференсу — падать fail-fast с внятным текстом
   (`FR-JEV-06`), без «тихих» дефолтов.
6. **Метки `choose` — `displayName` + `description`.** В блок задачи добавляются описания тем как
   `[DESCRIPTION] label: desc` (формат эталона): без описаний контрольный набор даёт 2 из 8
   промахов, с описаниями — 1 из 8 (порог ≥7/8).
**Альтернативы:** sigmoid — противоречит эталону (сумма ≠ 1, пороги на «независимой» шкале);
включение `[CLS]`/`[SEP]` — давало смещение позиций и требовало переборного оффсета; тип `Score` —
лишняя обёртка. Отклонены.
**Проверка:** `./gradlew build -Dremembrancer.test.decision-workspace=$HOME/.remembrancer
-Dremembrancer.require-decision-model=true` — SUCCESS. `DecisionPromptGoldenTest` — совпадение
`input_ids` (**39** токенов; в исходном тексте FIX-PLAN ошибочно указано 41) и `marker_positions`
`[4,6,8,17,19]` с эталоном; вероятности совпадают с допуском 1e-3. `DecisionServiceIT` — 7 из 8
(порог). `DecisionModelIT` — выполняется (не пропущен). Целостная токенизация всего промпта строкой
воспроизводит эталон, поэтому per-token fallback не понадобился.
**Открытый вопрос:** снят — контракт подтверждён прогоном модели 2026-10-23.

## 03/04 — транслитерация в `TopicIds.kebab`; seeding вынесен в сервис; тип исключения коллизии

**Дата:** 2026-10-21
**Тип:** deviated (критерии завершения шага `03-04`)
**Причина:** спека задаёт `kebab` как «не-[a-z0-9]→`-`», но критерий №4 требует, чтобы
`Ёлки-Палки Ёлка` давал «допустимый kebab». Правила спеки на кириллице дают пустой идентификатор.
**Что изменено:**
1. **`TopicIds.kebab` транслитерирует кириллицу** по фиксированной таблице в классе
   (`ё→e`, `й→y`, `х→kh`, `ц→ts`, `ч→ch`, `ш→sh`, `щ→shch`, `ю→yu`, `я→ya`, `ъ`/`ь` отбрасываются).
   Порядок: NFD + удаление `\p{Mn}` (сводит `ё` к `е`), транслитерация, нижний регистр,
   всё не-`[a-z0-9]` → дефис, схлопывание, обрезка краёв. Таблица в коде намеренно:
   `topic_id` попадает в `summaries.topic_id` и обязан быть стабильным между запусками,
   поэтому locale-зависимые правила неуместны. Пустой результат (пустая строка, `---`, `«»`,
   `ъь`) → `IllegalArgumentException` (D-FAIL-FAST).
2. **Seeding живёт в `services/TopicSeedService`, а `StartupInitializer` его вызывает.**
   ENGINEERING §3.4: `ApplicationRunner` — оркестрация, без транзакций и блокировок.
   Транзакция + writer-lock (D-CONCURRENCY) написаны в сервисе — тем же шаблоном, что
   `SummaryService`/`SessionEndService`. Порядок в раннере: после `flywayRunner.migrate()`,
   **до** `recoverCrashedSession()` — пустая БД без тем и есть первый запуск.
3. **Коллизия `topic_id` → `DataAccessException`, не `DuplicateKeyException`.** Драйвер SQLite не
   отдаёт SQLState, который Spring транслирует в `DuplicateKeyException`: приходит
   `UncategorizedSQLException`. Отказ БД и его отсутствие «тихого» дефолта — то, что проверяет
   D-FAIL-FAST; конкретный класс здесь не важен, поэтому тест проверяет `DataAccessException`.
4. **`findEmbedding` возвращает `Optional.empty()` на SQL NULL.** `Stream.findFirst()` на
   списке с `null`-элементом бросает NPE, поэтому проверка на `null` явная. Отсутствие
   эмбеддинга — это «нет значения», а не пустой массив (Phase 4 заполняет кэш).
5. **Дефолтный список тем только в `application.yml`** (ENGINEERING §8, «Дубль дефолта»):
   в классе свойств `defaults = List.of()` без значений + `@NotEmpty`, то есть пустая
   конфигурация прерывает запуск. Шесть тем (`payments`, `hr`, `it-support`, `projects`,
   `home`, `misc`) заданы в yml.
**Альтернативы:** ASCII-only `kebab` — противоречит критерию №4 и русскоязычным темам;
транзакция в раннере — нарушает ENGINEERING §3.4; ослабление проверки коллизии — потеря
fail-fast. Отклонены.
**Проверка:** `./gradlew build` — SUCCESS; 167 тестов, 0 провалов (6 пропущены: `DecisionServiceIT`
и `DecisionModelIT` ждут `model.onnx`). `TopicIdsTest` — 11 тестов (кириллица, `ё`, регистр,
дефисы, цифры, не-ASCII-пунктуация, отказы). `TopicRepositoryIT` — 13 тестов (seeding: вставка,
идемпотентность, сохранение пользовательских тем; `findActive`/сортировка; `findById` round-trip
`created`; `updateStatus` прячет/возвращает; round-trip `embedding` 768×4 байт; отказ на коллизии).

## 03/05 — пороги берутся из существующей секции `decision.greeting-router`; UI выбора темы — заглушка до 03-07

**Дата:** 2026-10-21
**Тип:** deviated (критерии завершения шага `03-05`)
**Причина:** две правки против буквы спеки, обе — чтобы не плодить дубли и не делать вид,
что UI готов раньше, чем он есть.
**Что изменено:**
1. **Пороги живут в `remembrancer.decision.greeting-router.*`, а не в новой секции
   `remembrancer.topics`.** Секция `threshold-auto: 0.7` / `threshold-list: 0.4` уже была
   объявлена в Phase 0 и уже продублирована в `application.yml`. Создание второй копии
   порогов в `topics` дало бы «дубль дефолта» (ENGINEERING §8) и два места, где можно
   рассинхронизировать значения. `TopicRouter` читает существующие свойства.
2. **Граница авто-выбора строгая: `p > thresholdAuto`.** При `p == 0.7` возвращается
   `NeedsSelection`, а не `AutoAssign` — при равенстве с порогом авто-выбор не подтверждён,
   и «лишний» вопрос пользователю дешевле, чем молчаливое закрепление неверной темы.
   Условие `p >= thresholdList` для показа списка остаётся нестрогим: там порог отвечает
   за отсев, а не за решение.
3. **UI показа выбора темы — заглушка до 03-07.** `ChatView.setTopic` и `offerTopicSelection`
   показывают информационные строки (`topic.assigned`, `topic.selection.pending`).
   `ChatView.onTopicSelectionRequest(Consumer<List<ChoiceOption>>)` — точка подключения,
   которую 03-07 заполнит реальными кнопками. Заглушка не притворяется готовым UI:
   пользователь видит, что тема не выбрана, и диалог продолжается (WF-6).
   «Создать новую» и «Без темы» в `TopicDecision` не кодируются — это действия UI (03-07).
4. **Маршрутизация не блокирует генерацию.** В `ChatController.send` вызов
   `topicRouter.route` добавлен на `chatExecutor` **до** `startStream`, отдельной задачей:
   реплика уже сохранена, LLM отвечает независимо от исхода маршрутизации. Сбой
   Decision-слоя → `topic.route.error` в UI, но ответ ассистента формируется (FR-G-07,
   FR-D-06). Тема — улучшение ответа, а не условие его получения.
**Альтернативы:** новая секция `remembrancer.topics.auto-threshold` — дубль; `p >= threshold`
для авто-выбора — неоправданно рискованное автозакрепление; блокировка ответа при
`NeedsSelection` — противоречит WF-6; готовые кнопки в 03-05 — работа 03-07 в этой фазе.
Отклонены.
**Проверка:** `./gradlew build` — SUCCESS; 180 тестов, 0 провалов (6 пропущены:
`DecisionServiceIT` (5) и `DecisionModelIT` (1) ждут `model.onnx`). `TopicRouterTest` —
13 тестов: `KeepExisting` без вызова `DecisionService`; авто-выбор выше/ровно/чуть выше
порога; `NeedsSelection` с фильтром `p >= 0.4` и топ-3; показ всех тем, когда ни один кандидат
не достиг порога; пустой список тем; fail-fast без fallback; `display_name` как метка
классификатора.

## fixup/03 — Аудит фазы 03: переносы по матрице слоёв, фасады, дефолты порогов, логирование

**Дата:** 2026-10-26
**Тип:** architectural (уборка внутри фазы 03; вне нумерации `NN-MM`, запуск ручной)
**Причина:** аудит реализованной фазы 03 выявил нарушения чистой архитектуры
(`ENGINEERING §1`), идиом Spring Boot (`§3`) и мёртвый код. Переносы **вынужденные**,
а не косметика: каскад по матрице слоёв.
**Что изменено:**
1. **`DecisionService` и value-объекты переехали `core/`→`decision/`.** `core` не может
   зависеть от `storage`, а `TopicRouter` (маршрутизация тем) читает `TopicRepository`.
   Перенос `TopicRouter` в `services` лишает его видимости `core`, поэтому Decision-классы
   (`DecisionService`, `Choice`, `ChoiceOption`, `Noul`, `TopicCandidate`, `GlinerPrompt`,
   `LogitConverters`) перенесены в `decision/`. `RetrievalService` остался в `core`
   (ему `core→services+llm` разрешено).
2. **Фасад `services.GuardrailService` — `ui` больше не видит `decision`.** `ui` не имеет
   `decision` в матрице. Вызовы Noul/Score из `ChatController` инкапсулированы в фасад
   `GuardrailService` (`isAllowed`, `isLowConfidence`; порог уверенности читается внутри
   сервиса). Контракт в `services`, вызов — из `ui`.
3. **Порт `DialogStreamControl` остаётся в `services`, реализация — в `ui`
   (`ChatStreamCoordinator`).** Соответствует правилу «интерфейс в потребляющем слое,
   реализация в адаптере»; точка инжекции в `SessionEndService` не менялась
   (`ObjectProvider<DialogStreamControl>`).
4. **Дефолты порогов greeting-router — единственное место в классе свойств.** Блок
   `remembrancer.decision.greeting-router.threshold-auto/threshold-list` удалён из
   `application.yml`; значения 0.7/0.4 живут только в `RemembrancerProperties.Decision.GreetingRouter`
   (был «дубль дефолта», `§8`). Заодно `spring.ai.ollama.*` переведены на канонические
   (не рекомендованные к удалению) ключи `chat.model`/`chat.temperature`/`chat.num-ctx`/`embedding.model`;
   бизнес-настройки модели читаются через бины Spring AI `OllamaChatProperties`/
   `OllamaConnectionProperties`/`OllamaEmbeddingProperties`, а не через `@Value` (`§3.3`).
5. **Логирование Decision-слоя — `DEBUG`, не `INFO`.** `DecisionService.choose/score/noul`
   понижены до `DEBUG` (ARCHITECTURE §24: GLiNER2.5-Decide — `DEBUG`; инференс ×2 на реплику).
   `TopicRouter` оставил `INFO` на продуктовое решение, вероятности — `DEBUG`; `GuardrailService`
   DENY→`INFO`, ALLOW/низкая уверенность→`DEBUG`.
6. **Архитектурные правила ArchUnit усилены** (`FX-04`): `core↛storage`, `ui↛decision`,
   `services↛core`, границы `storage`; исправлен `noNewExecutors`/`noSystemOutOrErr` (правило
   `classes().should(condition)` вместо слепого `noClasses().should(...)`); добавлены канареечные
   тесты. `ExecutorConfig`: `Executors.newSingleThreadScheduledExecutor`→`ThreadPoolTaskScheduler`,
   добавлен явный `@PreDestroy` (`§3.4`).
7. **Мёртвый код удалён, задел сохранён.** Удалены заменённые 03-07 заглушки 03-05
   (`ChatView.setTopic`/`offerTopicSelection`/`onTopicSelectionRequest`, `TopicOption.fromChoice`,
   i18n `topic.assigned`/`topic.selection.pending`/`topic.selection.unavailable`).
   `spring-ai-starter-tool-search-advisor` и `ToolSearchToolCallingAdvisor`/`ToolCallingAdvisor`/
   `ToolExecutionEligibilityChecker` **не тронуты** — это задел фазы 19 (`docs/INDEX.md`), не мёртвый код.
8. **`ChatController` разделён на UI-кооператоры** (`ChatCommandHandler`, `ChatStreamCoordinator`,
   `TopicPresenter`, `SessionLifecycleCoordinator`); контроллер — связка (154 строки), без пустых
   `catch`. Добавлены тесты команд (`/topic`, `/topics`, `/new`), которых не было после 03-08.
**Альтернативы:** оставить `TopicRouter` в `core` с прямой зависимостью на `storage` —
нарушение `§1`; ввести интерфейс-порт для `DecisionService` — альтернативных реализаций нет;
нормировать `D-CORE-STORAGE-ISOLATION` отдельным `D-*` — решение уже выводится из `§1`,
дублировать не стали; `RemembrancerProperties`→record, `@Builder`, профили cloud/hybrid —
вынесены за рамки fixup. Отклонены/отложены.
**Проверка:** `./gradlew build` — SUCCESS; **219 тестов**, 0 провалов (9 пропущены: IT на
реальной `model.onnx`). ArchUnit: `ui↛decision` и `core↛storage` — пусто. `ChatController` — 154 строки.

## refocus/03 — удаление GLiNER2.5-Decide: guardrails на правилах + LLM-судье, confidence на судье

**Дата:** 2026-10-30
**Тип:** architectural
**Причина:** аудит фазы 03 (запись `fixup/03`) доказал, что GLiNER2.5-Decide не окупается:
1099 строк основного кода + 224 строки конфигурации + 1259 строк тестов, 872 МБ весов
(`model_fp16.onnx_data`) и ~2.7 ГБ RSS, английские обучающие данные при `locale=ru`
по умолчанию, жёсткий лимит 512 токенов с обрезкой **конца** состояния (тихая деградация:
маркеры целы, классифицируемый текст урезан, проверка `markers == labels` этого не ловит).
Модель закрывала 3 из 10 точек `D-DECISION-SCOPE`, причём только greeting-router
действительно нуждается в классификаторе — и его дешевле и точнее решить эмбеддингами
(`nomic-embed-text` уже в стеке, `topics.embedding` спроектирован).

**Что изменено (код):**
1. **Удалено полностью:** пакет `decision/` (9 классов), `config/DecisionModelConfig`,
   `DecisionModelInitializer`, `DecisionTokenizerConfig`, `DecisionTokenizerInitializer`,
   `services/GuardrailService`, 8 тестов `decision/*`, `GuardrailServiceTest`,
   `resources/models/decision/README.md`, `test/resources/decision/`.
   Зависимости `ai.djl.huggingface:tokenizers`, задача `downloadDecisionModel`,
   свойства `remembrancer.test.decision-*`. `onnxruntime` сохранён — он нужен NLI (Phase 7).
2. **Input guardrails — Spring AI advisors внутри цепочки** (`D-GUARDRAILS-IN-CHAIN`):
   `llm/RulesGuardAdvisor` (`HIGHEST_PRECEDENCE + 100`; пусто / `max-length` / `denylist`) и
   `llm/LlmJudgeGuardAdvisor` (`+150`; LLM-судья). Оба снаружи `MessageChatMemoryAdvisor`
   (`+200`). Реализованы `CallAdvisor`/`StreamAdvisor` **напрямую** — `BaseAdvisor` не умеет
   прерывать цепочку и оборачивает ошибки стрима в `IllegalStateException`. Отказ —
   `GuardrailDeniedException(Reason.RULE|JUDGE)` без `chain.next*()`; синтетический ответ
   (как в `SafeGuardAdvisor`) отклонён: он сохранился бы как реплика ассистента.
3. **Confidence gating — пост-обработка LLM-судьёй:** `services/ConfidenceService`
   (`isLowConfidence(вопрос, ответ)`) + `llm/JudgeService` (единая точка вызова судьи,
   `JudgeVerdict`/`ConfidenceVerdict`). Порог — `remembrancer.confidence.threshold`.
4. **Устранён дефект P0** из аудита: три последовательные задачи на однопоточном
   `chatExecutor` (route → guardrail → stream) больше не нужны. `ChatController.send()`
   отправляет две задачи (тема, стрим); guardrail работает в цепочке `ChatClient`.
   Ушли гонка с подпиской, NPE на первом сообщении и ~770 мс задержки до генерации.
5. **`TopicRouter` упрощён:** возвращает `KeepExisting` либо `NeedsSelection(все активные темы)`;
   `AutoAssign`, `TopicChoice.probability`, пороги 0.7/0.4 удалены. Авто-выбор вернётся
   в Phase 4 на эмбеддингах (`phases/phase-04-embedding-router`).
6. **`PromptLoader`** — чтение `workspace/prompts/<task>.md` с фолбэком в код (D-A3);
   добавлены шаблоны `prompts-templates/guard.md` и `confidence.md`.
7. **`judgeChatClient`** — третий `ChatClient`-бин (`qwen2.5:7b-instruct`, temperature 0.0),
   без advisors и без памяти: иначе вызов судьи рекурсивно проходил бы через свои guardrails.
8. **Мёртвый код удалён:** `ChatView.requestTopicHeaderRefresh()` (пустая заглушка),
   `ChatView.appendAssistant(String)` (ноль вызовов, javadoc врал про «Phase 2»).
9. **ArchUnit:** правило `ui↛decision` удалено (пакета нет), `decision` убран из списка
   пакетов в правиле `storage`.

**Что изменено (cleanup, отдельные шаги фазы):**
`ObjectMapper` инжектится (новый `config/JacksonConfig` — у JavaFX-приложения нет
`spring-boot-starter-web`, поэтому Boot его не регистрирует); `storage/HikariPoolFactory`
убирает дубль настройки пулов; `RetrievalService`/`RawPersistService` — INFO→DEBUG;
неиспользуемая зависимость `spring-ai-starter-tool-search-advisor` убрана (вернуть в Phase 19);
`RemembrancerProperties` → `record` с `@DefaultValue` на примитивах.

**Альтернативы:** оставить GLiNER только для greeting-router — 872 МБ и английская модель
ради одной точки при наличии эмбеддингов; заменить на NLI-модель — она про entailment, а не
про классификацию по меткам; переводить вход на английский — двойная ошибка и потеря
дешевизны; Python-sidecar — ломает «всё в JVM» и jpackage.

**Проверка:** `./gradlew build` — SUCCESS; **164 теста**, 0 провалов, 0 пропущенных.
Новые тесты: `RulesGuardAdvisorTest` (7), `LlmJudgeGuardAdvisorTest` (7),
`ConfidenceServiceTest` (5), `ChatStreamCoordinatorTest` (6, регрессия P0),
переписаны `TopicRouterTest` (7) и `TopicPresenterTest` (4).

## cleanup/03 — INFO→DEBUG в `SummaryService.recentSummaries` / `findDetail`

**Дата:** 2026-10-30
**Тип:** additional-file (доработка шага 03-03 cleanup вне его исходного объёма)

**Причина:** обнаружено при планировании шага `04-01`. `recentSummaries` вызывается на каждое
обновление списка саммари в UI, `findDetail` — на каждый клик по элементу. Оба — рутинное чтение,
которое по `docs/ENGINEERING.md` §3.6 и ARCHITECTURE §24 должно писаться в `DEBUG`; правило уже
применялось в этом же шаге к `RetrievalService` и `RawPersistService`.

**Что изменено:**
1. `services/SummaryService.recentSummaries`: `log.info` → `log.debug`.
2. `services/SummaryService.findDetail`: `log.info` → `log.debug`.
3. Мутации (`persistSessionSummary`) логируются на `ERROR` (сбой) — не тронуты; `log.info`
   для `deleteSummary`/`reassignSummary` появится вместе с методами в `04-01`.
4. `phases/phase-03-cleanup/step-03-log-levels.md` — раздел «Что уже сделано» и критерий
   завершения дополнены этими двумя местами.

**Альтернативы:** отложить до отдельного шага — пришлось бы заводить шаг ради двух строк и
оставлять в `SummaryService` несогласованность с уже принятым правилом; понижать весь класс до
`ERROR`-only — потеря значимых событий мутаций.

**Проверка:** `./gradlew build` — SUCCESS, 164 теста, 0 провалов.
`grep -n "log.info" src/main/java/kavalex/remembrancer/services/SummaryService.java` — пусто
(все чтения на `DEBUG`).

## 04/00 — read-pool через второй `JdbcTemplate` и metadata-колонки в `vec_embeddings`

**Дата:** 2026-11-02
**Тип:** architectural

**Причина:** два блокера перед векторным поиском.
1. `readDataSource` (4 соединения) использовался только `PoolHealthCheck` — все `Jdbc*Repository`
   инжектили безымянный `JdbcTemplate`, то есть `@Primary` writer-pool с `maximumPoolSize=1`.
   Поиск и список сессий вставали бы в очередь за записью (D-CONCURRENCY, NFR-PF-04).
2. `vec_embeddings` объявляла `+scope`/`+entity_id` — это **auxiliary**-колонки, а они не могут
   участвовать в `WHERE` KNN-запроса (проверено документацией sqlite-vec и тестом
   `Vec0QuerySyntaxIT.auxiliaryColumnInKnnWhereFails`). Фильтр по области был невозможен.

**Что изменено:**
1. `storage/JdbcTemplateConfig` объявляет **оба** шаблона: `@Bean @Primary jdbcTemplate` на
   `writerDataSource` и `@Bean("readJdbcTemplate")` на `readDataSource`. Оба обязательны:
   `JdbcTemplateConfiguration` в Boot помечен `@ConditionalOnMissingBean(JdbcOperations.class)`,
   поэтому добавление одного второго бина отключило бы авто-конфигурируемый writer-шаблон.
2. Правило выбора пула: запись и любое чтение внутри транзакции/`ConcurrencyGuard` → writer;
   самостоятельное чтение → `readJdbcTemplate`. `JdbcTransactionManager` остаётся на `@Primary`.
   Переведены `JdbcSummaryRepository` (`findById`, `findRecent`, `findByTopic`, `findBySession`,
   `countByLevels`, `findWithoutEmbedding`, `searchIds`), `JdbcTopicRepository` (`findActive`,
   `findById`, `findEmbedding`), `JdbcMessageRepository.findBySessionId`,
   `JdbcSessionRepository.findById`/`findRecent`/`findByTopic`/`countAll`.
3. Миграция `V2__vec_embeddings_scope_metadata.sql`: таблица пересобрана (у `vec0` нет `ALTER`,
   D-VEC0-ALTER-DESTRUCTIVE) — `scope TEXT, entity_id TEXT` стали **metadata**-колонками,
   `+model`/`+updated_at` остались auxiliary. Векторы переносятся `INSERT ... SELECT`, без
   пересчёта — окна нарушения I-16 нет.
4. `storage/Vec0QuerySyntaxIT` (7 тестов) фиксирует поведение: фильтр по `scope` в KNN работает,
   по `+model` — падает, `UNIQUE` не поддерживается (логический ключ обеспечивает `upsert`),
   `DROP TABLE` убирает shadow-таблицы.

**Альтернативы:** пере-выборка кандидатов без фильтра и отсев в Java — не гарантирует `limit`
при доминировании другой области; `scope` как `partition key` — избыточно для одной области
(саммари) и дороже при редких областях.

**Проверка:** `./gradlew build` — SUCCESS; `Vec0QuerySyntaxIT` 7/7, в т.ч.
`twoJdbcTemplatesBoundToDifferentPools` (WriterPool/ReadPool).

## 04/01–04/06 — операции с саммари, индекс, RRF-поиск, переиндексация

**Дата:** 2026-11-02
**Тип:** deferred

**Причина:** уточнения по ходу реализации шагов 04-01…04-06.

**Что изменено:**
1. `04-01`: удаление и перепривязка саммари выполняются одной транзакцией под
   `ConcurrencyGuard.withWriteLock`; эмбеддинг удаляется через `EmbeddingService` (единственная
   точка записи индекса), а не через прямой `EmbeddingRepository` в `SummaryService`.
2. `04-02`: регенерация читает транскрипт **только** из `messages` (`MessageRepository`).
   `SessionArchiveService` умеет только писать ZIP — метода чтения нет, `messages` не удаляются
   (ARCHITECTURE §17). Упоминание ZIP-фолбэка из плана убрано как несуществующая возможность.
3. `04-02`/`04-03`: `pending_operations` в коде отсутствует (таблица есть в `V1__init.sql`,
   логики нет) — отложено до Phase 6 (FR-S-08); шаги на неё больше не ссылаются.
4. `04-04`: эмбеддинг считается **вне** транзакции и лока, затем пишется короткой транзакцией
   (`EmbeddingService.storeSummaryEmbedding`) — LLM-вызов не держит writer-лок.
   `EmbeddingBackfillRunner` в `config/` — тонкий делегат без SQL и логики (ENGINEERING §1).
5. `04-05`: `/search` покрывает только саммари; знания и артефакты — Phase 5, приоритет I-19
   заложен в сортировку заранее. Неиспользуемая зависимость `SummaryService` из `SearchService`
   удалена.
6. `04-06`: сборка FTS5 вынесена в порт `SummaryRepository.rebuildSearchIndex()` — SQL остаётся
   в `storage`, `ReindexService` его не знает.
7. `docs/INDEX.md` — шаг `04-00` добавлен в таблицу фазы, статус фазы 4 → завершена (7/7).

**Альтернативы:** держать модель внутри транзакции — writer-лок на время LLM-вызова; отдавать
`ReindexService` сырой SQL — протечка `storage` в `services` (ENGINEERING §1).

**Проверка:** `./gradlew build` — SUCCESS, **268 тестов, 0 провалов, 0 пропущенных**.
`grep -rn "summaries_fts" src/main/java/kavalex/remembrancer/` — только `storage`
(порт + JDBC-реализация).

## fixup/04 — аудит фазы 04: порядок бэкфилла, кнопки саммари, идемпотентность `createSummary`, клик по теме

**Дата:** 2026-11-02
**Тип:** architectural

**Причина:** валидация реализации фазы 04 выявила восемь недочётов. Классификация: 4 ошибки,
1 ложное срабатывание, 3 задела. Ошибки исправлены; заделы зафиксированы как решения, а не как
долг.

**Что изменено:**

1. **Порядок запуска диагностики индекса.** `EmbeddingBackfillRunner` переведён с
   `ApplicationRunner` на `@EventListener(ApplicationReadyEvent)` — как `storage/PoolHealthCheck`.
   Вариант `@DependsOn("startupInitializer")` отвергнут: `@DependsOn` управляет порядком **создания
   бинов**, а `SpringApplication.callRunners` сортирует уже созданные раннеры через
   `OrderComparator` (Boot 4.1.1: `callRunners` → `getOrderComparator` → `sorted()`), и лишь затем
   публикуется `ApplicationReadyEvent`. Эмпирическое подтверждение дефекта — в
   `build/test-results/test/…SummarySearchIT.xml`: ERROR раннера (`16:47:58.668`) предшествует
   `FlywayRunner` `Schema version: 2` (`16:47:58.671`); на чистом workspace это
   `SQLITE_ERROR: no such table: summaries`. Асинхронный вариант на `preFlightExecutor` с
   индикатором в splash отклонён по объёму (≈70–90 строк, риск однопоточного `preFlightExecutor`)
   и отложен в Phase 6.
2. **Кнопки саммари в `SessionListView`.** У `summaryList` не было `selection`-listener'а, поэтому
   `updateButtons()` не вызывался после выбора саммари и «Перегенерировать»/«Удалить» оставались
   disabled. Добавлен listener (эталон — `ui/SummaryView`); `onRegenerate`/`onDelete` теперь
   захватывают `SummaryRef` и `SessionRef` на FX-потоке до передачи задачи в executor и
   перезагружают список по захваченной сессии, а не по текущей селекции. Добавлен
   `SessionListViewTest`.
3. **Идемпотентность `createSummary` (I-27 против WF-8 шаг 4).** I-27 требует не создавать
   дубликатов, WF-8 шаг 4 — «Добавить → новые саммари рядом со старыми»; D-E11 говорит «саммари
   есть → пропустить». Проверка «есть ли хоть одно саммари» отняла бы у пользователя возможность
   получить новую версию, поэтому ключ идемпотентности — **содержимое**: `content_hash`. Добавлен
   `SummaryRepository.findBySessionAndHash(sessionId, contentHash)` (с `superseded_by IS NULL`:
   возвращать заменённую ревизию нельзя); `ArchiveProcessingService.createSummary` считает хеш тем
   же `SummaryService.sha256Hex(renderMarkdown(content))`, что использует `persistSessionSummary`,
   и при совпадении возвращает существующий id. Формулировка I-27 уточнена.
4. **Клик по теме.** `TopicTreeView` не имел обработчика выбора, хотя `docs/ROADMAP.md` §7 и
   критерий фазы 4 требуют «клик на теме — список саммари». `TreeView<String>` →
   `TreeView<TopicNode>` (`record TopicNode(String topicId, String label)`; наследовать record
   нельзя), первый узел «Все темы» с `topicId = null`, `Consumer<String> topicSelectedHandler`.
   Связывание — в `MainWindow` (`topicTreeView.setTopicSelectedHandler(summaryView::showTopic)`),
   чтобы `services` не узнал о `ui`. Для списка добавлен отдельный запрос
   `findRecentByTopic` (`level='L1' AND superseded_by IS NULL`): `findByTopic` обслуживает поиск и
   должен видеть все уровни и ревизии.
5. **Мёртвый код.** Удалены `EmbeddingRepository.indexedEntityIds` (0 вызовов в main),
   `ReindexService.ReindexReport.total()`, ключи i18n `summary.delete.done`/`summary.reassign.done`,
   `SessionListService.byTopic` + `SessionRepository.findByTopic` (UI-точки входа для списка
   сессий по теме нет; фильтрация саммари по теме реализована в п. 4). `SessionRepositoryIT`
   переименовал проверку read-pool в `readPoolSeesRowsWrittenByWriterPool` (через `findRecent`).
6. **Константы и форматтеры.** `EmbeddingService.SUMMARY_SCOPE` — единая константа (было три
   литерала `"summary"` и две локальные константы в других сервисах). Новый
   `ui/UiFormats.formatDateTime(Instant)` + статический `DateTimeFormatter` вместо пересоздания
   форматтера при каждом вызове в трёх местах.

**Отвергнутые варианты (задел, не дефект):**
- N+1 `findById` в `SearchService.rank()` (≤100 чтений read-pool на `/search`) — укладывается в
  NFR-PF-04 (< 150 мс на 5000 саммари); batch `findByIds` — только по результатам профилирования.
- `SearchHit.marker()` в сервисном record — чистая функция от `kind`, знание о представлении не
  протекает.
- Тонкий делегат в `config/` — логика остаётся в `EmbeddingIndexService` (ENGINEERING §2).
- Эмбеддинг вне транзакции и вне write-lock — иначе бэкфилл занял бы единственный writer-коннект
  (D-CONCURRENCY).
- Ложное срабатывание снято: `onRegenerate`/`onDelete` читали селекцию внутри
  `Platform.runLater`, то есть в FX-потоке — нарушения §3.5 не было.

**Проверка:** `./gradlew build` — SUCCESS, **268 тестов, 0 провалов, 0 пропущенных**.
`grep "+scope" docs/ROADMAP.md docs/REQUIREMENTS.md` — пусто.

## plan/05 — правки спек фазы 05 по итогам валидации

**Дата:** 2026-11-02
**Тип:** architectural

**Причина:** Валидация 9 спек `phases/phase-05/` выявила 16 замечаний; три требовали
архитектурного решения (слияние каналов поиска, судьба `ProfileRepository.update*`,
проверка знаний в `StartupChecker`), остальные — фактические ошибки в спеках.

**Что изменено:**

1. **`score` в `SearchHit` — всегда fused RRF-ранг для всех видов.** Cosine (и BM25) остаются
   внутри своих каналов и дают только порядок. Причина: RRF-вклад лежит в `[1/101, 2/61]`
   (`≈ 0.0099…0.0328`), cosine — в `[0.5, 0.9]`; если класть cosine в `score` напрямую, знание
   или артефакт оказывались бы выше любого саммари всегда, и приоритет I-19 (равный score →
   knowledge > summary > artifact) стал бы недостижим. Отвергнуты: группировка по видам
   (приоритет вида вытесняет релевантность, противоречит WF-9 §3), min-max нормировка
   (нестабильна между запросами), взвешенная сумма `w₁·rrf + w₂·cosine` (нужна эмпирическая
   калибровка, eval-harness поиска нет). Синхронизировано: `phases/phase-04/step-05-search.md`
   (§2 п. 3, §5), `docs/WORKFLOWS.md` WF-9 §2-3, `phases/phase-05/step-02` п. 6, `step-08` п. 7.
   Побочный выигрыш: пакетная загрузка `findByIds(...)` по видам вместо N+1 `findById`.

2. **`ProfileRepository.updateProfile`/`updateSoul` — не мёртвый код.** Объявлены в `05-05`,
   используются в `05-09` (`ProfileService.updateProfile/updateSoul`). Одна фаза — один контракт,
   переписывать интерфейс дважды незачем. В `05-05` добавлена javadoc-пометка.

3. **Проверка знаний в `StartupChecker` — удалена из плана.** Pre-flight (I-24, WF-1) проверяет
   ресурсы (workspace, SQLite, vec0, LLM, модель, диск), а не содержимое БД;
   `D-ERROR-NOT-WARN` разрешает WARN только для ресурсов и устаревших знаний;
   `KnowledgeInitializer.initializeIfEmpty()` уже выполняется в `StartupInitializer` до показа
   окна; кейс «пользователь удалил всё» закрывается `/knowledge refresh all`. Цена была бы —
   7-я строка прогресса в `SplashScreen` (`TOTAL_CHECKS = 6`) плюс ключ в трёх бандлах.

4. **`EditService` — роутер, а не писатель.** Правка сущности уходит в сервис-владелец:
   `ProfileService.updateSoul/updateProfile`, `ArtifactService.updateContent`,
   `KnowledgeService.updateContent`, `SummaryService.applyEdit`. `EditService` валидирует
   (`EditorValidator`), проверяет `isEditingBlocked()` и маршрутизирует; транзакция,
   `withWriteLock` и пересчёт эмбеддинга остаются у владельца. Иначе инвариант знания
   (I-17) нарушался бы вторым путём мимо `KnowledgeService`.

5. **`@Tool` не возвращает `Optional`.** `readArtifact` → `ArtifactDetail` (`null` при отсутствии),
   `readKnowledge` → `KnowledgeDetail` (`null`), `getProfile` → `String` (`null`) — как
   существующий `readSummary`. Spring AI сериализует результат инструмента в JSON, и обёртка
   даёт схему `{present, value}`, которую модель трактует непредсказуемо. `Optional` остаётся
   во внутренних API сервисов/репозиториев.

6. **`GitCommitReader` смотрит в каталог запуска.** `System.getProperty("user.dir")`, а не
   `workspaceRoot`: `~/.remembrancer` не является git-репозиторием, и `commit_hash` был бы
   `NULL` всегда, даже при работе из git-клона (FR-K-12 не выполнялся бы никогда).
   Тестовый шов — `GitCommitReader(Path projectDir)`.

7. **Парсер интервалов — ровно `1y|6m|3m|1m|1w`.** Суффиксы `y`(365д), `m`(30д), `w`(7д);
   `h`/`d` не поддерживаются, неизвестный суффикс → `IllegalArgumentException` (D-FAIL-FAST).
   Иначе `defaultReviewInterval` («3m») и `/knowledge postpone` жили бы по разным контрактам.

8. **Мелкие исправления:** `@MockBean` → `@TestConfiguration` + `@Bean @Primary` (в Spring Boot 4
   `@MockBean` не существует); `PromptInitializer` — в `storage/`, не в `config/`;
   `initializeIfEmpty()` пишет через `knowledgeRepository.insert(...)` (без вложенного
   `withWriteLock`); `/knowledge refresh all` трогает только `source='template'`
   (иначе затирались бы правки пользователя); `/knowledge add` создаёт запись с `content=""`
   (не суррогат `"(пусто)"`); `EntityIds` javadoc ссылается на `DATA_MODEL`, а не на
   `SummaryService.generateSummaryId`; убраны незакрытые развилки (`WorkspaceLayout`,
   `ArtifactUiService`) и ссылки на правку `docs/INDEX.md` (её делает ralph-цикл).

**Альтернативы:** см. п. 1 (четыре варианта слияния), п. 3 (оставить WARN-проверку в
`StartupChecker`), п. 4 (писать из `EditService` напрямую в репозитории).

**Проверка:** `./gradlew build` — SUCCESS (268 тестов, 0 провалов); `grep` по `phases/phase-05/`
на `MockBean`, `(пусто)`, `ProofInitializer`, `ArtifactUiService`, `WorkspaceLayout`,
`Optional<…> read` — только пояснительные упоминания; изменения только в
`phases/phase-05/*.md`, `phases/phase-04/step-05-search.md`, `docs/WORKFLOWS.md`.

## fixup/05 — правки спек фазы 05: знание-каркас, `refresh all`, расположение `KnowledgeCategory`

**Дата:** 2026-11-04
**Тип:** architectural

**Причина:** Повторная валидация 9 спек `phases/phase-05/` перед стартом реализации выявила
четыре дефекта, которые невозможно разрешить внутри шага — они рвут контракт между шагами:

1. `05-03` требовал непустой `content` при `create` и проверял это тестом, а `05-06`
   (`/knowledge add`) создаёт запись именно с `content=""` — легальное состояние
   «создано, не заполнено» по WF-17 (создание сразу открывает редактор). Шаги взаимно
   невыполнимы.
2. Прямое следствие: `indexText = displayName + "\n\n" + content` при пустом `content`
   даёт `"Имя\n\n"`, а `String.isBlank()` игнорирует whitespace — `EmbeddingService.embed`
   бросал бы `IllegalArgumentException`. Это ломало бы `/knowledge add` (падение в транзакции),
   `backfillKnowledge()` и `EmbeddingBackfillRunner` при каждом старте (каркас вечно попадал бы
   в `findWithoutEmbedding`), а I-17 становился бы невыполнимым для части строк.
3. `/knowledge refresh all` требовал перебрать знания с `source='template'`, но порт
   `KnowledgeRepository` из `05-03` такого чтения не объявлял — шаг `05-06` был нереализуем
   без самовольного расширения порта.
4. `KnowledgeCategory` был объявлен в `storage/`, хотя нужен `ui/` (парсинг `<category>`
   в `KnowledgeCommandHandler`, отрисовка в `KnowledgeListView`) и `core/` (`listKnowledge`).
   ArchUnit запрещает `ui → storage` и `core → storage`, а `storage → services` запрещён
   симметрично — значит enum в `storage/` не может быть использован никем, кроме самого
   `storage/`.

**Что изменено:**

1. **Каркас знания индексируется по имени.** `indexText(row)` стал content-aware:
   `content.isBlank() ? displayName : displayName + "\n\n" + content` (`05-08`).
   Каждая строка знания получает ровно один вектор, I-17 выполняется буквально,
   `verifyKnowledge()` не требует спецслучая, `findWithoutEmbedding()` — фильтра
   `TRIM(content) <> ''`, бэкфилл не падает. Сниппет в канале знаний при пустом `content`
   падает обратно на `displayName` (иначе `/search` печатал бы `📚 <дата> — ` и ничего).
   `05-03`: из валидации `create` убрано требование непустого `content`; непустой
   требуется только в `updateContent`.
   Отвергнуто: (а) не индексировать каркас до первой правки — постоянное расхождение
   `countAll()` vs `countByScope('knowledge')` (WARN при каждом старте), `TRIM`-костыль,
   задокументированное исключение из универсально сформулированного инварианта;
   (б) запретить пустой `content` и ввести состояние `draft` — противоречит WF-17 и `05-06`;
   (в) разрешить `EmbeddingService.embed` пустой текст — скрыло бы реальные ошибки саммари.

2. **`refresh all` получил путь чтения.** В порт `KnowledgeRepository` добавлены
   `findBySource(String)` (нужен `/knowledge refresh all`) и `findByIds(List<String>)`
   (нужен каналу знаний в `SearchService`, объявлен один раз, чтобы не менять порт дважды).
   В `KnowledgeInitializer` (`05-04`) вынесены `readTemplate(KnowledgeCategory)` и
   `refreshTemplates()`; `refreshSelf()` стал частным случаем. `05-06`: `refresh all` →
   `refreshTemplates()`, `refresh <id>` для `source='template'` перечитывает шаблон без сети,
   для остальных — `knowledge.refresh.deferred`.

3. **Семантика `refresh` в Phase 5 — без сети.** FR-K-15 в SSOT описан как пакетное
   обновление знаний «с `sources`», что требует HTTP. До Phase 11 единственный доступный
   источник — локальные шаблоны, поэтому `refresh all` перечитывает их. Phase 11 (`11-02`,
   `UrlFetchService` + jsoup + `MediaFetcher`, D-SSRF-SPRING-AI, I-30) расширит команду
   обходом `sources`. Это промежуточная реализация требования, а не его отмена.

4. **`KnowledgeCategory` → `services/`, `KnowledgeRow.category` → `String`.** Enum нужен
   `ui` и `core`, а `storage` не может зависеть от `services` — значит в строке БД категория
   хранится как db-значение строкой, конвертация `String ↔ KnowledgeCategory` только в
   `KnowledgeService`. Это ровно тот приём, что уже применён в `SummaryRow` (`level`,
   `status`, `contentHash` — строки) и в `services/CheckCategory`/`CheckStatus`, которые
   потребляет `ui/DiagnosticScreen`. Следствия: `findByCategory(String)`,
   `KnowledgeRow.created(String category, ...)`.

5. **Вторичные правки в тех же спеках:**
   - `slugFor` ловит `IllegalArgumentException` от `TopicIds.kebab` (имена без латиницы после
     транслитерации — эмодзи, пунктуация) и перебрасывает ошибку с упоминанием `displayName`;
   - при коллизии база обрезается до `50 - suffix.length()` со снятием хвостового `-`, иначе
     слаг превышал бы лимит DATA_MODEL §3.6 (≤ 50);
   - `SessionEndService.STEP_ARCHIVE`/`STEP_SUMMARIZE` расширяются до `public static final`,
     добавляется `STEP_PERSIST` — `EditService.isEditingBlocked()` не должен дублировать
     литералы `archive`/`summarize`/`persist`;
   - в `05-06` добавляется `I18nBundleParityTest` (одинаковый набор ключей в трёх бандлах):
     `I18n.get` молча возвращает `"!key!"`, поэтому пропущенный перевод не ломает тесты.

**Альтернативы:** см. п. 1 (три отклонённых варианта индексации каркаса). Для п. 2
рассматривалось чтение всех знаний с фильтрацией в памяти (`findAll` уже есть) — отвергнуто:
`refresh all` не должен тянуть пользовательские знания и их содержимое ради отбора
шаблонных. Для п. 4 рассматривалось оставить enum в `storage/` и передавать в `ui`/`core`
строку — отвергнуто: типобезопасность категории терялась бы на границе, а `fromDb` пришлось
бы вызывать в каждом потребителе.

**Проверка:** правки только в `phases/phase-05/step-03`, `step-04`, `step-05`, `step-06`,
`step-08` и в этом файле; `grep -rn "storage/KnowledgeCategory" phases/` — пусто;
`grep -n "from.notReady\|refresh.deferred" phases/phase-05/` — только осмысленные упоминания
(заглушка `from` до `05-07`, отложенный HTTP до Phase 11). Код не менялся:
`git status --short` показывает только markdown-файлы.

## 05/08 — эмбеддинг знания считается вне writer-лока, каркас индексируется по имени

**Дата:** 2026-11-05
**Тип:** deviated

**Причина:** индексация знаний в `vec_embeddings` (`scope='knowledge'`) должна выполняться в той
же транзакции, что и запись сущности (I-17), но вызов модели Ollama — это HTTP на сотни
миллисекунд, а writer-pool содержит **одно** соединение (D-CONCURRENCY). Расчёт вектора внутри
`withWriteLock` остановил бы все записи приложения. Отдельно: `/knowledge add` создаёт
каркас с `content = ""` (легальное состояние, WF-17), а `EmbeddingService.embed` бросает
`IllegalArgumentException` на `isBlank()`-тексте.

**Что изменено:**
1. `KnowledgeService` (для `create`, `promoteFromArtifact`, `updateContent`) и
   `KnowledgeInitializer` (для `initializeIfEmpty`, `refreshTemplate`, `refresh`) считают
   `embeddingService.embed(KnowledgeService.indexText(row))` **до** `concurrencyGuard.withWriteLock`,
   а внутри транзакции вызывают только `embeddingService.storeKnowledgeEmbedding(...)`.
   Смысл I-17 сохранён: знание и его вектор фиксируются атомарно; подготовка вектора —
   идемпотентная операция вне транзакции.
2. `KnowledgeService.indexText(KnowledgeRow)` возвращает `displayName`, если `content` пуст,
   иначе `displayName + "\n\n" + content`. Каркас получает ровно один вектор, `verifyKnowledge()`
   не требует спецслучая, `findWithoutEmbedding()` не нуждается в `TRIM(content) <> ''`,
   `EmbeddingBackfillRunner` и `/reindex` не падают на каркасах.
3. `KnowledgeService.delete(...)` появляется в этом шаге: удаление знания и его вектора —
   одна транзакция под локом, иначе I-17 нарушается при удалении.
4. `SearchService` добавляет канал знаний: порядок внутри вида задаёт cosine (D-D5), в итоговый
   score идёт тот же RRF-вклад `1/(RRF_K + rank + 1)`, что и у саммари (иначе шкалы
   несопоставимы и I-19 недостижим). Заголовок — `displayName`, сниппет — `SummarySnippets`,
   с откатом на `displayName` для каркаса.
5. `ReindexReport` расширен третьим счётчиком `knowledgeBackfilled`; `/reindex` сообщает три
   числа, `EmbeddingBackfillRunner` получил третью независимую стадию диагностики.

**Альтернативы:**
- (а) держать `embed(...)` внутри транзакции буквально — writer-лок на время HTTP-вызова,
  все записи приложения (включая автосохранение диалога) ждут ответа Ollama;
- (б) не индексировать каркас до первой правки — постоянное расхождение
  `countAll()` vs `countByScope('knowledge')` (WARN на каждом старте), фильтр `TRIM` в
  `findWithoutEmbedding()` и нефальсифицируемый I-17 для части строк;
- (в) запретить пустой `content` при `create` — противоречит WF-17 (`add` сразу открывает
  редактор) и шагу `05-06`.

**Проверка:** `./gradlew build` — SUCCESS, **488 тестов, 0 провалов**.
`grep -n "knowledgeBackfilled" src/main/java/kavalex/remembrancer/services/ReindexService.java`
— поле отчёта присутствует. `grep -rn "vec_embeddings" src/main/java/.../services/ src/main/java/.../ui/`
— только javadoc, SQL отсутствует. `KnowledgeServiceTest.create_embedsBeforeTakingWriteLock`
фиксирует порядок `embed` → `withWriteLock` через Mockito `InOrder`;
`KnowledgeVectorIT` подтверждает «одна строка `vec_embeddings` на знание» на реальном SQLite.

## 05/09 — UI-редактор: `EditingGuard`, отложенная история L3, FR-M-04

**Дата:** 2026-11-05
**Тип:** deviated (уточнение архитектуры шага)

**Причина.** Спецификация 05-09 требует, чтобы `EditService` был маршрутизатором без
обращений к `storage`, и одновременно проверял `processingRepository.getStep()`. Прямое
использование репозитория нарушало бы и критерий шага (`grep Repository` в
`EditService.java` должен быть пустым), и замысел «один маршрут — владеющий сервис».
Кроме того, у UI-правки L3-саммари нет `run_id`, поэтому писать `reflection_runs.l3_history`
из редактора нельзя.

**Что изменено.**
1. Знание о таблице `processing` вынесено в `services/EditingGuard` (`isBlocked()`).
   `EditService.isEditingBlocked()` делегирует ему; в самом `EditService` нет ни импортов
   `storage`, ни `JdbcTemplate`, ни упоминаний репозиториев.
2. `SessionEndService.STEP_ARCHIVE` / `STEP_SUMMARIZE` расширены до `public static final`,
   добавлен `STEP_PERSIST` — один источник истины для значений из I-23 (было продублировано
   в спеке).
3. L3-правка повышает `revision` и пересчитывает `content_hash`
   (`SummaryRepository.updateContentAndRevision`); запись истории `l3_history` отложена
   до Phase 8 (шаг 08-04, D-L3-HISTORY-LOCATION) — в `EditService` и `SummaryService`
   нет обращений к `l3_history`.
4. Эмбеддинг артефакта при правке пересчитывается по тому же принципу, что и у знания
   (05-08): `embed(...)` до writer-лока, запись строки и вектора — в одной транзакции.
5. `SummaryService.applyEdit` **пересчитывает** эмбеддинг для L1/L2 (см. запись `05-auditfix/02`):
   `embed(...)` до writer-лока, запись строки и вектора — в одной транзакции. Для L3 вектор
   не пересчитывается — L3 не входит в индекс (`EmbeddingIndexService.INDEXED_LEVELS = L1, L2`).
6. FR-M-04 закрыт кнопкой «В редактор» в `SummaryView`, которая вызывает
   `EditCoordinator.open(SUMMARY, id)` — отдельного пути записи у саммари нет.

**Альтернативы:**
- (а) оставить `ProcessingRepository` в `EditService` и ослабить критерий шага — размывает
  границу «маршрутизатор не знает storage» и ломает грепы приёмки;
- (б) дублировать литералы `archive`/`summarize`/`persist` в `EditService` — два источника
  истины для I-23;
- (в) писать `l3_history` с искусственным `run_id` — загрязняет `reflection_runs`
  несуществующими запусками.

**Проверка:** `./gradlew build` — SUCCESS, **550 тестов, 0 провалов**.
`grep -n "Repository\|JdbcTemplate" src/main/java/kavalex/remembrancer/services/EditService.java`
— пусто; `grep -n "l3_history" …/services/EditService.java` — пусто;
`grep -rn "JdbcTemplate\|vec_embeddings\|Repository" src/main/java/kavalex/remembrancer/ui/`
— пусто. `EditServiceIT` на реальном SQLite подтверждает: правка знания не меняет
`review_after`, вектор остаётся один; L1-правка не меняет `revision`; L3-правка повышает
`revision` и меняет `content_hash`; FTS синхронизируется триггером; версия души растёт.

## 05-auditfix/02 — правка саммари пересчитывает вектор и `content_hash`

**Дата:** 2026-11-05
**Тип:** deviated (исправление дефекта шага 05-09)

**Причина.** Аудит фазы 05 показал два связанных дефекта:
1. `SummaryService.applyEdit` менял только `content`, поэтому вектор в `vec_embeddings`
   оставался от старого текста. `/reindex` это не лечил: `EmbeddingIndexService.backfill()`
   берёт `SummaryRepository.findWithoutEmbedding()`, а тот отбирает только строки **без**
   вектора; `verifyConsistency()` сравнивает лишь счётчики, а не содержимое. Критерий
   фазы 05 в `docs/INDEX.md` («пересчёт эмбеддингов, включая саммари») не выполнялся,
   а запись `05/09` п.5 утверждала обратное.
2. L1/L2-правка не обновляла `content_hash`. `ArchiveProcessingService.createSummary`
   использует `findBySessionAndHash(sessionId, hash)` для идемпотентности повторной
   обработки сессии — хеш, не совпадающий с текстом, приводит к дубликату L1-саммари.

**Что изменено.**
1. `SummaryService.applyEdit`: для L1/L2 — `embed(content)` до `withWriteLock`, затем
   в одной транзакции `updateContentAndRevision(id, content, row.revision(), sha256Hex(content))`
   + `storeSummaryEmbedding(id, vector)`. Ревизия не меняется (правка опечатки ≠ новая версия),
   хеш и вектор — обновляются. Для L3 — только `updateContentAndRevision(id, content,
   revision + 1, hash)`, без вектора.
2. `storage/SummaryRepository.updateContent(String, String)` удалён; остался единственный
   `updateContentAndRevision(id, content, revision, contentHash)` — иначе у L1/L2 оставался бы
   путь записи без обновления хеша.
3. Запись `05/09` п.5 исправлена: утверждение «расхождение лечится `/reindex`» удалено как
   ложное.

**L3 не индексируется** сознательно: `EmbeddingIndexService.INDEXED_LEVELS = List.of("L1","L2")`,
`findWithoutEmbedding()` фильтрует `level IN ('L1','L2')`, `verifyConsistency()` сравнивает
`countByLevels(L1,L2)` с `countByScope('summary')`. Индексация L3 навсегда рассогласовала бы
счётчики и дала бы вечный WARN в `EmbeddingBackfillRunner`. L3-индексация — Phase 8 (`08-04`).

**Остаточное ограничение.** Устаревание вектора нельзя обнаружить постфактум: `vec_embeddings`
не хранит хеш текста, а `updated_at` — auxiliary-колонка `+`, недопустимая в KNN-`WHERE`.
Расхождения, возникшие до этой правки, остаются; лечатся только пересчётом при записи.
Миграция под хеш — будущая фаза.

**Альтернативы:**
- (а) индексировать L3 при правке — ломает `verifyConsistency()` навсегда;
- (б) оставить `updateContent` и обновлять хеш вторым `UPDATE` — две записи в одной строке,
  лишний риск рассинхронизации;
- (в) добавить в `vec_embeddings` колонку `content_hash` и сравнивать при поиске — требует
  миграции и меняет формат `vec0`, вне рамок аудита.

**Проверка:** `./gradlew build` — SUCCESS, **555 тестов, 0 провалов**.
`SummaryServiceTest` — `applyEdit_l1_recomputesHashAndEmbeddingWithoutRevisionChange`,
`applyEdit_l1_embedsBeforeTakingWriteLock` (InOrder: `embed` → `withWriteLock` → `UPDATE`),
`applyEdit_l1_embedFailure_writesNothing`, `applyEdit_l3_incrementsRevisionAndRecomputesHashWithoutEmbedding`.
`EditServiceIT.save_l1Summary_keepsRevisionButRecomputesHashAndVector` — `content_hash` изменился,
`revision` прежний, ровно один вектор у того же `entity_id`.
`grep -rn "updateContent(" src/main/java/kavalex/remembrancer/storage/` — только
`updateContentAndRevision`.

---

## 05-auditfix/05 — чтения UI переведены на `FxTasks`

**Дата:** 2026-11-05
**Тип:** deviated

**Причина.** Аудит фазы 05 (D4) зафиксировал синхронные SQL-чтения в JavaFX Application Thread
в трёх панелях: `KnowledgeListView.refresh/showDetail`, `ArtifactListView.refresh/showDetail/onReassign`,
`SummaryView.refresh/showDetail/onReassign`. На локальной SQLite это миллисекунды, но при росте
каталога (200 знаний, 200 артефактов) и на медленном диске блокируется отрисовка.

**Что изменено.**
1. Новый `ui/FxTasks` — `static <T> void run(TaskExecutor, Supplier<T>, Consumer<T>, Consumer<Throwable>)`.
   Внутри `javafx.concurrent.Task`: `call()` выполняет чтение в фоновом потоке, `setOnSucceeded`
   и `setOnFailed` маршалят обработчики через `Platform.runLater`. Отдельный пул не создаётся —
   `ArchitectureTest.noNewExecutors` не нарушен.
2. Три панели используют `FxTasks` для всех чтений; выбор элемента снимается на FX-потоке
   до отправки задачи, изменяемые поля трогаются только в `onSuccess`.
3. Ошибка чтения больше не проглатывается: `log.error` + текст ошибки в области деталей
   (раньше исключение улетало в FX-обработчик).
4. Новый ключ `summary.list.error={0}` в трёх бандлах (было `artifact.list.error`/
   `knowledge.error`).

**Почему `Task`, а не `CompletableFuture`.** `CompletableFuture` требует явного executor'а и
ручного `Platform.runLater` для обоих исходов; `Task` уже содержит события успеха/провала и
семантику отмены, что ближе к идиомам JavaFX.

**Альтернативы:**
- (а) `CompletableFuture.supplyAsync(..., executor).thenAcceptAsync(..., Platform::runLater)` —
  больше кода и два места, где можно забыть маршалинг;
- (б) оставить синхронно — на локальной БД приемлемо, но противоречит ENGINEERING §3.5.

**Проверка:** `./gradlew build` — SUCCESS, **560 тестов, 0 провалов**. `KnowledgeListViewTest`
(6 тестов, включая regression-guard на `editButton` и `refreshFailureShowsErrorInsteadOfThrowing`),
`ArtifactListViewTest` обновлён под inline-`TaskExecutor` и прокачку FX-очереди.

**Не сделано (follow-up):** `SessionListView`, `TopicTreeView`, `ChatCommandHandler`,
`TopicPresenter` читают так же синхронно; это тот же дефект, но вне рамок аудита фазы 05.

---

## 05-auditfix/06 — пакетная загрузка саммари в поиске, модальность редактора

**Дата:** 2026-11-05
**Тип:** deviated

**Причина.** Аудит фазы 05: (D9) `SearchService.rank` вызывал `summaryRepository.findById(...)`
в цикле — до `2 × RRF_DEPTH = 100` запросов на один поиск, тогда как артефакты и знания уже
грузились пакетно; (D8) `MarkdownEditorDialog` использует `Modality.APPLICATION_MODAL`, а спека
шага 05-09 предписывала `WINDOW_MODAL`, и отклонение не было задокументировано.

**Что изменено.**
1. `storage/SummaryRepository.findByIds(List<String>)` + реализация в `JdbcSummaryRepository`
   (`SELECT ... WHERE summary_id IN (?, ...)` через `Collections.nCopies`; пустой/`null` список →
   `List.of()`), по образцу артефактов и знаний.
2. `SearchService.rank` делает один пакетный запрос и строит `Map<String, SummaryRow>`;
   отсутствующие строки по-прежнему отбрасываются, порядок сортировки не изменился
   (`score desc` → `KIND_PRIORITY.indexOf(kind)` → `entityId`).
3. При `searchInTopic` идентификаторы фильтруются по `allowedSummaryIds` **до** запроса,
   чтобы не грузить чужие темы.
4. `APPLICATION_MODAL` оставлен и задокументирован здесь.

**Почему `APPLICATION_MODAL`.** Редактор — единственная точка правки сущности; `WINDOW_MODAL`
разрешал бы открыть второй диалог из другой сцены и получить две одновременные правки одного
документа с перетиранием. `APPLICATION_MODAL` строже спеки и соответствует I-23/EDIT-02.

**Альтернативы:**
- (а) `WINDOW_MODAL` как в спеке — допускает конкурентные правки;
- (б) оставить N+1 — на 100 саммари это 100 запросов на каждый `/search`.

**Проверка:** `./gradlew build` — SUCCESS, **560+ тестов, 0 провалов**.
`SearchServiceTest` — `search_summariesAreLoadedInOneBatchQuery` (`verify(findByIds, times(1))`,
`verify(findById, never())`), `search_missingSummaryRow_isSkipped`; `searchInTopic_excludesOtherTopics`
проверяет, что в батч попадает только `sum-in`.
`SummaryReadIT` — `findByIds_returnsOnlyRequestedRows`, `findByIds_emptyOrNullInputReturnsEmptyList`,
`findByIds_unknownIdsAreSkipped`.
`grep -n "findById" src/main/java/kavalex/remembrancer/services/SearchService.java` — пусто.

## 06/01 — pre-flight фазы 6: критичность NLI, модель эмбеддингов, внешние CLI, seed-строки

**Отклонение 1 — проверка NLI не критична, пока модель не установлена.**

Спецификация (INDEX 06-01, D-NLI-CRITICAL-IF-REFLECTION, I-24) требует: NLI — критичная
проверка при `remembrancer.reflection.enabled=true` (значение по умолчанию — `true`).
Буквальное следование заблокировало бы старт приложения: подсистемы NLI в сборке нет
(фаза 7), нет ни пакета `nli/`, ни модели ONNX, ни кода, который её грузил бы.

Реализовано: проверка критична, когда модель **установлена** (тогда она обязана быть
читаемой и непустой), и информационна, когда модели нет — рефлексия ещё не работает и
ломаться нечему. Проверка начнёт блокировать старт сама, как только модель появится в
`<workspace>/models/`. Отклонение вернётся к букве D-NLI-CRITICAL-IF-REFLECTION в фазе 7.

**Дополнение 1 — модель эмбеддингов тоже обязательна.**

Спецификация перечисляет модели, но не разделяет их по роли. Без модели эмбеддингов не
сохраняются ни саммари, ни артефакты, ни знания, поэтому она включена в список
обязательных наравне с диалоговой, судьёй и суммаризатором.

**Дополнение 2 — сопоставление моделей нормализует суффикс `:latest`.**

`OllamaTags.hasModel` сравнивал имена точным равенством. В `/api/tags` модель, скачанная
без тега, лежит как `nomic-embed-text:latest`, а в конфигурации указано
`nomic-embed-text` — pre-flight сообщал бы о несуществующей модели и не пустил бы
приложение. Теперь «x» и «x:latest» — одна модель.

**Дополнение 3 — проверка внешних CLI отклоняет интерпретаторы.**

Whitelist внешних инструментов пуст по умолчанию (фаза 15), поэтому проверка при пустом
whitelist не выполняется. Если whitelist задан, проверяется доступность каждого инструмента
в `PATH`; интерпретаторы (`sh`, `bash`, `python`, `node`) отклоняются сразу по I-28 —
раньше такая конфигурация всплыла бы только при первом запуске инструмента.

**Дополнение 4 — дефолты seed-строк вынесены в ресурсы.**

`V1__init.sql` заморожен Flyway (контрольная сумма), поэтому изменить seed в SQL нельзя.
Изменяемый дефолт душа/профиля лежит в `src/main/resources/db/seed/*.md`; восстановление
при внешнем удалении (D-F6) читает именно их.

**Почему так.** Pre-flight — единственное место, где пользователь получает actionable
ошибку до начала работы. Молчаливая поломка посреди диалога (нет модели судьи, нет модели
эмбеддингов) хуже, чем отказ стартовать с понятной инструкцией.

**Проверка:** `./gradlew test` — SUCCESS, **631 тест в 77 классах, 0 провалов**.
`StartupCheckerTest` — `check_allValid_returnsOk`, `check_judgeModelMissing_returnsFail`,
`check_embeddingModelMissing_returnsFail`, `check_seedRowsMissing_areRestored`,
`check_seedRowsNotRestored_returnsFail`, `check_schemaVersionMismatch_returnsFail`,
`check_missingTable_returnsFail`, `check_forbiddenExternalTool_returnsFail`,
`check_nliModelAbsent_doesNotBlock`, `check_unfinishedSession_isWarning`.
`OllamaTagsTest` — `hasModel_matchesModelInstalledAsLatest`, `hasModel_doesNotMixDifferentTags`.

## 06/02 — инструкции диагностики: один источник в CheckItem

Спецификация требует экран диагностики с инструкциями. Шаг 06-01 уже положил
конкретную инструкцию в `CheckItem.instruction`, но в `messages*.properties` есть
параллельные ключи `error.<name>` — два источника текста.

Реализовано: `DiagnosticScreen.renderItem()` берёт `item.instruction()`, а при
`null` откатывается на `error.<name>` (старые проверки без поля). Бандл оставлен
запасным вариантом, чтобы не ломать проверки, у которых инструкции нет. Добавлен
`DiagnosticScreenTest`: инструкция из `CheckItem`, fallback и отсутствие инструкции
у успешной проверки.

## 06/03 — восстановление прерванных операций после миграций

Исходная реализация вызывала `recoverInterruptedOperations()` в `@PostConstruct`:
таблица `pending_operations` создаётся Flyway в `StartupInitializer`
(`ApplicationRunner`), то есть после подъёма контекста. На первой установке запрос
к несуществующей таблице упал бы до миграций — та же причина, по которой
планировщики 06-04 стартуют с задержкой.

Реализовано: метод публичный, вызывается из `StartupInitializer.run()` сразу после
`processingRepository.clearStaleProcessing()`. Попутно публикуется
`PendingQueueChanged`, чтобы счётчик в статус-баре был актуален сразу после старта.

**Отклонение 1 — payload `summarize` — идентификатор сессии.** Реплики и тема
дочитываются из БД, а не кладутся в payload: тема в `sessions` неизменна после
закрытия сессии, а копирование реплик дублировало бы данные.

**Отклонение 2 — идемпотентность через `ArchiveProcessingService.createSummary()`.**
Повтор возможен после сбоя уже после вставки саммари; сервис сверяет `content_hash`
и не создаёт дубликат (I-27).

## 06/04 — период и имя события

WF-11 §13.3 описывает планировщик «раз в минуту» и `ResourceAvailableEvent`.
Реализовано: плановый тик раз в 30 с; событие называется `LlmAvailabilityChanged`
и публикуется `ResourceMonitor` только при смене состояния. 30 с — частота проверки
доступности (совпадает с FR-PF-04), а не backoff операций: паузы 1/5/15/60 мин
заданы I-26 и не изменились. Начальное состояние «доступна» опирается на успешный
pre-flight; первая фоновая проверка — с задержкой 30 с (05-audit-58: бины создаются
до миграций). Планировщики разведены: обработка очереди делает HTTP-вызов к модели,
монитор не должен её ждать.

## 06/05 — уведомления в чат

WF-11 §2.3/§13.6 и FR-Q-10 требуют уведомлений при постановке в очередь, после
выполнения и при старте. Сервисы не зависят от i18n/UI (правило ArchUnit), поэтому
введено событие `PendingOperationNotice` (kind/id/type), а `PendingCommandHandler`
печатает его в чат на FX-потоке. Стартовое уведомление приходит по
`MainWindowReadyEvent`: в момент pre-flight чата ещё нет. Отменённые операции в
счётчик уведомления не попадают.

## 06/06 — шаг persist и блокировка UI

`STEP_PERSIST` был объявлен, но не публиковался: оверлей включался только на
`archive`/`summarize`. Теперь перед `persistSessionSummary()` шаг пишется в
`processing` и публикуется `ProcessingStepChanged(persist)`; снятие — `idle()` в
`finally`. Правило блокировки вынесено в `ProcessingSteps.blocksUi()` — один
источник для `EditingGuard` и `OverlayBlocker`; шаги `reflect-*` не блокируют UI.

**Проверка (06/02–06/06):** `./gradlew test` — SUCCESS, **677 тестов в 83 классах,
0 провалов**. Новые/обновлённые тесты: `DiagnosticScreenTest`,
`PendingOperationsServiceTest` (уведомления), `PendingCommandHandlerTest`
(уведомления и старт), `ChatCommandHandlerTest` (справка).

## Аудит 2026-12-02 — устранение замечаний фазы 06

Нормативные `docs/WORKFLOWS.md` / `docs/REQUIREMENTS.md` не менялись: отклонения
от WF-11 уже описаны в §§06/01–06/06. Ниже — новые решения по коду.

**1. CAS вместо «просто UPDATE по id».** `markRetry`, `markFailed`, `delete` и
`scheduleManualRetry` получили ожидаемый статус (последний — список `pending|failed`);
`markCancelled` запрещает переход из `cancelled`. Число обновлённых строк проверяется.
После вызова обработчика сервис перечитывает строку: если её уже отменили, COMPLETED
не публикуется. `retry`/`retryAll` не трогают `running`. `ConcurrencyGuard` намеренно
не держится вокруг LLM-вызова — короткие переходы защищены CAS, долго блокировать
потоки не нужно. `releaseRunning()` остался единственным массовым UPDATE без условия по id.

**2. Единый startup-gate.** Три монитора больше не планируют себя сами в
`@PostConstruct` (там таблиц ещё нет: Flyway работает в `ApplicationRunner`).
`BackgroundJobsStarter.start()` вызывается последним в `StartupInitializer.run()` и
запускает строго: retry → resource → timeout. Периоды перенесены в
`remembrancer.background.{retry,resource-check,session-timeout}` (по умолчанию 30/30/60 с);
магических задержек в коде нет. `ScheduledFuture` отменяются в `@PreDestroy`,
`PendingRetryScheduler` игнорирует событие доступности до `start()`. `SmartLifecycle`
не подходит: он стартует раньше `ApplicationRunner`.

**3. Spring AI вместо ручного HTTP.** `OllamaTagsClient.fetch()` вызывает
автоконфигурируемый `OllamaApi.listModels()`; контракт `OllamaTags` (включая
нормализацию `:latest`) сохранён. `LlmRuntimeInfo.baseUrl()` оставлен — он нужен
для диагностических сообщений `StartupChecker`.

**4. События и FX-поток.** Вместо нового dispatch-слоя (это традиция проекта)
добавлен ArchUnit-тест: UI-слушатели событий из `services..` обязаны выводить
`Platform.runLater` — прямо или через helper. `PendingOperationNotice` получил
`occurredAt` из `Clock`. `StatusBar` переживает вызов события до старта тулкита
(в Spring-тестах без окна): `IllegalStateException` от `Platform.runLater` гасится.

**5. Реестр обработчиков и валидация.** Карта обработчиков строится один раз;
дубликаты типов — `IllegalStateException`. Отсутствующий обработчик (5 из 6 типов
пока не реализованы) остаётся штатным `markFailed`, а не падением старта. Backoff
проверяется записью конфигурации: `@Positive` элементы, `@Size(min=1)` и
`isBackoffCoversAttempts()` (размер >= maxAttempts); молчаливого clamp больше нет.

**6. Тесты и попутные находки.** Добавлен `PendingOperationsRepositoryIT` на реальной
SQLite-схеме (CAS, отмена во время выполнения, CHECK-ограничения, сценарий
failed-summarize → queue → retry → ровно одно саммари) и
`RemembrancerPropertiesValidationTest`. Обнаружены и исправлены две скрытые проблемы:
два `@PostConstruct` в `SqliteVecDataSource` имели неопределённый порядок (проверка
могла возникнуть до инициализации `delegate`) и startup-событие очереди падало в
Spring-тестах без FX-тулкита.

**Проверка:** `./gradlew test` — SUCCESS, **701 тест в 87 классах, 0 провалов**
(было 677/83). ArchUnit зелёный, включая канарейку для нового правила.

## plugin-foundation — архитектурный фундамент будущей системы плагинов

**Дата:** 2026-12-02
**Тип:** architectural
**Причина:** пользователь просил заложить фундамент так, чтобы через 20 фаз систему
плагинов можно было добавить как естественное развитие, а не переделку. Шагов в
`INDEX.md` не добавлялось — правки касаются описаний существующих шагов и нормативных
документов.

**Что изменено (только документация, кода нет):**

1. **Направление зависимостей.** `plugin → plugin-api → core`. Два контрактных слоя:
   `plugin-api` (чистый Java) и `plugin-api-ui` (JavaFX). Плагин — POJO, находимый
   `java.util.ServiceLoader` в отдельном `URLClassLoader`; **не** Spring-бин и не
   дочерний контекст (D-PLUGIN-POJO, D-PLUGIN-API-LAYERS).

2. **Инструменты.** `ChatClientConfig` сейчас строит `.defaultTools(Object[])`, что
   фиксирует набор при сборке клиента. Решение: один `ToolCallbackProvider`-адаптер
   над `ToolRegistry`, который на каждый `getToolCallbacks()` собирает **новый**
   `MethodToolCallbackProvider` (он фиксирует `toolObjects` в конструкторе). Spring AI
   опрашивает провайдер на каждый запрос, поэтому включение инструмента плагина
   действует со следующего запроса (D-PLUGIN-TOOLCALLBACK).

3. **Активация.** Конец `StartupInitializer.run()`: после миграций и recovery, до
   `BackgroundJobsStarter.start()`; `@PreDestroy` закрывает classloader'ы. Ошибка
   плагина — ERROR и отключение, приложение живёт (D-PLUGIN-ACTIVATION). Это тот же
   вывод, что в аудите фазы 06: `@PostConstruct`/`SmartLifecycle` не годятся.

4. **Команды и NL.** `CommandDefinition` — единые метаданные для `/help`,
   автодополнения и NL-маппинга (D-PLUGIN-COMMAND-REGISTRY). Внедрение поэтапное:
   F3a — метаданные, F3b — делегирование в `SlashCommandHandler` с сохранением
   поведения существующих обработчиков.

5. **i18n и UI.** Базовый `ResourceBundle` остаётся первым звеном; строки плагинов —
   отдельные бандлы с префиксом `plugin.<id>.`. `UiExtension`/`UiSlot`
   (`MENU`, `SETTINGS_TAB`, `STATUS_ITEM`) позволяют добавить вкладку без правки
   `MainWindow`/`SettingsView` (D-PLUGIN-I18N-CHAIN).

6. **Хранилище и бэкап.** Зарезервированы каталоги `workspace/plugins/`,
   `plugins/data/` и таблица `plugins` (`id`, `version`, `api_version`, `enabled`,
   `manifest_sha256`, `settings_json`). Манифест бэкапа должен содержать версии
   плагинов, только workspace-относительные пути, без секретов в ZIP
   (D-PLUGIN-BACKUP-MANIFEST).

7. **Безопасность.** `I-28` и `NFR-S-03` дополнены: подписанный плагин с явными
   `Permission` и согласием пользователя — отдельная категория доверия, whitelist и
   защита ядра не снимаются; недоверенный код — отдельным процессом по контракту
   result-marker фазы 15 (D-PLUGIN-SECURITY).

8. **ArchUnit.** Обновление матрицы слоёв (`layersRule`) входит в шаг F1 вместе с
   пакетами `plugin.api..`: `ensureAllClassesAreContainedInArchitectureIgnoring`
   иначе сразу уронит `layersFollowDependencyMatrix`. F6 оставляет только канарейку.

**Изменённые документы:** `docs/ARCHITECTURE.md §27`, `docs/INVARIANTS.md` (I-28),
`docs/REQUIREMENTS.md` (NFR-S-03), `docs/DATA_MODEL.md` (§2, §3.19, §10),
`docs/GLOSSARY.md` (4 термина), `docs/DECISIONS.md §10d` (8 решений `D-PLUGIN-*`),
`docs/INDEX.md` и `docs/ROADMAP.md` (12-01, 13-04, 14-01…14-03, 15-01/15-02/15-05,
19-01/19-02, 20-04), `ralph/STATE.md` (история).

**Не сделано намеренно:** загрузчик JAR, магазин, подписи, согласия пользователя,
бекап/восстановление с плагинами, PF4J, разбиение на Gradle-модули. Всё это —
отдельная инициатива после фаз 0–20; текущие правки только убирают места, где
пришлось бы переписывать ядро.

**Проверка:** код и тесты не менялись; `./gradlew test` остаётся 701 тест / 87 классов /
0 провалов. Документы проверены на отсутствие посторонних символов.

## portability-foundation — фундамент переноса и резервного копирования профиля

**Дата:** 2026-12-02
**Тип:** architectural + реализация

1. **Единица переноса — рабочая директория.** Markdown-экспорт (`/export`, `FR-EDIT-06`)
   обменивается отдельными сущностями и не сохраняет связи, архивы, настройки и очередь,
   поэтому механизмом переноса не является (D-PORTABLE-WORKSPACE-UNIT).

2. **Роли компонентов декларативны.** `WorkspaceLayout` — единственный источник истины:
   запись `(путь, роль, каталог)`, роль задаёт `includedInBackup()`, `restoreMode()` и
   `createdAtStartup()`. Роли: `CORE`, `USER_INPUT`, `CONFIG`, `ARCHIVE`, `DERIVED`,
   `MODELS`, `USER_ZONE`, `SECRET`; неизвестный путь — `SECRET` (D-PORTABLE-ROLES).

3. **Пути только относительные.** `WorkspaceLayout.isPortablePath()` отвергает абсолютные
   пути, буквы дисков и `..`; `resolvePortable()` не выпускает результат за корень. Это и
   инвариант I-48, и защита от zip-slip при распаковке (D-PORTABLE-RELATIVE-PATHS).

4. **Снимок БД — `VACUUM INTO`,** на writer-соединении под `ConcurrencyGuard.withWriteLock`;
   целевой файл обязан не существовать. Копирование файла на живой базе в режиме WAL даёт
   несогласованный снимок (I-49, D-PORTABLE-VACUUM-SNAPSHOT).

5. **Манифест профиля** `workspace-manifest.json`: формат `remembrancer-profile/1`, время,
   версия приложения, `schemaVersion` и `flywayVersion`, компоненты с SHA-256 и размером,
   плагины `(id, version)`, флаги включения. Версия для сравнения — `flywayVersion`, при
   отсутствии — `schemaVersion`; профиль новее текущей схемы отклоняется до распаковки
   (D-PORTABLE-MANIFEST-VERSIONS).

6. **Восстановление двухфазное** (I-50, D-PORTABLE-TWO-PHASE-RESTORE). Фаза A на работающем
   приложении: проверка манифеста, контрольных сумм и открываемости БД с загруженным `vec0`,
   распаковка в `.restore/staged`, `.restore/plan.json`; сразу после успеха — штатное
   завершение через `ApplicationShutdownEvent`. Команда запрещена при активной сессии и
   непустой очереди. Фаза B — при следующем старте в `WorkspaceInitializer.initialize()`
   (до открытия соединений): текущая БД с `-wal`/`-shm` уезжает в
   `backups/workspace-backup-<timestamp>/`, затем применяются компоненты по ролям.

7. **Настройки пользователя — файл в профиле.** `workspace/config/remembrancer.yml` читает и
   пишет `UserSettingsService` (YAML, атомарная запись через `.tmp`). `spring.config.import`
   отвергнут: плейсхолдер разрешается до свойств текущего документа, а в тестах
   `REMEMBRANCER_WORKSPACE` не задан — все `@SpringBootTest` подхватили бы реальный файл
   `~/.remembrancer/config/remembrancer.yml`. Приоритет: env → файл → умолчание; ключ
   `remembrancer.workspace` в файле запрещён (D-PORTABLE-USER-SETTINGS).

8. **Pre-flight видит неприменённое восстановление.** Проверка `restore` в `StartupChecker`
   предупреждает, если `.restore/` остался после старта: значит применение упало и следующий
   старт снова попробует заменить БД. Число проверок выросло до 13 (`CHECKS`).

9. **Архивы входят в копию по умолчанию.** `sessions.archive_path` указывает на
   `archives/YYYY-MM-DD/session-<id>.zip`; без архивов после восстановления пути висели бы и
   «перегенерировать саммари» ломалось. Отключение — явным флагом `/backup --no-archives`.

10. **Слои не нарушены.** `WorkspaceManifest`, `RestorePlan`, `RestoreApplier` и
    `WorkspaceLayout` живут в `storage`: `storage` может обращаться только к `properties`,
    поэтому применение плана обязано быть там, где ему доступны файлы рабочей директории.
    `BackupService`, `RestoreService` и `UserSettingsService` — в `services`.

**Новые файлы:** `storage/WorkspaceLayout`, `storage/WorkspaceManifest`, `storage/RestorePlan`,
`storage/RestoreApplier`, `services/BackupService`, `services/RestoreService`,
`services/UserSettingsService`, `ui/PortabilityCommandHandler`.
**Изменённые:** `storage/WorkspaceInitializer`, `services/StartupChecker`,
`config/JacksonConfig` (`@Primary` + `yamlMapper`), `ui/ChatCommandHandler`,
`resources/messages*.properties` (17 ключей + `diagnostic.check.restore`),
`gradle/libs.versions.toml`, `build.gradle.kts`.

**Не сделано намеренно:** подписи архивов, шифрование, облачная синхронизация, слияние
конфликтов, перенос плагинов внутри архива, автоматический бэкап по расписанию.

**Проверка:** `./gradlew test` — SUCCESS, **745 тестов в 93 классах, 0 провалов**
(было 701/87). Новые тесты: `WorkspaceLayoutTest` (10), `UserSettingsServiceTest` (7),
`BackupServiceTest` (6), `RestoreApplierTest` (6), `RestoreServiceTest` (7),
`PortabilityCommandHandlerTest` (8).

## voice-plugins — STT/TTS как плагины (2026-12-03)

Дата: 2026-12-03. Тип: архитектурный. Фаза: 18 (переработана), закладки в 12/13/14/15/20.

**Что изменилось.** Фаза 18 была «встроенный Whisper JNI + встроенный Voices (ONNX)». Теперь
это первый реальный потребитель системы плагинов: движки распознавания и синтеза подключаются
через контракт, а региональные модели — данные. Шесть шагов заменены десятью.

1. **API — пакеты, не модули** (`D-PLUGIN-API-AS-PACKAGES`). `NFR-P-08` запрещает разбиение
   на Gradle-модули, поэтому `kavalex.remembrancer.plugin.api` и `...plugin.api.ui` живут
   пакетами в единственном модуле; ArchUnit получает слои `PluginApi` и `PluginApiUi`.
2. **Аудиоустройства — только в ядре** (`D-PLUGIN-AUDIO-IN-CORE`). Движок речи — чистая
   функция «байты → байты», `AudioClip` — read-only `ByteBuffer` с параметрами формата.
   Микрофон, динамики, ресемплинг, таймаут и отмена — `AudioService` (шаг 18-06). Инвариант I-51.
3. **Никаких вендорных типов в контракте** (`D-PLUGIN-NO-VENDOR-IN-API`). `ToolContribution`
   описан данными (`name`, `description`, `inputSchema`, `invoke(Map)`), адаптация к
   `ToolCallback` — в ядре. Фильтрующий загрузчик пускает только JDK и `plugin.api`, поэтому
   вендорный тип в контракте сделал бы фильтрацию невозможной. Инвариант I-52.
4. **Инструменты плагинов — только в диалоговом клиенте** (`D-PLUGIN-DIALOG-TOOLS-ONLY`).
   `ChatClientConfig` собирает четыре клиента; инструмент в клиентах судьи — поверхность
   prompt injection в проверяющем контуре.
5. **Встроенные движки — тем же SPI** (`D-PLUGIN-BUILTIN-SOURCE`, `source = BUILTIN`).
   Одна ветка разрешения движка: выбранный в настройках → встроенный по умолчанию → ошибка.
6. **Модели — данные, движки — код** (`D-PLUGIN-MODELS-AS-DATA`). `models/stt/<engine>/`,
   `models/tts/<engine>/` — роль `MODELS` (вне профиля, не создаётся при старте); JAR
   плагина — роль `PLUGIN` (в профиле, `MERGE`, каталоги создаются).
7. **Перезапуск — для кода, не для включения** (`D-PLUGIN-RESTART-FOR-CODE`). `enable`/`disable`
   без перезапуска; установка и замена JAR — через `plugins/.pending/` и `pending_update`,
   применяются в `StartupInitializer` до активации плагинов. `plugins/.pending/` не
   переиспользует `.restore/`: у них разные точки применения. Инварианты I-53, I-54.
8. **Установка недоступна из NL** (`D-PLUGIN-NO-NL-INSTALL`). `/plugins install|update|remove`
   только вручную, с диалогом согласия: установка кода по фразе из чата — путь для prompt injection.

**Проверенные факты, определившие правки.** Пакета `voice/` нет, `build.gradle.kts` содержит
только `runtimeOnly(whisper.jni)`. `WorkspaceLayout` не поддерживает glob и трактует
`plugins/**` как `SECRET`; тесты `WorkspaceLayoutTest:27-28,51` проверяли именно это и обновлены
в шаге 18-03. `ArchitectureTest` требует, чтобы все классы были в матрице слоёв, — слои
`PluginApi`/`Voice` добавляются в 18-01, иначе сборка падает. `WorkspaceManifest.plugins` был
объявлен, но нигде не заполнялся — заполняется в 18-08. `remembrancer.voice.*` в
`application.yml` отсутствует — добавляется в 18-03.

**Не сделано намеренно:** горячая замена кода плагина (нужна выгрузка загрузчика, аренда
ссылок, «тихий» период), магазин плагинов, подписи и проверка согласия как криптография,
загрузка моделей из сети, потоковое распознавание, диаризация.

**Проверка:** код и тесты не менялись — `./gradlew test` остаётся **745 тестов в 93 классах,
0 провалов**. Изменены только документы.
