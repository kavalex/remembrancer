# ARCHITECTURE.md — Remembrancer

## 1. Область применения

Архитектура приложения: слои, компоненты, взаимодействие, реестр моделей, ключевые технические решения с обоснованиями.

**Карта документов:**

| Документ | Содержит |
|---|---|
| `ARCHITECTURE.md` | Как устроено, почему так, из чего состоит |
| `ENGINEERING.md` | Инженерные стандарты: слои и зависимости, идиомы Spring Boot, Lombok, качество |
| `CONCEPT.md` | Общее видение и принципы |
| `REQUIREMENTS.md` | Что должно быть (FR/NFR) |
| `DATA_MODEL.md` | Точные схемы, форматы, поля |
| `WORKFLOWS.md` | Пошаговые сценарии поведения |
| `ROADMAP.md` | Фазы и порядок реализации |
| `INDEX.md` | Сводная таблица шагов (108) |
| `GLOSSARY.md` | Определения терминов |
| `DECISIONS.md` | Реестр принятых решений (D-*) |
| `INVARIANTS.md` | Инварианты проекта (I-*) |
| `README.md` | Установка, команды |

Документ описывает архитектуру на уровне «достаточно, чтобы понять, куда встраивается задача и какие у неё границы». Точные данные — в `DATA_MODEL`. Пошаговые сценарии — в `WORKFLOWS`. Обоснования решений — в `DECISIONS`. Инварианты — в `INVARIANTS`.

**Правило ссылок.** `ARCHITECTURE.md` — владелец задач (§5), сервисов (§6), `@Tool`-наборов (§4). Downstream-документы ссылаются на разделы `ARCHITECTURE` по номеру. При конфликте: `DECISIONS` → `INVARIANTS` → `DATA_MODEL` → `ARCHITECTURE` → `REQUIREMENTS`.

---

## 2. Общая схема

**Слои (сверху вниз):**

1. **UI (JavaFX)** — представление и ввод пользователя.
2. **Оркестратор (Spring Boot 4.x + Spring AI)** — маршрутизация задач, вызов LLM, регистрация `@Tool`.
3. **Задачи (Tasks)** — атомарные операции с чётким контрактом.
4. **Сервисы (Services)** — переиспользуемая бизнес-логика.
5. **Хранилище** — SQLite (`remembrancer.db`), файловая система (архивы, промпты, generated, логи).
6. **Специализированные слои:**
   - **LLM** — Ollama (по умолчанию) или облако.
   - **NLI (ONNX Runtime)** — детекция противоречий.
   - **Decision** — встроенные Spring AI advisors + правила + основная LLM (D-DECISION-SCOPE).
   - **Media** — PlantUML (диаграммы), JFreeChart (графики), изображения.
   - **Voice** — STT/TTS через `SpeechEngineRegistry`; Whisper и Voices — встроенные движки (`BUILTIN`), сторонние подключаются плагином.
   - **Web** — Web Search, URL Fetch (нативно на Java).
   - **External** — запуск CLI-инструментов.
   - **Plugin** — рантайм расширений и контракты `plugin.api` (`§27`).

**Поток управления:**

```
UI → Оркестратор → Задачи → Сервисы → Репозитории → SQLite
                              ↓
         LLM / NLI / Media / Voice / Web / External
```

UI вызывает оркестратор напрямую через Java-методы. Оркестратор координирует задачи и сервисы. Задачи обращаются к специализированным слоям. Сервисы читают и пишут через репозитории.

**Базовые принципы:**

1. **Всё в SQLite.** Все структурированные и курируемые данные — в `remembrancer.db`. Файлами остаются только архивы (ZIP), промпты, сгенерированные медиа и логи (D-ALL-IN-SQLITE).
2. **Fail-fast.** Функциональные сбои → ERROR + явное сообщение в UI. Fallback не используется. WARN — только для ресурсов (RAM, диск, устаревшие знания) (D-FAIL-FAST).
3. **Single writer.** Запись сериализуется через writer-pool; UI блокируется оверлеем **только при `processing.step ∈ {archive, summarize, persist}`** (D-CONCURRENCY, D-REFLECTION-NON-BLOCKING-UI, I-23).

**MCP не используется.** Web Search, URL Fetch, календарь, файлы, время, мониторинг — нативно на Java (D-F7).

---

## 3. UI-слой (JavaFX)

**Назначение:** нативное оконное приложение для всех взаимодействий пользователя.

**Компоненты:**

| Компонент | Ответственность |
|---|---|
| `MainWindow` | Корневое окно, координация подкомпонентов |
| `SplashScreen` | Экран pre-flight check с прогрессом |
| `ChatView` | Чат: история, поле ввода, стриминг ответов, `ImageMessage` |
| `TopicTreeView` | Левая панель с деревом тем |
| `SummaryView` | Просмотр содержимого саммари |
| `ArtifactViewController` | Просмотр и управление артефактами |
| `BriefView` | Утренний бриф: конфликты, `reviews[]`, `self_stale[]`, `soul_proposals[]` |
| `SoulView` | Просмотр и применение предложений по душе |
| `ProfileView` | Просмотр профиля пользователя |
| `CalendarWindow` | Опциональное окно CalendarFX |
| `ExternalToolLogView` | Просмотр логов внешних инструментов |
| `StatusBar` | Состояние LLM, модель, количество отложенных операций, **шаг текущей операции** |
| `DiagnosticScreen` | Экран ошибок при провале pre-flight |
| `SettingsView` | Настройки: голос, язык, провайдер LLM |
| `CommandHandler` | Обработка слэш-команд (`/`) |
| `VoiceControl` | Push-to-talk «🎤», кнопка озвучки «🔊» |
| `ImageMessage` | Компонент `VBox` для отображения изображений |
| `MarkdownEditorDialog` | Диалоговое окно редактирования Markdown с live-превью |
| `OverlayBlocker` | Оверлей «Идёт обработка…», блокирует UI **только при `processing.step ∈ {archive, summarize, persist}`** (D-REFLECTION-NON-BLOCKING-UI, I-23) |
| `UiExtensionRegistry` | Реестр UI-расширений плагинов по слотам `UiSlot` (`MENU`, `SETTINGS_TAB`, `STATUS_ITEM`) (подготовка, §27) |
| `PluginMenuItems` | Пункты меню из `UiExtension` плагинов (слот `MENU`) (подготовка, §27) |
| `PluginSettingsTabs` | Вкладки настроек плагинов (слот `SETTINGS_TAB`) (подготовка, §27) |
| `PluginStatusItems` | Элементы статус-бара плагинов (слот `STATUS_ITEM`) (подготовка, §27) |

**Ключевые решения:**

- **Обновление из фоновых потоков** — только через `Platform.runLater`.
- **Стриминг** — инкрементальное обновление `TextArea` по мере генерации токенов.
- **Мультиязычность (i18n)** — все строки в `ResourceBundle` (`messages_ru.properties`, `messages_en.properties`). Русский — по умолчанию. Добавление языка — новый `.properties` без изменений кода. **Закладывается в Phase 0 (шаг `00-06`); полируется в Phase 14 (шаг `14-02`)** (см. `REQUIREMENTS §2.19`, `FR-I18N-01`).
- **Открытие файлов** — через `ExternalEditorService` (системные `xdg-open` / `open` / `start`). Только для файлов в рабочей директории.
- **Дерево тем** — `TreeView` с кастомными ячейками, выделение L3 сверху.
- **UI-редактор** (`MarkdownEditorDialog`) — RichTextFX (редактор) + commonmark (парсер) + WebView (live-превью). Открывается для души, профиля, знаний, артефактов и **саммари (включая L3)**. Сохранение — через `EditService` (D-UI-EDITOR, D-EDIT-SERVICE-SUMMARY).
- **Блокировка UI** — оверлей `OverlayBlocker` активируется **только при `processing.step ∈ {archive, summarize, persist}`** (D-REFLECTION-NON-BLOCKING-UI, I-23). Во время рефлексии UI остаётся доступным; прогресс — в статус-баре.

**Границы:** UI не содержит бизнес-логики. Любая операция — вызов оркестратора или `EditService` (для правок).

---

## 4. Оркестратор (Spring AI)

**Назначение:** маршрутизация задач, управление вызовами LLM, регистрация `@Tool`-методов.

**Компоненты:**

- `ChatClient` — по одному на задачу. **Разные наборы `@Tool`** для разных задач (D-D4).
- `@Tool`-методы — callable-функции для LLM (retrieval, calendar, external и т.д.).
- `ChatMemory` — контекст текущей сессии (Spring AI JDBC).
- **`ToolSearchToolCallingAdvisor`** — встроенный recursive advisor для tool selection. Экономия токенов 34–64% (D-TOOL-SELECTION-SPRING-AI).
- **`ToolCallingAdvisor` + `ToolExecutionEligibilityChecker`** — встроенный gate tool calls (D-DECISION-SCOPE).

**Наборы `@Tool` по задачам:**

| Задача | Набор |
|---|---|
| `dialog` | Полный: retrieval, calendar, external, knowledge, profile, soul, artifact, image, diagram, chart, web, edit |
| `summarize` | Без `@Tool` |
| `greeting-router` | Без `@Tool` |
| `reflection-l1/l2`, `l3-generation` | Без `@Tool` |
| `user-reflection`, `soul-reflection` | Без `@Tool` |
| `artifact-save` | `saveArtifact` |

**Ключевое решение:** `spring.ai.chat.client.enabled=false`. Бины `ChatClient` создаются вручную. Причина: Spring AI не поддерживает автоконфигурацию нескольких `ChatClient.Builder`.

**Пример конфигурации:**

```java
@Configuration
public class ChatClientConfig {

    @Bean
    public ChatClient dialogChatClient(ChatModel model,
                                       SoulRepository soul,
                                       UserProfileRepository profile,
                                       DialogTools dialogTools) {
        return ChatClient.builder(model)
            .defaultSystem(buildSystemPrompt(soul, profile))
            .defaultTools(dialogTools.toArray())
            .build();
    }

    @Bean
    public ChatClient summarizeChatClient(ChatModel model) {
        return ChatClient.builder(model)
            .defaultSystem(buildSummarizePrompt())
            .build();
    }
}
```

**Границы:** оркестратор не выполняет бизнес-логику. Он маршрутизирует задачи и предоставляет `@Tool`.

---

## 5. Задачи (Tasks)

**Назначение:** атомарные операции с чётким контрактом (вход/выход).

| Задача | Вход | Выход | Модель |
|---|---|---|---|
| `dialog` | Сообщение + контекст | Стриминговый ответ | qwen2.5:14b-instruct |
| `summarize` | Транскрипт диалога | JSON (саммари) | qwen2.5:7b-instruct |
| `raw-persist` | Сообщение | Запись в `messages` | — |
| `greeting-router` | Первое сообщение | Список тем для выбора | — (без LLM, Phase 4 — эмбеддинги) |
| `reflection-l1` | Саммари темы | Флаги `contradicts` | qwen2.5:14b + NLI |
| `reflection-l2` | Саммари разных тем | Флаги `contradicts` | qwen2.5:14b + NLI |
| `l3-generation` | Все saved L1/L2 темы | L3 в `summaries` | qwen2.5:14b-instruct |
| `user-reflection` | Диалоги за 7 дней | Запись в `user_profile` | qwen2.5:14b-instruct |
| `soul-reflection` | Профиль + диалоги | Записи в `soul_proposals` | qwen2.5:14b-instruct |
| `artifact-save` | Запрос пользователя | Запись в `artifacts` | qwen2.5:7b-instruct |
| `knowledge-check` | `review_after`, `commit_hash` | `reviews[]`, `self_stale[]` | — (без LLM) |
| `diagram-render` | PlantUML-код | SVG → `ImageMessage` | PlantUML (Java) |
| `chart-render` | JFreeChart-спецификация | SVG/PNG → `ImageMessage` | JFreeChart (Java) |
| `voice-stt` | Аудио | Текст | `SpeechToTextEngine` (Whisper BUILTIN) |
| `voice-tts` | Текст | Аудио | `TextToSpeechEngine` (Voices BUILTIN) |

**Особенности:**
- Задачи не хранят состояние — оно в сервисах и репозиториях.
- Каждая задача идемпотентна или спроектирована для безопасного повторного вызова (I-27).
- Ошибки пробрасываются в оркестратор; оркестратор решает (показать, отложить в очередь, упасть).
- **`dialog` не ставится в очередь** при сбое LLM (D-DIALOG-NO-QUEUE, I-22). Тип `dialog` в `pending_operations` не используется.

---

## 6. Сервисы (Services)

**Назначение:** переиспользуемая бизнес-логика.

### 6.1 Группа «Память и поиск»

- **SummaryRepository** — CRUD саммари, FTS5-индекс.
- **SessionRepository** — метаданные сессий.
- **MessagesRepository** — реплики.
- **PendingOperationsRepository** — очередь операций.
- **EmbeddingRepository** — работа с `vec_embeddings`. Правило `upsert`: `DELETE` по `(scope, entity_id)` перед `INSERT` (D-VEC-UNIQUE-LOGICAL-KEY, I-13).
- **SearchService** — движок поиска: RRF (FTS5 + vector) для саммари, cosine для знаний/артефактов, merge по приоритету knowledge > summary > artifact (I-19).
- **RetrievalService** — обёртка для LLM. `@Tool`: `listSummaries`, `readSummary`, `getL3`, `listArtifacts`, `readArtifact`, `listKnowledge`, `readKnowledge`, `getProfile`, `searchMemory`, `searchTopicMemory`.
  - **Регистрация в `dialogChatClient`** (D-D4). Отдельные `@Tool` регистрируются по мере появления сущностей:
    - `@Tool listSummaries`, `@Tool readSummary` — Phase 2 (`02-06`).
    - `@Tool listArtifacts`, `@Tool readArtifact` — Phase 5 (`05-01`).
    - `@Tool listKnowledge`, `@Tool readKnowledge` — Phase 5 (`05-05`).
    - **`@Tool getProfile` — Phase 5 (`05-05`, вместе с knowledge-инструментами); полные данные профиля доступны для retrieval раньше, чем `UserProfileService` из Phase 7** (D-D1). Профиль читается из seed-строки `user_profile` (`id=1`, создана Flyway Phase 0).
    - **`@Tool getL3` — Phase 8 (`08-04`), после появления L3 (`08-02`)**.
    - `@Tool searchMemory`, `@Tool searchTopicMemory` — Phase 4 (`04-05`).
- **BriefService** — формирование утреннего брифа.
- **L3Generator** — генерация L3: `UPDATE summaries`, инкремент `revision`, обновление `content_hash`, запись в `l3_history` (`{topic_id, revision, updated_at, content_hash}`, D-L3-REVISION-HISTORY).

### 6.2 Группа «Рефлексия»

- **ReflectionService** — L1 (внутри темы, Phase 7) и **L2 (между темами, Phase 10)**: эмбеддинг-фильтр + NLI. Запись `contradicts`. **L2 выделена в отдельную Phase 10** (cross-topic: группировка по тегам, счётчики `cross_topic_pairs_checked`, `cross_topic_contradictions`) — не блокирует Phase 7 (D-F8).
- **UserProfileService** — работа с таблицей `user_profile`, сжатая версия для контекста.
- **SoulService** — работа с таблицами `soul` и `soul_proposals`. Историю версий не хранит (D-E4).
- **KnowledgeCheckService** — `review_after` и git-check категории `self`.

### 6.3 Группа «Хранение»

- **TopicRepository** — темы.
- **KnowledgeRepository** — CRUD знаний, `refresh`, `promotion`.
- **ArtifactRepository** — CRUD артефактов.
- **SoulRepository**, **UserProfileRepository** — душа и профиль. Seed-строки (`id=1`) создаются Flyway Phase 0 (см. §7).
- **CalendarRepository** — события. Валидация `end ≥ start`, `repeat_until ≥ start` при записи (D-CALENDAR-VALIDATION, I-7).
- **BriefRepository** — брифы.
- **ReflectionRunRepository** — история рефлексий; `addResolution()` через `UPDATE reflection_runs SET resolutions = ...` (D-RESOLUTIONS-UPDATE); `l3_history`.
- **SoulProposalRepository** — предложения по душе.
- **KnowledgeInitializer** — первичная инициализация таблицы `knowledge` (включая категорию `self`) из hardcoded шаблонов (D-F5, I-33). **Не пересобирает существующее.** Вне git — `commit_hash = NULL` (D-COMMIT-HASH-NULLABLE). Выполняется в pre-flight при первом запуске.
- **ArchiveService** — генерация ZIP из `messages` при завершении сессии.
- **EditService** — единая точка сохранения правок (**душа, профиль, знания, артефакты, саммари**). Транзакция + пересчёт эмбеддинга для знаний/артефактов. Для души — `version++`. Для L3-саммари — `revision++`, `content_hash`, запись в `l3_history` (D-EDIT-SERVICE-SUMMARY, I-16, I-17). **Полный контракт реализуется в Phase 5 (`05-09`), включая L3-ветку; L3-ветка тестируется end-to-end в Phase 8 (`08-04`)** после появления L3 (`08-02`) — до этого момента L3-саммари не существует.

### 6.4 Группа «Внешние взаимодействия»

- **GreetingService** — приветствие после завершения сессии (подтверждение/саммари).
- **ExternalToolService** — запуск CLI: cwd, env whitelist, stdout-лимит, result-marker.
- **WebSearchService** — DuckDuckGo.
- **UrlFetchService** — `HttpClient` + `jsoup`. Защита через `MediaFetcher` (D-SSRF-SPRING-AI, I-30).

### 6.5 Группа «Инфраструктура»

- **StartupChecker** — pre-flight. **Критичные:** LLM, модели, workspace, SQLite, `sqlite-vec`; **NLI — критичная, если `remembrancer.reflection.enabled=true`** (D-NLI-CRITICAL-IF-REFLECTION, I-24). Внешние CLI — условная (если whitelist не пуст).
  - **Seed-строки `soul` и `user_profile`** (`id=1`) создаются Flyway-миграцией Phase 0 (см. §7). StartupChecker их **не создаёт** штатно — только **проверяет наличие** и восстанавливает дефолт, если строка удалена внешним вмешательством (fallback `D-F6`).
- **ResourceMonitor** — фоновая проверка LLM (раз в 30 сек).
- **PendingOperationsService** — очередь операций, auto-retry. `attempts` с 1; `failed` после 4 (D-E8, I-4, I-25, I-26).
- **TopicRouter** — тема первого сообщения: возвращает текущую тему либо список активных тем для выбора (Phase 4 добавит авто-выбор по эмбеддингам).
- **ConfidenceService** — оценка надёжности ответа LLM-судьёй (`judgeAnswerChatClient`), сравнение с порогом.
- **JudgeService** — единая точка вызова модели-судьи: input guardrail и confidence gating.
- **DiagramService** — PlantUML → SVG (ELK layout, встроенный, D-PLANTUML-ELK).
- **ChartService** — JFreeChart → SVG (через JFreeSVG) / PNG.
- **VoiceService** — распознавание и синтез через `SpeechEngineRegistry`; открывает аудиоустройства только `AudioService` (D-PLUGIN-AUDIO-IN-CORE, I-51).
- **ImageService** — валидация: whitelist директорий/расширений, лимит 10 МБ. **Использует `FileAccessValidator`** (D-LOCAL-PATH-VALIDATOR, I-29).
- **ExternalEditorService** — открытие файлов в системном редакторе.
- **ConcurrencyGuard** — захват writer-lock, управление `processing` (D-CONCURRENCY).
- **FileAccessValidator** — валидация локальных файловых путей из result-marker и `@Tool showImage`: whitelist директорий (`workspace/`, `~/Downloads/`, `/tmp/`), whitelist расширений (`png`, `jpg`, `jpeg`, `gif`, `webp`, `svg`), лимит 10 МБ (D-LOCAL-PATH-VALIDATOR, I-29). Не применяется к URL.

**Границы:** сервисы не зависят друг от друга напрямую — только через репозитории и интерфейсы. Взаимодействие с UI — только через оркестратор или `EditService`.

---

## 7. Хранилище

**Принцип:** всё структурированное и курируемое — в SQLite. Файлами остаются только архивы, промпты, generated и логи (D-ALL-IN-SQLITE).

**SQLite (`workspace/remembrancer.db`):**
- `messages`, `sessions`, `summaries`, `summaries_fts`.
- `topics`, `knowledge`, `artifacts`.
- `soul`, `user_profile`, `soul_proposals`.
- `calendar_events`.
- `pending_briefs`, `reflection_runs`.
- `pending_operations`, `processing`.
- `chat_memory`.
- `schema_version`.
- `vec_embeddings` — единая виртуальная таблица (`vec0`).

**Файловая система:**
- `archives/YYYY-MM-DD/session-<id>.zip` — холодный бэкап.
- `prompts/<task>.md` — пользовательские промпты.
- `generated/diagrams/`, `generated/charts/`, `generated/images/` — выход PlantUML, JFreeChart, изображения.
- `scratch/` — зона пользователя, приложение не пишет.
- `logs/` — `app.log`, `external/`.

**Инициализация схемы SQLite:** Flyway с Phase 0 для **всех таблиц, включая `chat_memory`** (D-FLYWAY-CHAT-MEMORY, D-CHAT-MEMORY-SCHEMA-LOCK). Spring AI — `initialize-schema=never`.

**Seed-строки:** Flyway-миграция Phase 0 создаёт начальные строки в single-row таблицах `soul` (`id=1`) и `user_profile` (`id=1`) (D-ALL-IN-SQLITE, D-FLYWAY-CHAT-MEMORY). Это позволяет `EditService` править душу и профиль в Phase 5 без явного INSERT и обеспечивает `@Tool getProfile` доступ к профилю с момента его регистрации. StartupChecker (D-F6) только проверяет наличие и восстанавливает дефолт при внешнем удалении.

**Загрузка `sqlite-vec`** (D-SQLITE-VEC-EXTENSION): через `SQLiteConnection.enableLoadExtension(true)` и `SELECT load_extension("vec0")`. Native-библиотеки — в `app/native/` при упаковке.

**Миграции `vec_embeddings`** (D-VEC0-ALTER-DESTRUCTIVE): `vec0` не поддерживает `ALTER`. Изменение схемы — только `DROP` / `CREATE VIRTUAL TABLE` / re-embed. Выполняется **только при явной смене модели эмбеддингов**.

**Точные схемы, поля, форматы** — в `DATA_MODEL.md`.

---

## 8. Конкурентность

**Принцип:** один писатель, много читателей (D-CONCURRENCY).

- **Writer-pool:** HikariCP с `maximumPoolSize=1`. Все записи сериализуются.
- **Read-pool:** HikariCP с `maximumPoolSize=4–8`. Concurrent reads.
- **PRAGMA** через `connection-init-sql`: `journal_mode=WAL`, `busy_timeout=5000`, `synchronous=NORMAL`, `foreign_keys=ON`.
- **`ConcurrencyGuard`** — сервис, захватывающий writer-lock. Все операции записи проходят через него (I-20).
- **UI-блокировка** (D-REFLECTION-NON-BLOCKING-UI, I-23):
  - `OverlayBlocker` активируется **только при `processing.step ∈ {archive, summarize, persist}`**.
  - Шаги `reflect-L1`, `reflect-L2`, `reflect-L3`, `reflect-user`, `reflect-soul`, `reflect-knowledge` — UI остаётся доступным; статус в статус-баре.
- **Retry-операции** (`pending_operations`) не блокируют UI, но используют writer-pool.

**Почему:** `busy_timeout` в одиночку не решает проблему гонок. Single-writer pool устраняет её на уровне пула, не требуя ручных блокировок в коде.

---

## 9. LLM-слой

**Назначение:** локальный инференс по умолчанию; облачные — опционально.

| Провайдер | Когда |
|---|---|
| Ollama | По умолчанию (локально) |
| OpenAI | Облако, опционально |
| Anthropic | Облако, опционально |

**Ключевое решение:** `ChatClient` абстрагирован от провайдера. Смена — одна настройка `remembrancer.llm.provider`, без перекомпиляции и без смены стартера Spring AI (D-A6).

**Особенности:**
- `num-ctx: 16384` — достаточно для lazy retrieval (2–3K токенов).
- NLI, Whisper, Voices **остаются локальными** всегда.
- **Эмбеддинги всегда локальные** (`nomic-embed-text`, 768). Облачные LLM используются только для генерации текста и не влияют на `vec_embeddings` (D-EMBEDDINGS-LOCAL-ONLY, I-14, I-41).

**Границы:** LLM-слой не знает о бизнес-логике. Получает промпт и `@Tool`-определения, возвращает ответ или стрим.

---

## 10. NLI-слой (ONNX Runtime)

**Назначение:** детекция противоречий между саммари.

**Модель:** `cointegrated/rubert-base-cased-nli-threeway`.

**Интеграция:** ONNX Runtime для Java — без Python-сервиса.

**Классификация:** `entailment` / `contradiction` / `neutral`.

**Почему NLI, а не LLM:** LLM склонна к «bias towards earlier evidence». NLI даёт точную классификацию без генерации.

**Pre-flight** (D-NLI-CRITICAL-IF-REFLECTION, I-24):
- При `remembrancer.reflection.enabled=true` (default) — **критичная** проверка.
- При `remembrancer.reflection.enabled=false` — не проверяется.
- Заменяет D-NLI-NOT-CRITICAL.

**Fail-fast:** NLI недоступна при запущенной рефлексии → вся рефлексия падает с `failed_reason` в брифе (D-NO-FALLBACK-REFLECTION, I-21).

---

## 11. Decision-слой

**Назначение:** быстрые типизированные решения там, где генеративная LLM избыточна. 10 точек распределены по четырём механизмам (D-DECISION-SCOPE).

| № | Точка | Механизм |
|---|---|---|
| 1 | greeting-router | Эмбеддинги (`nomic-embed-text`, cosine по темам) — Phase 4 |
| 2 | gate tool calls | Spring AI (`ToolCallingAdvisor` + `ToolExecutionEligibilityChecker`) |
| 3 | model router | Основная LLM (`@Tool selectModel`) |
| 4 | tool selection | Spring AI (`ToolSearchToolCallingAdvisor`) |
| 5 | judge | Основная LLM |
| 6 | queue prioritization | Правила |
| 7 | reflection check | Правила |
| 8 | RAG post-processor | Основная LLM + RRF/cosine |
| 9 | input guardrails | Правила + LLM-судья (Spring AI advisors) |
| 10 | confidence gating | LLM-судья (пост-обработка) |

**Историческое решение.** До аудита фазы 03 точки 1, 9, 10 обслуживала локальная классификационная модель GLiNER2.5-Decide. Она удалена (D-GLINER-RETIRED): 872 МБ артефакта, ~2.7 ГБ RSS, обучение на английском тексте при русскоязычном продукте, лимит 512 токенов и неоправданная цена на фоне трёх точек. Замена по точкам: 1 — эмбеддинги (дешевле, без лимита длины, мультиязычно, `topics.embedding` уже спроектирован); 9 — детерминированные правила + LLM-судья; 10 — LLM-судья.

### 11.1 Guardrails и confidence (D-GUARDRAILS-IN-CHAIN)

**Input guardrails (точка №9)** — два советника `ChatClient` в цепочке, до вызова модели:

| Советник | Порядок | Что делает |
|---|---|---|
| `RulesGuardAdvisor` | `HIGHEST_PRECEDENCE + 100` | Детерминированно: пустой ввод, превышение `remembrancer.guardrails.max-length`, стоп-фразы из `remembrancer.guardrails.denylist` |
| `LlmJudgeGuardAdvisor` | `HIGHEST_PRECEDENCE + 150` | LLM-судья (`judgeInputChatClient`): смысловые случаи, которые правилами не описать; отключается `remembrancer.judge.input-guard-enabled=false` |

Советники реализуют `CallAdvisor` и `StreamAdvisor` напрямую (не `BaseAdvisor`: тот не умеет прерывать цепочку и оборачивает ошибки стрима). Отказ — `GuardrailDeniedException` без вызова `chain.nextCall()/nextStream()`, поэтому модель не вызывается, токены не тратятся, а запрос не попадает в историю диалога (оба советника снаружи `MessageChatMemoryAdvisor`, чей порядок `HIGHEST_PRECEDENCE + 200`).

Отклонённая реплика не сохраняется как ответ ассистента: `ChatStreamCoordinator.onStreamError` распознаёт `GuardrailDeniedException`, показывает сообщение `guard.deny` и не пишет ответ в БД.

**Confidence gating (точка №10)** — пост-обработка на `chatExecutor` после завершения стрима: `ConfidenceService.isLowConfidence(вопрос, ответ)` вызывает LLM-судью, сравнивает `score` с `remembrancer.confidence.threshold` и при низком значении показывает пометку `confidence.low`. Ответ при этом не блокируется и не удаляется; сбой судьи логируется и не ломает UX.

**Почему не параллельно с генерацией.** Параллельный запуск guardrails существовал только чтобы скрыть 385 мс инференса GLiNER. С правилами и LLM-судьёй он давал бы гонки и сжигал токены на заведомо отклонённых запросах, поэтому D-GLINER-PARALLEL-GUARDRAILS отменено.

### 11.2 Spring AI встроенные

- `ToolSearchToolCallingAdvisor` — tool selection через recursive search. Экономия 34–64%.
- `ToolCallingAdvisor` + `ToolExecutionEligibilityChecker` — gate tool calls.

### 11.3 Правила и основная LLM

- **Правила:** queue prioritization, reflection check — детерминированные проверки без ML.
- **Основная LLM:** judge, RAG post-processor, model router.

---

## 12. Media-слой

### 12.1 Диаграммы (PlantUML)

**Цепочка:** LLM генерирует PlantUML-код → `@Tool generateDiagram(code)` → PlantUML (Java) → SVG → `ImageMessage`.

**Layout:** ELK (Eclipse Layout Kernel), **встроенный** в `plantuml.jar` с версии 1.2024.6. Graphviz не требуется (D-PLANTUML-ELK). Проверено spike в Phase 0 (D-SPIKE-EXTERNAL-DEPS).

**Поддерживаемые типы:** sequence, activity, gantt, mindmap. Class/component — с пометкой о возможных артефактах раскладки.

**Хранение:** SVG в `workspace/generated/diagrams/`.

**Failure modes:**
- **Инфраструктурный** (PlantUML не загрузился) → ERROR в UI.
- **Per-diagram** (невалидный код от LLM) → показать код как код-блок с пометкой.

### 12.2 Графики (JFreeChart)

**Цепочка:** LLM формирует спецификацию → `@Tool generateChart(spec)` → JFreeChart → SVG (через JFreeSVG) / PNG → `ImageMessage`.

**Хранение:** SVG/PNG в `workspace/generated/charts/`.

**Почему JFreeChart, а не JavaFX Chart:** JavaFX Chart не поддерживает экспорт в SVG и headless-рендеринг.

### 12.3 Изображения

**Компонент:** `ImageMessage` — JavaFX `VBox` с `Label` и `ImageView`.

**Валидация через `FileAccessValidator`** (D-LOCAL-PATH-VALIDATOR, I-29):
- Whitelist директорий: `workspace/`, `~/Downloads/`, `/tmp/`.
- Whitelist расширений: `png`, `jpg`, `jpeg`, `gif`, `webp`, `svg`.
- Лимит размера — 10 МБ.

**Интеграция с result-marker:** `<result type="image" path="..."/>` → автопоказ.

---

## 13. Voice-слой

**Принцип: движок — расширение, звук — ядро.** Распознавание и синтез подключены через
`SpeechEngineRegistry` (`services/voice/`), а не напрямую к библиотекам. Встроенные Whisper и
Voices регистрируются тем же SPI с `source = BUILTIN` (D-PLUGIN-BUILTIN-SOURCE), поэтому
сторонний движок не создаёт второй ветки поведения.

**Границы** (D-PLUGIN-AUDIO-IN-CORE, I-51):
- `AudioService` (`javax.sound.sampled`) — единственное место, где открываются микрофон и
  динамики: захват 16 кГц моно, воспроизведение, ресемплинг, таймаут, отмена.
- Движок получает `AudioClip` (read-only `ByteBuffer` + параметры формата) и возвращает
  `Transcript` (STT) либо `AudioClip` (TTS). Ни устройств, ни файловых путей в контракте нет.
- Два интерфейса, а не один: `availableVoices()` есть только у синтеза; общим остаётся
  `supportedLanguages()`.

**Встроенные движки:**
- STT — Whisper JNI (`GiviMAD/whisper-jni`, модель `ggml-base`).
- TTS — Voices (ONNX Runtime).

**Региональные модели — данные, не код** (D-PLUGIN-MODELS-AS-DATA): файлы в
`models/stt/<engine>/` и `models/tts/<engine>/`, роль `MODELS` — в профиль не входят, при старте
не создаются, скачиваются по требованию. Свой движок ставится плагином (JAR в `plugins/`).
Разрешение движка: выбранный в настройках → встроенный по умолчанию → ошибка с инструкцией.

**UI:**
- «🎤» — push-to-talk (удержание).
- «🔊» — озвучка реплики; кэш синтеза — `generated/tts/` (роль `DERIVED`).
- Индикаторы: «Слушаю…» → «Распознаю…» → «Думаю…» → «Говорю…» (D-VOICE-INDICATORS-ORDER).

**Настройки** (`remembrancer.voice.*`, `workspace/config/remembrancer.yml`): движок, модель
(включая региональную), язык, голос, скорость.

**jpackage** (D-WHISPER-JPACKAGE):
- Native-библиотеки извлекаются из JAR при сборке, упаковываются в `app/native/`.
- Загрузка через `System.load()` с абсолютным путём (или `-Djna.library.path`).
- `whisper-jni` — `runtimeOnly`, не shaded.
- Совместимость с Java 25+ подтверждена (проверено spike в Phase 0, D-SPIKE-EXTERNAL-DEPS).
- **Smoke-тест упакованного образа** (проверка загрузки Whisper native lib в jpackage-сборке) выполняется в **Phase 13 (`13-05`)**, не в Phase 18. Phase 18 завершается работающим Whisper в dev-режиме; Phase 13 упаковывает и верифицирует упакованный образ. Зависимость Phase 13 → Phase 18 — односторонняя.

**Совместимость:**
- **Windows:** встроенный Whisper требует AVX2/FMA/F16C; требования стороннего движка
  объявляет сам плагин в `EngineCapabilities` (NFR-C-04).
- **macOS (ARM/Intel) и Linux:** без ограничений.

**LLM не участвует в STT/TTS** — это отдельные модели.

---

## 14. Web-слой

**Принцип:** MCP **не используется** (D-F7). Всё нативно на Java.

- `WebSearchService` — `@Tool webSearch(query)` через DuckDuckGo HTML-эндпоинт. Топ-5.
- `UrlFetchService` — `@Tool fetchUrl(url)` через `HttpClient` + `jsoup`. Лимит 50 000 символов.

**Защита от SSRF:** `MediaFetcher` из Spring AI с `SsrfSafeDnsResolver` (проверка на уровне DNS при `connect`). Покрывает DNS rebinding, редиректы, IPv4/IPv6, внутренние диапазоны (D-SSRF-SPRING-AI, I-30).

**Область применения `MediaFetcher`:** только HTTP/URL. Для локальных файловых путей — `FileAccessValidator` (D-LOCAL-PATH-VALIDATOR, I-29).

**Rate limit:** 5 запросов/мин. **Лимит редиректов:** 5.

**Заменяет MCP-функции:** Filesystem, Memory, Time, System Monitor, Calendar, External Tools, Web Search, URL Fetch.

**Почему:** убирает барьер первого запуска (Python, Node.js, uvx), ускоряет работу, упрощает упаковку.

---

## 15. External-слой

**Назначение:** запуск внешних CLI-инструментов.

**Компоненты:** `ExternalToolService`, `ExternalTools`, `ExternalToolConfig`, `ExternalToolValidator`, `ExternalToolLogger`, `ExternalToolAuditService`, `ResultMarkerParser`, `FileAccessValidator`.

**Контракт запуска** (D-E9):
- **cwd** — параметр `@Tool`, дефолт `workspace/`.
- **env** — whitelist (`PATH`, `HOME`, `LANG`).
- **stdout** — лимит 1 МБ, усечение с пометкой.
- **Таймаут** — из конфигурации.

**Result-marker:** `<result path="..." type="image|text|log"/>`. stdout очищается от тегов. Проверка path:
- **URL** → `MediaFetcher` (Spring AI, D-SSRF-SPRING-AI, I-30).
- **локальный файл** → `FileAccessValidator` (whitelist директорий и расширений, лимит 10 МБ, D-LOCAL-PATH-VALIDATOR, I-29).

**Безопасность:**
- Параметры не передаются в shell напрямую.
- Проверка пути к исполняемому файлу.
- Таймаут.
- Логирование и аудит (`audit.jsonl`, I-31).
- Запрет интерпретаторов (`sh`, `bash`, `python`, `node`) в белом списке (NFR-S-03).

---

## 16. Слой знаний (Knowledge)

**Назначение:** курируемая база постоянной информации.

**Категории (enum):** `self`, `tool`, `repo`, `general` (D-C1).

**Scope:** `global` или `<topic_id>` (тематическое знание).

**Инициализация:** `KnowledgeInitializer` — **только первый запуск**. Записывает в таблицу `knowledge` структуру и категорию `self` из hardcoded шаблонов. При последующих запусках — только проверка существования (D-F5, I-33).

**Актуальность:**
- `review_after` — дата попадания в бриф `reviews[]`. Единственное поле проверки (нет `verified_at`, D-NO-VERIFIED-AT).
- `commit_hash` — только для категории `self`. Git-check в `reflect-knowledge`. **Вне git — NULL** (D-COMMIT-HASH-NULLABLE, I-8).
- `needs_review` — пометка пользователя (или автоматическая при HTTP-404).

**Команды:** `/knowledge add`, `/knowledge verify`, `/knowledge postpone`, `/knowledge refresh`, `/knowledge refresh self`, `/knowledge refresh all`, `/knowledge from`, `/knowledge open`.

**Ключевое решение:** знания **не участвуют** в L1/L2/L3, не имеют статусов `saved`/`on_clarification`, не меняются автоматически. Обновление — только по команде пользователя или через UI-редактор.

**Почему:** знания — внешние факты, проверенные пользователем. Автоматическая перезапись привела бы к дрейфу.

---

## 17. ChatMemory и архив

**Принцип:** контекст модели и архив диалога — разные сущности.

**ChatMemory:**
- Таблица `chat_memory` (Spring AI `JdbcChatMemoryRepository`).
- Создаётся Flyway при `initialize-schema=never` (D-FLYWAY-CHAT-MEMORY, D-CHAT-MEMORY-SCHEMA-LOCK).
- Содержит **только реплики** (роли `user` / `assistant`). Tool-calls, tool-responses, thinking не сохраняются (D-B1, I-15).
- `conversationId = session_id` (`session-<hex>`, D-B3).
- Очистка: при `/end` и `/new` (D-B2).

**Архив:**
- Генерируется **из `messages`** при завершении сессии.
- Промежуточный `.jsonl.tmp` не используется (D-NO-TMP).
- Содержит `messages.json` и `metadata.json`.

**Правило разделения:**

| Тип данных | `messages` | Архив ZIP | `ChatMemory` | UI |
|---|---|---|---|---|
| `user.content` | ✅ | ✅ | ✅ | ✅ |
| `assistant.content` | ✅ | ✅ | ✅ | ✅ |
| `assistant.tool_calls` | ❌ | ❌ | ❌ | ✅ |
| `tool.tool_response` | ❌ | ❌ | ❌ | ✅ |
| `assistant.reasoning_content` | ❌ | ❌ | ❌ | ✅ |

**Почему:**
- Tool-calls не нужны ни в архиве, ни в контексте после перезапуска.
- При крахе контекст неполный — приемлемо для пет-проекта.
- Crash-сессия определяется по `sessions.ended_at IS NULL` (I-1).

---

## 18. Реестр моделей

| Задача | Ollama | Облако | temperature |
|---|---|---|---|
| dialog | qwen2.5:14b-instruct | gpt-4o | 0.7 |
| summarize | qwen2.5:7b-instruct | gpt-4o-mini | 0.1 |
| reflection-l1/l2 | qwen2.5:14b-instruct | gpt-4o | 0.3 |
| l3-generation | qwen2.5:14b-instruct | gpt-4o | 0.3 |
| user-reflection | qwen2.5:14b-instruct | gpt-4o | 0.5 |
| soul-reflection | qwen2.5:14b-instruct | gpt-4o | 0.3 |
| **embed** | **nomic-embed-text (всегда)** | — | — |
| NLI | rubert-base-cased-nli | — | ONNX |
| STT | Whisper ggml-base (BUILTIN) | — | JNI |
| TTS | Voices (BUILTIN) | — | ONNX |

**Правило** (D-EMBEDDINGS-LOCAL-ONLY, I-14, I-41): модель эмбеддингов **всегда локальная** (`nomic-embed-text`, 768). Облачные эмбеддинги (`text-embedding-3-small`) не используются — они несовместимы с `vec_embeddings float[768]` без разрушительной миграции (D-VEC0-ALTER-DESTRUCTIVE).

`qwen2.5:3b` не используется. Судья (guardrails, confidence) — `qwen2.5:7b-instruct` с температурой 0.0.

---

## 19. Ключевые технические решения

Полный реестр — в `DECISIONS.md`. Ниже — сводка с обоснованиями.

### 19.1 Нативное JavaFX-приложение
**Почему:** автономность (нет веб-сервера, браузера), упаковка через `jpackage` — JRE включён.

### 19.2 Отказ от MCP
**Почему:** убирает барьер первого запуска, ускоряет работу, упрощает упаковку (D-F7).

### 19.3 Всё в SQLite
**Почему:** атомарность (контент и эмбеддинг в одной транзакции), единая схема (Flyway), нет файловых миграций, нет рассинхронизации. Редактирование — через UI-редактор. Экспорт в markdown — опциональная команда (D-ALL-IN-SQLITE).

### 19.4 Pre-flight check
**Почему:** пользователь не должен натыкаться на ошибки в середине диалога.
**Что делает:** проверяет LLM, модели, workspace, SQLite, `sqlite-vec`, `processing`, `pending_operations`, версию схемы БД (таблица `schema_version`), душу, структуру БД.
**Критичные:** LLM, модели, workspace, SQLite, `sqlite-vec`, **NLI (при `remembrancer.reflection.enabled=true`)** (D-NLI-CRITICAL-IF-REFLECTION, I-24).
**Seed-строки** `soul` и `user_profile` (`id=1`) создаются Flyway Phase 0 (см. §7); StartupChecker только проверяет их наличие. **Не пересобирает** категорию `self` (D-F5, I-33).

### 19.5 Очередь отложенных операций
**attempts** с 1. **Backoff:** 1 мин → 5 → 15 → 1 час. **`failed`** после 4 попыток (D-E8, I-4, I-25, I-26). **Тип `dialog` не используется** (D-DIALOG-NO-QUEUE, I-22).

### 19.6 Календарь нативно на Java
`calendar_events` в БД + Spring Scheduler + ical4j (экспорт `.ics`) + CalendarFX (опционально). Догоняющие напоминания — окно 24 часа. Валидация `end ≥ start`, `repeat_until ≥ start` (D-CALENDAR-VALIDATION, I-7).

### 19.7 Душа не дрейфует
Изменение — только через `soul_proposals` + ручное подтверждение или UI-редактор (`/edit soul`, D-SOUL-EDIT-COMMAND). История версий не хранится (D-E4, I-32).

### 19.8 Артефакты отделены от саммари
Разные жизненные циклы. Promotion в знание через `@Tool promoteToKnowledge`.

### 19.9 Облачные LLM через одну настройку
`remembrancer.llm.provider: ollama | openai | anthropic` (D-A6). **Эмбеддинги всегда локальные** (D-EMBEDDINGS-LOCAL-ONLY).

### 19.10 Lazy retrieval
В контекст — только лёгкое (душа, сжатый профиль, L3, список саммари, оглавление знаний). Содержимое — через `@Tool`. Контекст 2–3K токенов.

### 19.11 Приоритет retrieval
knowledge > summary > artifact. RRF только для саммари (I-19).

### 19.12 Промпты в workspace
`workspace/prompts/<task>.md`. Правятся без пересборки (D-A3).

### 19.13 Fail-fast
Функциональные сбои → ERROR в UI. Fallback не используется. WARN — только для ресурсов (D-FAIL-FAST).

### 19.14 Диаграммы и графики — failure modes
Различать инфраструктурный и per-diagram сбои.

### 19.15 HTTP knowledge failure modes
404 → `needs_review`; 5xx/сеть → ERROR без пометки (D-HTTP-KNOWLEDGE-FAILURE-MODES).

### 19.16 Децентрализованный decision-слой
10 точек по 4 механизмам (см. §11, D-DECISION-SCOPE).

### 19.17 SSRF — MediaFetcher из Spring AI (для URL)
Готовая защита от DNS rebinding, редиректов, IPv4/IPv6 (D-SSRF-SPRING-AI, I-30). **Для локальных путей** — `FileAccessValidator` (D-LOCAL-PATH-VALIDATOR, I-29).

### 19.18 UI-редактор
RichTextFX + commonmark + WebView. Единая точка — `EditService` (душа, профиль, знания, артефакты, **саммари включая L3**). Экспорт/импорт markdown — опционально (D-UI-EDITOR, D-EDIT-SERVICE-SUMMARY).

### 19.19 Конкурентность
Single-writer pool, WAL, UI-блокировка **только при `processing.step ∈ {archive, summarize, persist}`** (D-CONCURRENCY, D-REFLECTION-NON-BLOCKING-UI, I-23).

### 19.20 Flyway для chat_memory
`initialize-schema=never`. Единая точка правды для схемы (D-FLYWAY-CHAT-MEMORY). Фиксация версии Spring AI + интеграционный тест (D-CHAT-MEMORY-SCHEMA-LOCK).

### 19.21 PlantUML — ELK
Встроен в `plantuml.jar` с 1.2024.6. Graphviz не требуется (D-PLANTUML-ELK). Проверено spike (D-SPIKE-EXTERNAL-DEPS).

### 19.22 Whisper JNI в jpackage
Native-библиотеки в `app/native/`, загрузка через `System.load()` (D-WHISPER-JPACKAGE). Smoke-тест упакованного образа — Phase 13 (`13-05`). Проверено spike (D-SPIKE-EXTERNAL-DEPS).

### 19.23 sqlite-vec setup
`enableLoadExtension(true)` + `load_extension("vec0")`. Native-библиотеки в `app/native/` (D-SQLITE-VEC-EXTENSION).

### 19.24 vec0 не поддерживает ALTER
Изменение схемы — только `DROP` / `CREATE` / re-embed. Выполняется **только при явной смене модели эмбеддингов** (D-VEC0-ALTER-DESTRUCTIVE).

### 19.25 Логический ключ vec_embeddings
`(scope, entity_id)` — уникален. `EmbeddingRepository.upsert()`: `DELETE` + `INSERT` в одной транзакции (D-VEC-UNIQUE-LOGICAL-KEY, I-13).

### 19.26 Spike внешних зависимостей (Phase 0)
Проверка `sqlite-vec` в jpackage, NLI ONNX, PlantUML ELK, JFreeChart SVG, Whisper JNI на Java 25, `chat_memory` с фиксированной версией Spring AI (D-SPIKE-EXTERNAL-DEPS). Выполняется **до начала Phase 1**; шаги `00-05`…`00-07` (concurrency, splash+LLM, чат-форма) от spike не зависят.

---

## 20. Структура Gradle-проекта

```text
remembrancer/
├── settings.gradle.kts
├── build.gradle.kts
├── gradle/libs.versions.toml
│
├── src/main/java/kavalex/remembrancer/
│   ├── ui/                 # JavaFX, MarkdownEditorDialog, OverlayBlocker
│   ├── core/               # оркестратор, @Tool, retrieval
│   ├── tasks/              # задачи
│   ├── services/           # сервисы, EditService, ConcurrencyGuard, FileAccessValidator
│   ├── storage/            # репозитории, DataSource/пулы, инфраструктура доступа к данным
│   ├── llm/                # LLM: ChatClient-бины, стрим, судья, промпты, health
│   ├── nli/                # ONNX Runtime (NLI)
│   ├── media/              # PlantUML, JFreeChart, Images
│   ├── voice/              # SpeechEngineRegistry, AudioService, встроенные движки
│   ├── plugin/             # рантайм плагинов (загрузчик, реестры) — фаза 18
│   ├── plugin/api/         # контракты плагинов (чистый Java, без Spring и JavaFX)
│   ├── plugin/api/ui/      # UI-контракты плагинов (только JavaFX)
│   ├── external/           # внешние инструменты
│   ├── scheduler/          # Spring Scheduler
│   ├── config/             # @Configuration-классы (конфигурация, раннеры, пулы)
│   ├── properties/         # @ConfigurationProperties-модель (RemembrancerProperties)
│   └── i18n/               # ResourceBundle, локализация UI
│
├── src/main/resources/
│   ├── application.yml
│   ├── db/migration/              # Flyway (все таблицы, включая chat_memory)
│   ├── knowledge-templates/       # шаблоны категории self
│   ├── models/nli/
│   ├── messages_ru.properties
│   ├── messages_en.properties
│   └── icons/
│
└── docs/
```

### 20.1 Пакет `llm/` — публичный API слоя

Вендорные типы Spring AI и Reactor не выходят за границы этого пакета (проверяется
`ArchitectureTest.uiDoesNotDependOnSpringAiOrReactor`). Что слой предоставляет наружу:

| Тип | Роль | Кто использует |
|---|---|---|
| `AssistantStreamer` | запуск потокового ответа: `start(conversationId, userText, listener)` | `ui.ChatStreamCoordinator` |
| `AssistantStream` | управление потоком: `accumulated()`, идемпотентный `cancel()` | `ui.ChatStreamCoordinator` |
| `AssistantStreamListener` | события потока: `onChunk`, `onComplete`, `onError` | `ui.ChatStreamCoordinator` (внутренний класс) |
| `JudgeService` | вердикты судьи: `judgeInput`, `judgeAnswer` | `services.ConfidenceService`, `LlmJudgeGuardAdvisor` |
| `JudgeVerdict`, `ConfidenceVerdict` | чистые records, без вендорных типов | `llm`, тесты |
| `GuardrailDeniedException` | типизированный отказ защиты | `ui`, `llm` |
| `PromptLoader` | чтение промпта задачи из workspace с fallback | `llm.ChatClientConfig`, `JudgeService` |
| `LlmRuntimeInfo` | имя chat/embedding-модели и `baseUrl` для отображения | `ui.MainWindow`, `services.StartupChecker`, `services.SessionService`, `services.EmbeddingService` |
| `OllamaTags`, `OllamaTagsClient` | health-check моделей Ollama | `services.StartupChecker` |
| `ChatClientConfig`, `ChatMemoryConfig`, `RulesGuardAdvisor`, `LlmJudgeGuardAdvisor` | конфигурация и советники | контейнер Spring |

**Почему `ui` может обращаться к `llm` напрямую** — решение `D-UI-USES-LLM-API`:
порт в `services` дал бы цикл `llm ↔ services`. Условие легальности — отсутствие
вендорных типов в публичном API пакета, и оно закодировано тестом.

**Разделение владения:** `§20` — владелец раскладки пакетов. Инженерные правила (направления зависимостей, идиомы Spring Boot, Lombok, тесты, гейты качества) — в `ENGINEERING.md`.

**Group/package:** `groupId = kavalex.remembrancer`, Java-пакет — `kavalex.remembrancer.*`.

**Ключевые зависимости:**
- Spring Boot 4.x, Spring AI (версия зафиксирована в Version Catalog, D-CHAT-MEMORY-SCHEMA-LOCK).
- Xerial SQLite JDBC + sqlite-vec.
- Flyway.
- ONNX Runtime Java.
- JavaFX, RichTextFX, commonmark.
- PlantUML (с ELK), JFreeChart (+ JFreeSVG для SVG-экспорта).
- whisper-jni (`runtimeOnly`).
- ical4j.

**Один Gradle-модуль.** Расширение в multi-module — при появлении реальной потребности.

---

## 21. Взаимодействие компонентов

Карта зависимостей (детальные сценарии — в `WORKFLOWS.md`).

**UI → Оркестратор:** `ChatController`, `TopicController`, `MainController`. UI не обращается к репозиториям напрямую.

**UI → EditService:** правки души, профиля, знаний, артефактов, **саммари (включая L3)** через `MarkdownEditorDialog` (D-EDIT-SERVICE-SUMMARY). `EditService` доступен с Phase 5 (`05-09`).

**Оркестратор → Задачи:** маршрутизация к нужной задаче.

**Задачи → Сервисы:** доступ к данным и внешним системам. Задачи не пишут в БД напрямую.

**Сервисы → Репозитории → SQLite:** транзакционное взаимодействие через `ConcurrencyGuard`.

**Специализированные слои:**
- LLM — вызывается задачами через `ChatClient`.
- NLI — вызывается `ReflectionService`.
- Decision — Spring AI advisors (guardrails) и LLM-судья; правила — в сервисах.
- Media, Voice, Web, External — вызываются задачами и сервисами.

**Fail-fast:** ошибка в нижних слоях пробрасывается наверх. UI показывает ошибку.
- Для операций, поддерживающих повтор (`summarize`, `reflect`, `l3`, `restore`, `reminder`, `regenerate`), оркестратор может отложить операцию в очередь.
- **Для `dialog`** — операция в очередь **не ставится** (D-DIALOG-NO-QUEUE, I-22); только ERROR в UI.

---

## 22. Конфигурация

Все настройки — в `application.yml`.

| Namespace | Назначение |
|---|---|
| `remembrancer.workspace` | Корневая директория |
| `remembrancer.llm` | Провайдер LLM, параметры. Эмбеддинги всегда локальные (D-EMBEDDINGS-LOCAL-ONLY) |
| `remembrancer.session` | Таймаут сессии |
| `remembrancer.reflection` | Расписание, ограничения, knowledge-check, **`enabled`** (влияет на критичность NLI, D-NLI-CRITICAL-IF-REFLECTION) |
| `remembrancer.knowledge` | `review_after`, self-check |
| `remembrancer.guardrails` | `max-length`, `denylist` входного фильтра |
| `remembrancer.judge` | модель/температура LLM-судьи, `input-guard-enabled` |
| `remembrancer.confidence` | порог пометки низкой уверенности |
| `remembrancer.calendar` | Напоминания, окно догоняющих |
| `remembrancer.pending` | Backoff, max attempts |
| `remembrancer.preflight` | Проверки при старте |
| `remembrancer.external-tools` | Whitelist, env, лимиты, result-marker |
| `remembrancer.websearch` | DuckDuckGo, rate limits |
| `remembrancer.url-fetch` | Лимиты, безопасный fetch через `MediaFetcher` |
| `remembrancer.diagram` | PlantUML: enabled, output |
| `remembrancer.charts` | JFreeChart: enabled, output |
| `remembrancer.images` | Whitelist директорий/расширений, лимит |
| `remembrancer.voice` | Движки STT/TTS, модель (включая региональную), язык, голос, скорость, push-to-talk; `workspace/config/remembrancer.yml` переопределяет умолчания |
| `remembrancer.tasks` | Модели и параметры по задачам |
| `spring.datasource.hikari` | Writer-pool: `maximumPoolSize=1`; read-pool: 4–8 |
| `spring.flyway` | `locations: classpath:db/migration` |
| `spring.ai.chat.memory.repository.jdbc.initialize-schema` | `never` |

**Правило pre-flight** (D-NLI-CRITICAL-IF-REFLECTION): при `remembrancer.reflection.enabled=true` (default) NLI критична. При `false` — не проверяется.

**Профили Spring:** `default` (Ollama), `cloud` (OpenAI/Anthropic), `hybrid` (диалог в облаке, рефлексия локально).

**Переменные окружения для Ollama:**
```
OLLAMA_NUM_PARALLEL=2
OLLAMA_MAX_LOADED_MODELS=3
```

Полные примеры — в репозитории.

---

## 23. Обработка ошибок

**Принцип fail-fast** (D-FAIL-FAST): функциональные сбои → ERROR + сообщение в UI. WARN — только для ресурсов. Fallback не используется.

| Ситуация | Действие |
|---|---|
| LLM недоступна при старте | Экран диагностики, блокировка (I-24) |
| **LLM недоступна во время диалога** | **ERROR в UI, без очереди** (D-DIALOG-NO-QUEUE, I-22) |
| LLM недоступна во время суммаризации/рефлексии | Операция в очередь (`summarize`, `reflect`, I-4) |
| Модель отсутствует | Экран диагностики с `ollama pull` |
| NLI недоступна при рефлексии | Вся рефлексия падает, `failed_reason` в брифе (I-21) |
| LLM-судья недоступен | Операция падает, без fallback (D-FAIL-FAST) |
| Crash | Реплики восстанавливаются из `messages`, `end_reason=crash` (I-1) |
| Внешний инструмент превысил таймаут | Kill, лог, сообщение |
| Ошибка инициализации БД | ERROR, блокировка старта |
| Источник знания (404) | `needs_review: true` |
| Источник знания (5xx / сеть) | ERROR в лог, без пометки |
| `commit_hash` расходится | `self_stale[]` в брифе (I-8) |
| `commit_hash = NULL` вне git | Не сбой, `self_stale[]` пуст (D-COMMIT-HASH-NULLABLE) |
| Whisper: CPU без AVX2 (Windows) | Предупреждение в настройках голоса |
| PlantUML/JFreeChart: инфраструктурный сбой | ERROR в UI |
| PlantUML/JFreeChart: per-diagram сбой | Показать код как код |
| **MediaFetcher сработал (URL)** | Ошибка `@Tool` (I-30) |
| **FileAccessValidator отклонил локальный путь** | Ошибка `@Tool` (I-29) |
| Ошибка записи в SQLite | ERROR, операция в очередь (для `summarize`/`reflect`/`l3`/`restore`/`reminder`/`regenerate`) |

**Идемпотентность:** все фоновые операции можно безопасно повторить (I-27). Проверка `session_id` перед созданием саммари.

---

## 24. Логирование

**Файл:** `workspace/logs/app.log`. **Формат:** `timestamp | level | task | message`. **Ротация:** 10 МБ или по дате.

**Уровни:**
- INFO — старт/конец сессии, обработка, рефлексия, retry, инструменты, знания, retrieval.
- DEBUG — вызовы LLM, SQL-запросы, решения guardrails и confidence.
- WARN — только ресурсы.
- ERROR — функциональные сбои, таймауты, ошибки парсинга.

**Отдельные логи:** `workspace/logs/external/` — для внешних инструментов + `audit.jsonl` (I-31).

---

## 25. Упаковка

**Инструмент:** `jpackage`.

**Что включает:**
- JavaFX-приложение.
- JRE (пользователь не устанавливает JVM отдельно, D-A2).
- ONNX-модели: NLI.
- Whisper-модель (`ggml-base`) + native-библиотеки в `app/native/`.
- Voices-модель.
- PlantUML (с ELK) и JFreeChart (jar).
- SQLite + `sqlite-vec` (native-библиотеки в `app/native/`).

**Платформы:** Linux (`.deb`), macOS (`.dmg`), Windows (`.exe`) (D-A5).

**Пользователь не устанавливает:** Python, Node.js, uvx, браузер, Docker (D-A4, NFR-P-04..06).

**OpenJDK 25** — достаточно. GraalVM не требуется (D-GRAALVM-OPTIONAL).

**Windows:** Whisper-бинарник требует CPU с AVX2/FMA/F16C. macOS и Linux — без ограничений.

**Smoke-тест** загрузки Whisper native lib в упакованном образе — Phase 13 (шаг `13-05`), см. §13.

---

## 26. Тестирование

**На первом этапе:** без автотестов. LLM-интеграция тестируется вручную.

**Обязательные интеграционные тесты** (связаны с инвариантами):
- `chat_memory`: Flyway создаёт схему, `JdbcChatMemoryRepository` пишет и читает (D-CHAT-MEMORY-SCHEMA-LOCK, I-15).
- `vec_embeddings`: логический ключ `(scope, entity_id)` — уникальность после двойной индексации (I-13).
- `Sessions`: `(ended_at IS NULL) = (end_reason IS NULL)` (I-1).
- `Summaries`: ровно одна L3 на тему (I-11).
- Рефлексия: fail-fast при отключении NLI (I-21).
- **`EditService` L3-ветка** (`revision++`, `content_hash`, `l3_history`) — Phase 8 (`08-04`) после появления L3 (D-EDIT-SERVICE-SUMMARY).
- **Seed-строки** `soul` и `user_profile` (`id=1`) созданы Flyway после Phase 0 (D-FLYWAY-CHAT-MEMORY).

**Позже (unit):**
- Репозитории: `SummaryRepository`, `SessionRepository`, `PendingOperationsRepository`, `EmbeddingRepository`, `KnowledgeRepository`, `ArtifactRepository`, `SoulRepository`, `UserProfileRepository`.
- `SoulService`, `UserProfileService`, `EditService` (включая L3-ветку).
- `KnowledgeInitializer`.
- `RetrievalService`, `ConfidenceService`, `JudgeService`.
- `ResultMarkerParser`, `FileAccessValidator`.

**Integration:**
- `StorageService`, `CalendarService`.
- `WebSearchService`, `UrlFetchService`.
- `DiagramService`, `ChartService`.

**E2E** — вручную.

---

## 27. Plugin seams (система плагинов)

> **Статус: закладка.** Швы зафиксированы и обязательны к соблюдению при разработке фаз 12–20. Реализация — фазы 14, 15 и 18 (`INDEX.md`). До реализации поведение приложения этим разделом не меняется.

**Направление зависимостей:** `plugin → plugin-api → core`. Плагин видит только контракты `plugin.api`; `core` — сторона, которая подключает API, держит реестры и выполняет активацию. Обратная зависимость (`core → plugin`) и прямой импорт плагином внутренних пакетов `services/`, `storage/`, `ui/`, `llm/` запрещены (D-PLUGIN-POJO).

**Модель плагина:** POJO, обнаруживаемый через `java.util.ServiceLoader` (запись в `META-INF/services/`), **не Spring-бин** и не дочерний `ApplicationContext`. Всё взаимодействие с ядром — через контракты API и реестры (D-PLUGIN-POJO).

**API — пакеты, не модули** (D-PLUGIN-API-AS-PACKAGES). `NFR-P-08` («один Gradle-модуль») остаётся в силе, поэтому два API-слоя — это пакеты `kavalex.remembrancer.plugin.api` и `kavalex.remembrancer.plugin.api.ui`, а не отдельные артефакты. Следствие принимается осознанно: автор плагина компилируется против артефакта приложения целиком. Если понадобится тонкий артефакт для сторонних авторов — это `maven-publish` фильтрованного `-api` из того же модуля, а не разбиение сборки.

| Слой | Типы | Назначение |
|---|---|---|
| `plugin.api` | `Plugin`, `PluginDescriptor`, `ApiVersion`, `Permission`, `PluginContext`, `ToolContribution`, `CommandContribution`, `I18nContribution` | Чистый Java, без Spring и JavaFX |
| `plugin.api.voice` | `SpeechToTextEngine`, `TextToSpeechEngine`, `AudioClip`, `Transcript`, `VoiceSpec`, `CancellationToken`, `EngineCapabilities` | Контракты движков речи |
| `plugin.api.ui` | `UiExtension`, `UiSlot` (`MENU`, `SETTINGS_TAB`, `STATUS_ITEM`) | UI-контракты; зависит от `plugin.api`, не от внутреннего `ui` |

**Без вендорных типов** (D-PLUGIN-NO-VENDOR-IN-API). В контрактах нет Spring, Spring AI, ONNX Runtime, Whisper JNI, Jackson и внутренних пакетов. `ToolContribution` описывается как `name` + `description` + `inputSchema` + `invoke(Map<String,Object>)`; адаптация к `ToolCallback` Spring AI делается в ядре. Причина не в чистоте ради чистоты: фильтрующий `PluginClassLoader` пускает только JDK и `plugin.api`, и любой вендорный тип в контракте сделал бы такую фильтрацию невозможной.

**Реестры в `core`:**

| Реестр | Что хранит |
|---|---|
| `CommandRegistry` | `CommandContribution` плагинов и встроенные команды |
| `ToolRegistry` | `ToolContribution` плагинов и встроенные инструменты |
| `UiExtensionRegistry` | `UiExtension` по слотам `UiSlot` |
| `SpeechEngineRegistry` | `SpeechToTextEngine` / `TextToSpeechEngine`, включая `BUILTIN` |

**Инструменты.** Вместо статического `.defaultTools(Object[])` конфигурация `ChatClient` должна получать инструменты через `ToolCallbackProvider`: Spring AI вызывает `getToolCallbacks()` **на каждый запрос**, поэтому набор инструментов может меняться без пересборки клиента. Провайдер обязан собирать свежий `MethodToolCallbackProvider` из включённых записей `ToolRegistry` при каждом вызове — иначе включение/выключение между запросами не сработает (I-53).

Провайдер подключается **только к диалоговому клиенту**. `ChatClientConfig` создаёт четыре клиента (диалог, судья входа, судья ответа, задачи); инструменты плагинов в клиентах судьи создали бы поверхность prompt injection в проверяющем контуре (D-PLUGIN-DIALOG-TOOLS-ONLY, FR-PLG-09).

**Активация.** Плагины активируются в конце `StartupInitializer.run()` — **после** Flyway-миграций, recovery (`pending_operations`, аварийная сессия) и применения `plugins/.pending/`, **до** `BackgroundJobsStarter.start()`. `@PreDestroy` вызывает `plugin.stop()` и закрывает classloader'ы. Сбой плагина — ERROR и отключение этого плагина; ядро продолжает работу, `D-FAIL-FAST` на сторонний код не распространяется (D-PLUGIN-ACTIVATION).

**Жизненный цикл и перезапуск** (D-PLUGIN-RESTART-FOR-CODE). Класслоадер плагина не выгружается никогда. Из этого следуют ровно два правила, которые нужно соблюсти сейчас:

1. Реестры адресуются парой `{pluginId, generation}`, а не голым идентификатором.
2. Вклады резолвятся из реестра в момент вызова — ядро не держит ссылок на объекты плагина.

Тогда включение и выключение установленного плагина не требуют перезапуска (меняется содержимое реестров, а не загруженные классы). Установка, замена JAR и смена `ApiVersion` перезапуск требуют. Плагин с `Permission.NATIVE_LIB` требует перезапуска всегда после смены версии: `System.load` необратим. Открытая, но не запертая дверь: горячая замена кода станет возможна позже без ломки этих двух правил — понадобится выгрузка класслоадера, аренда ссылок и «тихий» период, и это аддитивная работа.

**Изоляция аудио** (D-PLUGIN-AUDIO-IN-CORE). Микрофон и динамики открывает только ядро. Движок речи получает `AudioClip` (read-only `ByteBuffer` + параметры формата) и возвращает результат; ресемплинг, таймаут и отмена — в ядре. Плагин, которому нужен микрофон, спроектирован неверно: разрешение `Permission.AUDIO_DEVICE` выдаётся только ядру.

**Границы безопасности.** Код делится на три категории: ядро приложения (полное доверие, whitelist и `FileAccessValidator` действуют); подписанный плагин с явными разрешениями и согласием пользователя (в процессе ядра, в фильтрующем класслоадере, только в пределах `Permission`, whitelist не отменяет); недоверенный код без подписи (только отдельный процесс по контракту result-marker фазы 15). Произвольные команды и интерпретаторы (`sh`, `bash`, `python`, `node`) остаются запрещёнными (I-28, D-PLUGIN-SECURITY).

**Хранилище.** Каталоги `plugins/`, `plugins/data/` (роль `PLUGIN`, в профиле, `MERGE`), `plugins/native/` и `plugins/.pending/` (роль `DERIVED`, вне профиля) и таблица `plugins` — `DATA_MODEL §2`, `DATA_MODEL §3.19`. Плагин не приносит миграций: его состояние живёт в `plugins/data/<id>/` и `settings_json`. Нормативный поток UI → оркестратор → задачи → сервисы → репозитории → SQLite (§2) не меняется.

---

## 28. Переносимость профиля (рабочая директория, резервные копии, восстановление)

**Статус:** реализовано 2026-12-02 (шаги F1–F8 плана переносимости). Рабочая директория — единица переноса: одного ZIP достаточно, чтобы получить на новом компьютере то же состояние.

**Раскладка и роли.** Состав рабочей директории описан декларативно в `WorkspaceLayout` (`storage`), а не в коде инициализатора: каждая запись — `(путь, роль, признак каталога)`. Роль определяет три вещи сразу: попадает ли компонент в резервную копию, что делать при восстановлении и создаётся ли он при старте.

| Роль | Что входит | В копию | При восстановлении | Создаётся при старте |
|---|---|---|---|---|
| `CORE` | `remembrancer.db` | да | замена | нет (создаёт SQLite) |
| `USER_INPUT` | `prompts/`, `knowledge/` | да | слияние без перезаписи | да |
| `CONFIG` | `config/remembrancer.yml` | да | замена | да |
| `ARCHIVE` | `archives/` | да | слияние без перезаписи | да |
| `PLUGIN` | `plugins/`, `plugins/data/` | да | слияние без перезаписи | да |
| `DERIVED` | `generated/`, `logs/`, `backups/`, `plugins/native/`, `plugins/.pending/` | нет | не восстанавливается | да |
| `MODELS` | `models/` | нет | не восстанавливается | нет |
| `USER_ZONE` | `scratch/` | нет | не восстанавливается | да |
| `SECRET` | всё неизвестное, ключи | нет | не восстанавливается | нет |

Неизвестный путь трактуется как `SECRET`: по умолчанию ничего не утекает в архив и не затирается при восстановлении. `models/` намеренно не создаётся при старте — это большие скачиваемые артефакты, а не данные приложения. С появлением плагинов речи внутри `models/` живут региональные модели: `models/nli/`, `models/stt/<engine>/`, `models/tts/<engine>/` — все остаются ролью `MODELS` и скачиваются по требованию (D-PLUGIN-MODELS-AS-DATA).

**Снимок БД.** Резервная копия снимается `VACUUM INTO` на writer-соединении внутри `ConcurrencyGuard.withWriteLock`, а не копированием файла: в режиме WAL копия файла на живой базе несогласована. Цель `VACUUM INTO` обязана не существовать — staging-путь очищается до снимка.

**Манифест.** `workspace-manifest.json` лежит в корне архива: формат (`remembrancer-profile/1`), время создания, версия приложения, **две** версии схемы (`schemaVersion` из `schema_version` и `flywayVersion` из `flyway_schema_history`), компоненты с SHA-256 и размером, список плагинов `(id, version, apiVersion, hotReloadable)`, список ожидаемых моделей `(kind, engine, file)` и флаги включения (`includesArchives`, `includesModels`, `includesScratch`). Профиль новее текущей схемы отклоняется до распаковки. Плагины и модели перечислены ради диагностики: после переноса `/profile` показывает, каких JAR и каких моделей не хватает (`DATA_MODEL §8a`).

**Восстановление — две фазы.** Заменить `remembrancer.db` под открытыми соединениями нельзя, поэтому:

- *Фаза A* (работающее приложение, `RestoreService`): проверка архива, манифеста, контрольных сумм и открываемости БД с загруженным `vec0`; распаковка в `.restore/staged` и запись `.restore/plan.json`. `--dry-run` останавливается на проверке и ничего не пишет. Сразу после успешной подготовки приложение завершается штатным путём (`ApplicationShutdownEvent`); команда запрещена при активной сессии и непустой очереди операций.
- *Фаза B* (следующий старт, `RestoreApplier`): выполняется из `WorkspaceInitializer.initialize()` **до** открытия первого соединения (инициализатор — зависимость `SqliteVecDataSource`, который открывает соединение в своём `@PostConstruct`). Текущая БД вместе с `-wal`/`-shm` уезжает в `backups/workspace-backup-<timestamp>/`, затем применяются компоненты плана по ролям, `.restore/` удаляется.

**Пользовательские настройки.** `config/remembrancer.yml` читает и пишет `UserSettingsService` (YAML, атомарная запись через `.tmp`). `spring.config.import` сознательно не используется: плейсхолдер разрешается до применения свойств текущего документа, а в тестах `REMEMBRANCER_WORKSPACE` не задан — все `@SpringBootTest` подхватили бы реальный файл пользователя. Приоритет значений: переменная окружения → файл в рабочей директории → значение по умолчанию.

**Границы.** Подписи, согласие на разрешения, плагины внутри архива, шифрование, облачная синхронизация и автоматическое слияние конфликтов — не реализованы и остаются за пределами этого фундамента.

---

## 29. Связанные документы

- `CONCEPT.md` — общее видение и принципы.
- `INVARIANTS.md` — инварианты проекта (I-*).
- `REQUIREMENTS.md` — FR/NFR, AC.
- `DATA_MODEL.md` — схемы и форматы.
- `WORKFLOWS.md` — пошаговые сценарии (WF-*).
- `ROADMAP.md` — фазы реализации (Phase 0–20).
- `INDEX.md` — сводная таблица шагов.
- `GLOSSARY.md` — термины.
- `DECISIONS.md` — реестр принятых решений (D-*).
- `ENGINEERING.md` — инженерные стандарты (слои, идиомы Spring Boot, Lombok, гейты качества).
- `README.md` — установка, команды.