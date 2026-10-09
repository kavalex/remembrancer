# Текущий шаг

**Фаза:** 00
**Шаг:** 00-08
**STATUS:** phase_done
**Начат:** 2026-10-09T12:42:35+03:00
**Обновлён:** 2026-10-09T12:59:22+03:00

## Прогресс

- [x] 00-01 — Gradle-каркас (Spring Initializr + Version Catalog)
- [x] 00-02 — JavaFX + Spring Boot: интеграция
- [x] 00-03 — SQLite + sqlite-vec
- [x] 00-04 — Flyway: все таблицы + seed-строки soul/user_profile
- [x] 00-05 — Конкурентность (writer-pool, read-pool, PRAGMA)
- [x] 00-06 — Splash + LLM + i18n-закладка
- [x] 00-07 — Чат-форма
- [x] 00-08 — Spike внешних зависимостей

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
  → окно открывается, isShowing=true, закрытие → процесс завершается.
- Тест Step0003CriteriaTest (временный) — PASS (удалён).

00-04 — Flyway: все таблицы + seed-строки soul/user_profile.

00-05 — Writer/Read пулы (Hikari), обязательные PRAGMA (WAL, busy_timeout=5000,
synchronous=NORMAL, foreign_keys=ON), `ConcurrencyGuard`, `ProcessingRepository`,
`PoolHealthCheck`. Детали — `ralph/DECISIONS.md` 00/05.

00-06:
- `application.yml`: добавлен namespace `remembrancer.*` (workspace, locale, llm, session,
  reflection, knowledge, decision, preflight, pending, external-tools, websearch, images),
  `spring.ai.ollama.*`; убран `spring.ai.model.chat: none`; оставлен
  `spring.ai.chat.client.enabled=false`.
- `RemembrancerProperties` (`@ConfigurationProperties`) — регистрация через
  `@ConfigurationPropertiesScan` на `RemembrancerConfig`.
- `core/ChatClientConfig` — ручной бин `dialogChatClient` (системный промпт из
  `workspace/prompts/dialog.md`, иначе встроенный дефолт).
- `services/StartupChecker` + `CheckItem`/`CheckResult`/`CheckCategory`/`CheckStatus`:
  проверки workspace, SQLite, `vec0`, LLM (`GET /api/tags`), модель, свободное место.
- `ui/SplashScreen` + `ui/DiagnosticScreen` + `ui/MainWindowReadyEvent`; `MainWindow`
  открывается только по `MainWindowReadyEvent` после успешного pre-flight.
- `i18n/I18n` + `i18n/I18nConfig`, `messages_ru.properties`, `messages_en.properties`
  (плюс базовый `messages.properties`).
- `storage/PromptInitializer` копирует `prompts-templates/dialog.md` в workspace.
- Проверка: `./gradlew test` — SUCCESS; временный `Step0006CriteriaTest` (удалён):
  `STEP0006-CRITERIA-OK chatModel=OllamaChatModel ...`; GUI: успех → `MainWindow`,
  при отсутствии `qwen2.5:14b-instruct` → `DiagnosticScreen`. Отклонения — DECISIONS 00/06.

00-07 — Чат-форма: `ui/ChatView` (ленивое построение контролов), `ui/ChatController`
(вызов `dialogChatClient.prompt().user(...).call().content()` в daemon-потоке,
`Platform.runLater`; `sendButton`/`inputField` блокируются на время запроса),
`MainWindow` ставит `chatView.getRoot()` в центр. Новые ключи i18n `chat.*`.
Дефолтный запуск без модели → `DiagnosticScreen`; проверка round-trip и GUI с
`--args="--spring.ai.ollama.chat.options.model=qwen2.5:14b"`. Детали — DECISIONS 00/07.

00-08 — Spike внешних зависимостей: все 7 spike'ов PASS (без жёстких FAIL).
Детальный отчёт по каждому — `ralph/DECISIONS.md` → «Spike внешних зависимостей».
- 1 GLiNER2.5-Decide-ONNX (Apache-2.0): ORT Java OK. Токенизатор — выбран
  **DJL `ai.djl.huggingface:tokenizers`** (грузит `tokenizer.json`), для шага `03-02`.
  Оговорка: latency ~385 мс p50 @64 токена (ориентир 167) и RSS ~1.8 GB (ориентир 1.5).
- 2 sqlite-vec в jpackage: PASS (`vec_version()=v0.1.9`, KNN).
- 3 NLI `rubert-base-cased-nli-threeway` ONNX: PASS (Java WordPiece + ORT, 8/10, p50 4 мс).
- 4 PlantUML ELK: PASS; mindmap ELK не требует (фальсифицировано), ELK нужен для class.
- 5 JFreeChart + JFreeSVG: PASS (headless SVG bar/line).
- 6 Whisper JNI 1.7.1 на Java 25: PASS (RU/EN расшифровки).
- 7 chat_memory (Spring AI 2.0.1): PASS — постоянный `ChatMemoryIT` (4 теста) в `./gradlew build`;
  схема совпала, `D-CHAT-MEMORY-SCHEMA-LOCK` подтверждён.
Вспомогательные `spikes/` удалены после шага (1.7 GB). Проверка: `./gradlew build` — SUCCESS
(`ChatMemoryIT` 4/4, `RemembrancerApplicationTests` 1/1).

## История переходов

- 2026-10-08 — завершён шаг 00-01
- 2026-10-08 — завершён шаг 00-02
- 2026-10-09 — завершён шаг 00-03
- 2026-10-09 — завершён шаг 00-04
- 2026-10-09 — завершён шаг 00-05
- 2026-10-09 — завершён шаг 00-06
- 2026-10-09 — завершён шаг 00-07
- 2026-10-09 — начат шаг 00-08
- 2026-10-09 — завершён шаг 00-08
- 2026-10-09 — фаза 00 завершена, STATUS: phase_done
