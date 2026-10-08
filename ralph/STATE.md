# Текущий шаг

**Фаза:** 00
**Шаг:** 00-03
**STATUS:** in_progress
**Начат:** 2026-10-08T15:10:00+03:00
**Обновлён:** 2026-10-08T15:10:00+03:00

## Прогресс

- [x] 00-01 — Gradle-каркас (Spring Initializr + Version Catalog)
- [x] 00-02 — JavaFX + Spring Boot: интеграция
- [ ] 00-03 — SQLite + sqlite-vec

## Заметки

00-01 выполнен вручную (Spring Initializr + доводка).

00-02 выполнен:
- `RemembrancerApplication extends Application` — единственная точка входа;
  Spring-контекст в `init()`, `StageReadyEvent` в `start()`, `context.close()` в `stop()`.
- `RemembrancerConfig` — `@Configuration + @SpringBootApplication(scanBasePackages="kavalex.remembrancer")`.
- `ui/StageReadyEvent`, `ui/MainWindow` (`@Component` + `@EventListener`,
  BorderPane 1280×800, placeholder Label, `setOnCloseRequest` → `ui/ApplicationShutdownEvent`).
- `build.gradle.kts`: plugin `application`, `mainClass`, JavaExec jvmArgs
  (macOS: `-XstartOnFirstThread` — `applicationDefaultJvmArgs` до `run` не доходит, проверено).
- `./gradlew run`: Spring banner + «Started application», окно открывается,
  закрытие окна → чистое завершение (BUILD SUCCESSFUL, exit 0). Ошибок 0.
- Критерии №8/№9 проверены временным тестом (удалён): нет бинов ChatModel/ChatClient,
  Hikari-пул не стартует (SQLite не открывается), Flyway не выполняется.
- Временные отключения в `application.yml` — `ralph/DECISIONS.md` (запись 00/02):
  исключён `JdbcChatMemoryRepositoryAutoConfiguration` (dialect-from-DataSource открывал
  соединение при старте), `spring.ai.model.chat=none`, `spring.sql.init.mode=never`,
  `spring.flyway.enabled=false`; `spring.datasource.*` обязателен (без него Boot 4.1 падает).

## История переходов

- 2026-10-08 — завершён шаг 00-01 (вручную)
- 2026-10-08 — начат шаг 00-02
- 2026-10-08 — завершён шаг 00-02
- 2026-10-08 — начат шаг 00-03
