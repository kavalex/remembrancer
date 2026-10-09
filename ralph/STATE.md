# Текущий шаг

**Фаза:** 00
**Шаг:** 00-06
**STATUS:** in_progress
**Начат:** 2026-10-09T12:19:00+03:00
**Обновлён:** 2026-10-09T12:19:00+03:00

## Прогресс

- [x] 00-01 — Gradle-каркас (Spring Initializr + Version Catalog)
- [x] 00-02 — JavaFX + Spring Boot: интеграция
- [x] 00-03 — SQLite + sqlite-vec
- [x] 00-04 — Flyway: все таблицы + seed-строки soul/user_profile
- [x] 00-05 — Конкурентность (writer-pool, read-pool, PRAGMA)
- [ ] 00-06 — Splash + LLM + i18n-закладка
- [ ] 00-07 — Чат-форма
- [ ] 00-08 — Spike внешних зависимостей

## Заметки

00-01 — вручную (Spring Initializr + доводка).

00-02 — JavaFX + Spring Boot; UI-редактор ещё не подключён;
application.yml: исключён JdbcChatMemoryRepositoryAutoConfiguration,
spring.ai.model.chat=none, spring.sql.init.mode=never, spring.flyway.enabled=false.

00-03 — SQLite + sqlite-vec v0.1.9 (SHA-256 сверены с официальным checksums.txt):
- storage/: NativeLibraryLoader, WorkspaceInitializer (@Order HIGHEST_PRECEDENCE),
  VecExtensionLoader, SqliteDataSource (extends org.sqlite.SQLiteDataSource).
- sqlite-vec loadable-бинарники: src/main/resources/app/native/<platform>/vec0.*
  (macos-aarch64, macos-x86_64, linux-x86_64, linux-aarch64, windows-x86_64).
- В application.yml добавлен exclude JdbcTemplateAutoConfiguration (критерий №7).
- Workspace root = `~/.remembrancer` (по ralph/PROMPT.md; `~//` в docs — искажённый рендер).
- Запуск: `Launcher` (mainClass в build.gradle.kts) — обход перехвата
  JVM-лаунчером на macOS 15; деталь в DECISIONS 00/03.
- `./gradlew installDist && ./build/install/remembrancer/bin/remembrancer`
  → окно открывается, isShowing=true, закрытие → exit 0.
- Тест Step0003CriteriaTest (временный) — PASS (удалён).

00-04 — Flyway: единая миграция `src/main/resources/db/migration/V1__init.sql`
(все таблицы DATA_MODEL §3, `SPRING_AI_CHAT_MEMORY`, FTS5 `summaries_fts` + триггеры,
`vec_embeddings` vec0, `schema_version`) + seed-строки soul(id=1)/user_profile(id=1).
- Программный `FlywayRunner` (@Component, @PostConstruct) — свой DataSource;
  `spring.flyway.enabled=false`. Восстановлен clobbered docs/DATA_MODEL.md
  (git checkout e280796); деталь в DECISIONS 00/04.
- Тест Step0004CriteriaTest (временный, удалён) — PASS: `STEP0004-CRITERIA-OK vec=v0.1.9 tables=29`.

00-05 — Конкурентность (writer-pool/read-pool, PRAGMA, ConcurrencyGuard):
- `storage/`: `WriterDataSourceConfig` (@Primary HikariDataSource, maxPoolSize=1),
  `ReadDataSourceConfig` (@Qualifier("readDataSource"), maxPoolSize=4),
  `ProcessingRepository` (CRUD + очистка висящей `processing`),
  `PoolHealthCheck` (диагностика пулов/PRAGMA/processing).
- `services/ConcurrencyGuard` — fair ReentrantLock, `withWriteLock(...)`.
- PRAGMA (`WAL/5000/NORMAL/foreign_keys=ON`) заданы через `SQLiteConfig` в
  `SqliteDataSource`; пулы без `connectionInitSql`; read-пул без флага readOnly
  (Xerial `setReadOnly` бросает). Детали — DECISIONS 00/05.
- `libs.versions.toml`/`build.gradle.kts`: явная зависимость `hikari` (7.x из Boot BOM);
  в application.yml исключён `DataSourceAutoConfiguration`.
- Тест Step0005CriteriaTest (временный, удалён) — PASS:
  `STEP0005-CRITERIA-OK vec=v0.1.9 writerMax=1 readMax=4`.
- GUI smoke: `./build/install/remembrancer/bin/remembrancer` → окно, пулы стартуют,
  закрытие → оба пула Shutdown completed.

## История переходов

- 2026-10-08 — завершён 00-01
- 2026-10-08 — завершён 00-02
- 2026-10-09 — завершён 00-03
- 2026-10-09 — завершён 00-04
- 2026-10-09 — начат 00-05
- 2026-10-09 — завершён 00-05
- 2026-10-09 — начат 00-06