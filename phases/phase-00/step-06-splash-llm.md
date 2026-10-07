# 00-06. Splash screen, pre-flight (базовый), ChatModel/ChatClient, i18n

## Мета

| Поле | Значение |
|---|---|
| Шаг | `00-06` |
| Фаза | Phase 0 — Скелет и spike внешних зависимостей |
| Сложность | средняя |
| Обязательность | обязательный |
| Зависит от | `00-01` (Gradle), `00-02` (Spring Boot + JavaFX), `00-03` (SQLite + sqlite-vec), `00-04` (Flyway), `00-05` (пулы + ConcurrencyGuard) |
| Разблокирует | `00-07` (чат-форма), Phase 1+ (реальный вызов LLM) |

## Цель

Создать:
1. `application.yml` — единая точка конфигурации (`remembrancer.*`, Spring AI).
2. `ChatModel` (Ollama по умолчанию) и `ChatClient` (создаётся вручную, `spring.ai.chat.client.enabled=false`).
3. `SplashScreen` (JavaFX) — экран с прогрессом **базового** pre-flight.
4. `StartupChecker` — базовые проверки: workspace, SQLite, загрузка `vec0`, доступность LLM, наличие моделей.
5. `DiagnosticScreen` (заготовка) — экран при провале критичных проверок.
6. Дефолтные промпты в `workspace/prompts/<task>.md` (D-A3).
7. i18n — `messages_ru.properties`, `messages_en.properties`; переключатель языка.

После шага приложение при старте открывает `SplashScreen`, выполняет базовые проверки, при успехе открывает `MainWindow`; при провале критичной проверки — `DiagnosticScreen`.

**Полный pre-flight** (GLiNER2.5-Decide, NLI, внешние CLI, восстановительные действия, `schema_version`) — Phase 6 (`06-01`). На этом шаге — каркас, который расширяется.

## Ссылки

**Требования:** FR-PF-01 (проверка LLM, моделей, workspace, SQLite, `sqlite-vec`; GLiNER2.5-Decide и NLI — в Phase 6), FR-PF-02 (критичные ошибки блокируют запуск; экран диагностики), FR-PF-03 (WARN — только для ресурсов; не блокирует), FR-PF-05 (проверка моделей перед тяжёлыми операциями — каркас), FR-I18N-01 (все UI-строки в `ResourceBundle`), FR-I18N-02 (русский — по умолчанию, английский — опционально), FR-I18N-03 (новый язык — новый `.properties` без изменений кода), NFR-U-06 (splash screen с прогрессом pre-flight), NFR-U-07 (UI-строки в `ResourceBundle`).

**Решения:** D-A6 (смена LLM-провайдера — одной настройкой `remembrancer.llm.provider`), D-A3 (промпты в `workspace/prompts/<task>.md`; создаются при первом запуске), D-FAIL-FAST (функциональные сбои → ERROR + UI; WARN — только для ресурсов), D-NLI-CRITICAL-IF-REFLECTION (NLI критична, если `remembrancer.reflection.enabled=true` — Phase 6), D-GLINER-ONNX-SETUP (GLiNER2.5-Decide — критичная проверка — Phase 3/6), D-EMBEDDINGS-LOCAL-ONLY (эмбеддинги всегда локальные), D-CHAT-MEMORY-SCHEMA-LOCK (версия Spring AI зафиксирована в Version Catalog).

**Инварианты:** I-24 (pre-flight не пропускает критичные сбои — каркас; полный набор в Phase 6).

**Разделы:** `ARCHITECTURE.md §3` (UI: `SplashScreen`, `DiagnosticScreen`), `ARCHITECTURE.md §4` (Оркестратор: `ChatClient` вручную, `spring.ai.chat.client.enabled=false`), `ARCHITECTURE.md §9` (LLM-слой), `ARCHITECTURE.md §22` (Конфигурация), `DATA_MODEL.md §5` (Промпты), `DATA_MODEL.md §8` (Конфигурация), `WORKFLOWS.md WF-12` (Pre-flight — каркас), `CONCEPT.md §Принципы`.

**Вне области:** полный pre-flight (GLiNER2.5-Decide, NLI, внешние CLI, восстановительные действия, `schema_version`) — Phase 6 (`06-01`), `ResourceMonitor` — Phase 6 (`06-04`), диалог с LLM — `00-07`, промпты задач (содержимое) — по мере разработки, `ChatClient`-наборы `@Tool` — Phase 1+, `OverlayBlocker` — Phase 6 (`06-06`).

---

## Содержание

### 1. `application.yml` — конфигурация

**Расположение:** `src/main/resources/application.yml`.

**Минимальный набор на этом шаге:**

```yaml
spring:
  application:
    name: remembrancer
  autoconfigure:
    exclude:
      - org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration
  ai:
    chat:
      client:
        enabled: false
      memory:
        repository:
          jdbc:
            initialize-schema: never
    ollama:
      base-url: http://localhost:11434
      chat:
        options:
          model: qwen2.5:14b-instruct
          temperature: 0.7
          num-ctx: 16384
      embedding:
        options:
          model: nomic-embed-text

remembrancer:
  workspace: ${user.home}/
  llm:
    provider: ollama
  session:
    timeout-minutes: 60
  reflection:
    enabled: true
    schedule: "0 0 2 * * *"
  knowledge:
    default-review-interval: 3m
  decision:
    greeting-router:
      threshold-auto: 0.7
      threshold-list: 0.4
  preflight:
    checks:
      llm: true
      models: true
  pending:
    max-attempts: 4
    backoff-minutes: [1, 5, 15, 60]
  external-tools:
    allowed: []
    env-whitelist: [PATH, HOME, LANG]
    stdout-limit-mb: 1
  websearch:
    rate-limit-per-minute: 5
  images:
    max-size-mb: 10
    allowed-extensions: [png, jpg, jpeg, gif, webp, svg]
```

**Профили Spring:** `default` (Ollama), `cloud` (OpenAI/Anthropic), `hybrid` (диалог в облаке, рефлексия локально) — заготовки для будущего. На этом шаге — только `default`.

**Переменные окружения для Ollama** (`ARCHITECTURE §22`):
```
OLLAMA_NUM_PARALLEL=2
OLLAMA_MAX_LOADED_MODELS=3
```
Не задаются через `application.yml`; устанавливаются на уровне сервиса Ollama.

### 2. `ChatModel` — автоконфигурация Spring AI

Spring AI стартер `spring-ai-starter-ollama` создаёт `OllamaChatModel` и `OllamaEmbeddingModel` автоматически, читая `spring.ai.ollama.*` из `application.yml`.

**На этом шаге** — только `ChatModel` (chat); `EmbeddingModel` появится в Phase 2 (`02-03`). Объявлять его сейчас — не нужно, но `application.yml` уже содержит `embedding.options.model`.

**Оговорки:**

- `spring.ai.chat.client.enabled=false` (D-A6, `ARCHITECTURE §4`) — Spring AI не создаёт бин `ChatClient` автоматически, потому что у нас несколько `ChatClient`-бинов (по одному на задачу), и автоконфигурация не поддерживает это.
- `spring.ai.chat.memory.repository.jdbc.initialize-schema=never` (D-FLYWAY-CHAT-MEMORY) — Spring AI не трогает `chat_memory`; Flyway её создаёт (шаг `00-04`).
- `spring.autoconfigure.exclude` — отключает `DataSourceAutoConfiguration`; мы управляем пулами сами (`00-05`).

### 3. `ChatClientConfig` — вручную

**Расположение:** `src/main/java/com/example/remembrancer/core/ChatClientConfig.java`.

**Ответственности:**

1. `@Configuration`.
2. Бин `dialogChatClient(ChatModel model)` — минимальный `ChatClient` с системным промптом по умолчанию.
3. **На этом шаге** — один бин, без `@Tool`. Наборы `@Tool` добавляются по фазам.
4. Создаётся через `ChatClient.builder(model).defaultSystem(...).build()`.

**Минимальный системный промпт на этом шаге:**

- Загрузка из `workspace/prompts/dialog.md`, если файл существует.
- Если нет — дефолтный текст: «Ты — Remembrancer, локальный ассистент...» (заготовка).

**Правило:** полный системный промпт (душа + сжатый профиль) формируется в Phase 1+; на этом шаге — заглушка для проверки работоспособности `ChatClient`.

**Аргументы `buildSystemPrompt`:**

Метод `buildSystemPrompt(soulRepository, userProfileRepository)` появится в Phase 1. На этом шаге — `buildSystemPrompt()` без аргументов (или с аргументом `SoulRepository`, если он уже существует).

**Проверка:** `dialogChatClient` создаётся, но не вызывается до `00-07`.

### 4. `StartupChecker` — базовый pre-flight

**Расположение:** `src/main/java/com/example/remembrancer/services/StartupChecker.java`.

**Ответственности:**

1. `@Component`.
2. Метод `CheckResult check()` — синхронный, возвращает агрегат по проверкам.
3. Проверки на этом шаге (**базовые**):
   - **workspace:** директория существует, доступна на запись.
   - **SQLite:** открывается соединение, `SELECT 1`.
   - **`vec0`:** `SELECT vec_version()` возвращает строку.
   - **LLM:** ping к Ollama (`GET /api/tags` или аналог) — доступность.
   - **Модели:** `qwen2.5:14b-instruct` присутствует в Ollama.
   - **свободное место:** WARN, если < 1 ГБ.
4. **Не проверяет** на этом шаге: GLiNER2.5-Decide (Phase 3/6), NLI (Phase 6), внешние CLI (Phase 6), `schema_version` (Phase 6), восстановительные действия (Phase 6).

**Результат `CheckResult`:**

```java
record CheckResult(
    boolean ok,
    List<CheckItem> items,
    List<String> failedCritical,
    List<String> warnings
) {}
```

`CheckItem` — `{name, category, status, message}`. `category ∈ {CRITICAL, WARNING, INFO}`.

**Обоснование:** `StartupChecker` — расширяемый. В Phase 6 добавляются методы `checkDecision()`, `checkNli()`, `checkExternal()`, `checkSchemaVersion()`. Базовая структура и контракт задаются сейчас.

### 5. `SplashScreen` (JavaFX)

**Расположение:** `src/main/java/com/example/remembrancer/ui/SplashScreen.java`.

**Ответственности:**

1. `@Component` — Spring-бин.
2. Открывает новое `Stage` (без `Scene` из `MainWindow`).
3. Содержит:
   - `Label` — заголовок (i18n).
   - `ProgressBar` — индикатор.
   - `Label` — текущий шаг (i18n).
4. Асинхронно вызывает `StartupChecker.check()` в фоновом потоке.
5. Обновляет `ProgressBar` и текущий шаг через `Platform.runLater`.
6. По завершении:
   - если `ok` → закрыть splash и открыть `MainWindow` (публикация `StageReadyEvent`).
   - если не `ok` → открыть `DiagnosticScreen`.

**Поток:** `StartupChecker.check()` — блокирующий; выполняется в отдельном потоке (`ExecutorService`); результат — через `Platform.runLater`.

**Альтернатива:** `SplashScreen` — не `@Component`, а создаётся в `RemembrancerApplication.init()` после поднятия контекста. Это позволяет не смешивать splash с DI-графом `MainWindow`.

**Решение:** `@Component` — splash создаётся Spring-ом, но **публикация события** `StageReadyEvent` происходит только после успешного pre-flight, чтобы `MainWindow` не открылось раньше.

**Порядок:** splash открывается первым, слушает `StartupCheckEvent` (внутренний), после — решает: `MainWindow` или `DiagnosticScreen`.

**На этом шаге** — минимальный `SplashScreen`: прогресс-бар, текущий шаг, две кнопки при провале (Retry, Exit) — но кнопки появляются в `DiagnosticScreen`.

### 6. `DiagnosticScreen` (JavaFX)

**Расположение:** `src/main/java/com/example/remembrancer/ui/DiagnosticScreen.java`.

**Ответственности:**

1. `@Component`.
2. Показывает список проверок с цветовой индикацией (✓ / ✗ / ⚠).
3. Показывает инструкции по каждой критичной ошибке (например, «Ollama не запущена: `ollama serve`»).
4. Кнопка «Повторить» — повторный запуск `StartupChecker.check()`.
5. Кнопка «Выход» — `Platform.exit()`.

**На этом шаге** — минимальная реализация: список проверок + две кнопки. Инструкции — простые тексты (i18n).

### 7. i18n — `messages_ru.properties`, `messages_en.properties`

**Расположение:** `src/main/resources/messages_ru.properties`, `src/main/resources/messages_en.properties`.

**Правила:**

1. Все UI-строки — в этих файлах.
2. Русский — по умолчанию (`Locale.getDefault()` или явно `ru`).
3. Английский — опционально.
4. Добавление языка — новый файл без изменений кода (FR-I18N-03).

**Формат ключей:**

- `app.title` — заголовок приложения.
- `splash.check.workspace` — сообщение pre-flight.
- `splash.check.sqlite` — …
- `diagnostic.title` — заголовок экрана.
- `diagnostic.retry`, `diagnostic.exit` — кнопки.
- `error.ollama.unavailable` — инструкция.

**Загрузка:** `ResourceBundle.getBundle("messages", locale)`.

**Бин:**

```java
@Bean
public ResourceBundle uiMessages(@Value("${remembrancer.locale:ru}") String locale) {
    return ResourceBundle.getBundle("messages", Locale.forLanguageTag(locale));
}
```

Плюс — утилитарный класс `I18n` (`@Component`), обёртка над `ResourceBundle` для использования в JavaFX-компонентах.

**Переключатель языка** — в `SettingsView` (Phase 14, `14-02`). На этом шаге — только `ru`.

### 8. Дефолтные промпты в `workspace/prompts/`

**Расположение:** `workspace/prompts/<task>.md`.

**При первом запуске** — если файл отсутствует, копируется из шаблона в `src/main/resources/prompts-templates/`.

**Список LLM-задач** (`DATA_MODEL §5`):

- `dialog`, `summarize`, `reflection-l1`, `reflection-l2`, `l3-generation`, `user-reflection`, `soul-reflection`, `artifact-save`, `diagram`, `chart`.

**На этом шаге** — создаётся **только `dialog.md`** (минимальный системный промпт). Остальные — по мере разработки соответствующих фаз.

**Компонент `PromptInitializer`** (`@Component`, `@Order(Ordered.HIGHEST_PRECEDENCE + 200)`, после `WorkspaceInitializer`):

1. Для каждой задачи из списка: если `workspace/prompts/<task>.md` не существует — копировать из `classpath:/prompts-templates/<task>.md`.
2. Не перезаписывать существующие файлы (пользовательские правки).

**Правило (D-A3):** промпты правятся без пересборки. При обновлении приложения — дефолт не перезаписывает существующий файл.

### 9. Диагностический лог

После `StartupChecker.check()` — печатать:

```
[pre-flight] workspace: OK (~/)
[pre-flight] sqlite: OK (version 3.x)
[pre-flight] sqlite-vec: OK (vX.Y.Z)
[pre-flight] llm: OK (ollama @ localhost:11434)
[pre-flight] model qwen2.5:14b-instruct: OK
[pre-flight] free disk: WARN (<1 GB)
```

Тот же результат — на `DiagnosticScreen` при провале.

### 10. `application.yml` — чтение workspace

`remembrancer.workspace` читается:
- `WorkspaceInitializer` (`00-03`) — использует дефолт `~/` (на этом шаге — уже читает из `application.yml`).
- `PromptInitializer` — использует тот же путь.
- В будущем — все сервисы, работающие с файловой системой.

**Квалификатор:** `@Value("${remembrancer.workspace}")` или `@ConfigurationProperties(prefix = "remembrancer")`.

**Решение:** `@ConfigurationProperties(prefix = "remembrancer")` в классе `RemembrancerProperties`. Это удобнее `@Value` для большого числа настроек.

### 11. Порядок инициализации Spring-бинов

1. `RemembrancerProperties` — читает `application.yml`.
2. `WorkspaceInitializer` — создаёт `workspace/` (с учётом `RemembrancerProperties`).
3. `NativeLibraryLoader`, `VecExtensionLoader`, `SqliteDataSource` — настраивают доступ к БД.
4. `FlywayRunner` — применяет миграции.
5. `WriterDataSourceConfig`, `ReadDataSourceConfig` — создают пулы.
6. `PromptInitializer` — копирует дефолтные промпты.
7. `StartupChecker` — готов к вызову.
8. `SplashScreen` — открывает окно; вызывает `StartupChecker`.
9. `MainWindow` — ожидает события от splash.

**`@Order`:** используется, где нужно явно задать порядок. `WorkspaceInitializer`, `FlywayRunner`, `PromptInitializer` — с явными `@Order`.

### 12. Обработка ошибок

| Ситуация | Действие |
|---|---|
| `application.yml` не найден | Spring Boot дефолты; ERROR при первом обращении к пропущенной настройке |
| Workspace недоступен | ERROR; splash не открывается; приложение не стартует |
| LLM недоступна | `DiagnosticScreen` |
| Модель отсутствует | `DiagnosticScreen` + инструкция `ollama pull ...` |
| Промпт-шаблон отсутствует в classpath | WARN; используется дефолт в коде |
| Ошибка i18n | WARN; дефолтная строка (fallback) — только для ресурсов |

**Fail-fast** (D-FAIL-FAST): функциональные сбои → ERROR + UI; WARN — только для ресурсов.

### 13. Проверка в dev-режиме

```bash
./gradlew run
```

Ожидаемый результат:

- Открывается `SplashScreen` с прогресс-баром.
- Выполняются проверки: workspace, SQLite, `vec0`, LLM, модель.
- При успехе — `SplashScreen` закрывается, открывается `MainWindow` (пустое окно).
- При провале LLM — открывается `DiagnosticScreen` с сообщением.

**Проверка вручную:**

1. Запустить Ollama: `ollama serve`.
2. Запустить `./gradlew run`.
3. Убедиться, что splash проходит и открывается `MainWindow`.
4. Остановить Ollama; перезапустить — должен открыться `DiagnosticScreen`.

**Проверка i18n:**

- В `MainWindow` заголовок должен быть на русском (например, «Remembrancer»).
- При `--remembrancer.locale=en` — на английском.

---

## Критерий завершения

1. `./gradlew run` открывает `SplashScreen`, затем `MainWindow` (при успешном pre-flight).
2. При провале LLM — открывается `DiagnosticScreen` с понятной инструкцией.
3. `ChatModel` создан через Spring AI Ollama starter.
4. `ChatClient` создан вручную (`spring.ai.chat.client.enabled=false`); один бин `dialogChatClient`.
5. `application.yml` содержит namespace `remembrancer.*` и Spring AI.
6. Дефолтный `dialog.md` создан в `workspace/prompts/` при первом запуске.
7. `messages_ru.properties` и `messages_en.properties` существуют; все строки splash/diagnostic — в них.
8. При закрытии окна процесс завершается.
9. Полный pre-flight (GLiNER2.5-Decide, NLI, внешние CLI, `schema_version`) — **не** реализован; это Phase 6.

---

## Что НЕ делается

- **Не создаётся** полный pre-flight (GLiNER2.5-Decide, NLI, внешние CLI, `schema_version`, восстановительные действия) — Phase 6 (`06-01`).
- **Не создаётся** `ResourceMonitor` — Phase 6 (`06-04`).
- **Не создаётся** `OverlayBlocker` — Phase 6 (`06-06`).
- **Не создаётся** `PendingOperationsService` — Phase 6 (`06-03`).
- **Не создаётся** `SettingsView` — Phase 14 (`14-03`).
- **Не создаётся** переключатель языка в UI — Phase 14 (`14-02`).
- **Не создаются** промпты задач, кроме `dialog.md` — по мере разработки.
- **Не создаются** `@Tool`-наборы и retrieval-инструменты — Phase 1+.
- **Не создаётся** диалог с LLM (формат чата, стриминг, история) — `00-07`, Phase 1+.
- **Не создаётся** `EmbeddingModel` — Phase 2 (`02-03`).
- **Не создаются** `ChatClient`-бины, кроме `dialogChatClient` — Phase 1+.
- **Не создаётся** запись в `messages` и `chat_memory` — Phase 1.

---

## Примечания и риски

**Риск 1. Spring AI автоконфигурация.** `spring.ai.chat.client.enabled=false` — критично для ручного создания `ChatClient`. Если эта настройка не сработает (например, имя изменится в новой версии Spring AI) — Spring создаст свой `ChatClient` и мы получим конфликт бинов. Проверить в spike `00-08`; при необходимости — использовать `@ConditionalOnMissingBean` в нашем `ChatClientConfig`.

**Риск 2. Проверка моделей.** Наличие модели `qwen2.5:14b-instruct` в Ollama проверяется через `GET /api/tags`. Если Ollama использует другой endpoint в новой версии — проверить в spike `00-08`. Fallback: ping chat-endpoint с пустым запросом (может дать ошибку, но покажет, что модель установлена).

**Риск 3. Splash + DI.** Splash — `@Component`; но `MainWindow` должен открываться только после успешного pre-flight. Порядок событий: splash открывается первым, публикует `StageReadyEvent` **только при успехе**. Проверить, что `MainWindow` не подписан на что-то другое.

**Риск 4. i18n и `Locale`.** `Locale.getDefault()` может возвращать неожиданный язык. **Правило:** явная настройка `remembrancer.locale` в `application.yml` (default `ru`). При отсутствии — `ru`.

**Риск 5. Промпты-шаблоны.** Если в `src/main/resources/prompts-templates/` нет шаблона для задачи, но задача уже используется — WARN и дефолт в коде. Если шаблон есть, но файл в workspace существует — не перезаписывать (D-A3).

**Риск 6. Критичность LLM в pre-flight.** На этом шаге LLM — критичная проверка (FR-PF-01). Но `remembrancer.reflection.enabled=false` мог бы допустить работу без LLM? Нет: диалог требует LLM. Значит LLM критична всегда. NLI критична только при `reflection.enabled=true` — Phase 6.

**Риск 7. Диагностический экран — часть UI.** `DiagnosticScreen` — это отдельное JavaFX-окно (или `Scene` в том же `Stage`). На этом шаге — отдельный `Stage`; при желании — заменить на `Scene`-переключение. Простая реализация — отдельный `Stage`.

**Риск 8. Async pre-flight.** `StartupChecker.check()` блокирующий. Запуск в фоновом потоке обязателен — иначе UI замирает. **Правило:** splash использует `ExecutorService`, обновления UI — только через `Platform.runLater`.

**Spike (шаг `00-08`) проверяет:**

- Доступность Spring AI Ollama starter и автоконфигурацию `ChatModel`.
- Работу `spring.ai.chat.client.enabled=false`.
- Endpoint `/api/tags` у Ollama.

**Если spike падает** — скорректировать `application.yml` или способ создания `ChatModel`/`ChatClient`.

---

## Связанные шаги

- **Предыдущий:** `00-05-concurrency.md` — writer-pool, read-pool, `ConcurrencyGuard`.
- **Следующий:** `00-07-chat-form.md` — чат-форма с реальным вызовом LLM.
- **Разблокирует:** `00-07`, Phase 1+ (реальный вызов LLM), Phase 6 (расширение pre-flight).