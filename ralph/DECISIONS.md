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
**Альтернативы:** оставить бин (дormant) — риск при строгой трактовке критерия №7;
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
