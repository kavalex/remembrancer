# Текущий шаг

**Фаза:** 00
**Шаг:** 00-04
**STATUS:** pending
**Начат:** —
**Обновлён:** 2026-10-09T11:10:00+03:00

## Прогресс

- [x] 00-01 — Gradle-каркас (Spring Initializr + Version Catalog)
- [x] 00-02 — JavaFX + Spring Boot: интеграция
- [x] 00-03 — SQLite + sqlite-vec
- [ ] 00-04 — Flyway: все таблицы + seed-строки soul/user_profile
- [ ] 00-05 — Конкурентность (writer-pool, read-pool, PRAGMA)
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

## История переходов

- 2026-10-08 — завершён 00-01
- 2026-10-08 — завершён 00-02
- 2026-10-09 — завершён 00-03
- 2026-10-09 — начат 00-04