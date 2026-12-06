# GLOSSARY.md — Remembrancer

## 1. Область применения

Документ фиксирует **проектные** термины, используемые в нескольких документах. Служит единым словарём для документации, кода и обсуждений. При расхождении терминологии в разных документах — приоритет у этого глоссария.

Стандартные библиотеки и технологии (`SQLite`, `Spring Boot`, `JavaFX`, `ONNX Runtime`, `sqlite-vec`, `Kotlin DSL`, `Flyway`, `HikariCP` и др.) описываются в `CONCEPT.md §Стек`, `README.md §Стек`, `ARCHITECTURE.md` и `DATA_MODEL.md`. Их определения здесь не дублируются.

Проектные принципы (`Fail-fast`, `Lazy retrieval`) описаны в `CONCEPT.md §Принципы`. Инварианты проекта, проверяемые при разработке и в CI, — в `INVARIANTS.md`.

---

## 2. Домен

### Архив (Archive)

ZIP-файл с сырым диалогом завершённой сессии. Содержит `messages.json` (генерируется из таблицы `messages` SQLite по `session_id`) и `metadata.json`. Иммутабелен.

**Путь:** `workspace/archives/YYYY-MM-DD/session-<id>.zip`

Промежуточный файл `.jsonl.tmp` **не используется**. Реплики пишутся сразу в `messages` SQLite.

### Артефакт (Artifact)

Запись в таблице `artifacts` с рабочим материалом: заметка, выдержка из диалога, результат поиска, черновик. Не участвует в рефлексии. Может быть **повышен до знания** через `@Tool promoteToKnowledge` или команду `/knowledge from <artifactId> <category> <displayName>` — при этом в новом знании устанавливается `source: artifact:<id>` и копируются URL из артефакта в `sources`.

**Типы:** `note`, `excerpt`, `search_result`, `draft`.
**Привязка:** тема (`topic_id`); допускается `null`.
**Редактирование:** через UI-редактор (`MarkdownEditorDialog` → `EditService`), с пересчётом эмбеддинга в той же транзакции.

### Бриф (Brief)

Запись в таблице `pending_briefs` с итогами ночной рефлексии. Показывается при следующем открытии UI. Содержит:

- статистику (проверено, конфликтов, L3, предложений);
- `contradictions[]` — конфликты с кнопками разрешения;
- `reviews[]` — знания с истёкшим `review_after` (откладываемо);
- `self_stale[]` — знания категории `self` с расхождением `commit_hash` (неоткладываемо);
- `soul_proposals[]` — предложения по душе;
- `failed_reason` — если рефлексия упала.

Если необработанный бриф есть на момент открытия UI — показывается вместо приветствия. Атрибут `deferred: true` — пользователь отложил разбор; доступ через `/brief`. Новая рефлексия не перезаписывает отложенный бриф: новый добавляется в таблицу.

**Связано:** рефлексия, сессия.

### Душа (Soul)

Характер, ценности и стиль секретаря. Единственная запись в таблице `soul`. Используется в системном промпте. Меняется только с согласия пользователя — через предложения в `soul_proposals` (`status: pending | accepted | rejected | edited`) или напрямую через UI-редактор (`EditService`, команда `/edit soul` или кнопка в `SoulView`). Историю версий не хранит — только `version` и `updated`.

**Связано:** профиль пользователя, рефлексия.

### Знание (Knowledge)

Запись в таблице `knowledge` с курируемой постоянной информацией: документация инструментов, ссылки на репозитории, знания секретаря о себе, общие факты. Не участвует в рефлексии L1/L2/L3, не имеет статусов `saved`/`on_clarification`, не меняется автоматически.

**Категории (enum):** `self`, `tool`, `repo`, `general`.
**Scope:** `global` или `<topicId>` (тематическое знание).

**Ключевые поля:**
- `sources` — URL для проверки актуальности;
- `review_after` — когда знание попадает в бриф `reviews[]`;
- `commit_hash` — только для категории `self`, полный git-хэш; **NULL вне git-репозитория** (не считается сбоем, `self_stale[]` пуст);
- `needs_review` — пометка о необходимости проверки;
- `source` — `artifact:<id>` при promotion.

**Особый случай — категория `self`** (`architecture`, `capabilities`, `commands`, `repositories`): создаются `KnowledgeInitializer` при первом запуске из hardcoded шаблонов. Каждое содержит `commit_hash`. При расхождении с `git rev-parse HEAD` попадает в `self_stale`.

**Приоритет при retrieval:** знания > саммари > артефакты.
**Редактирование:** через UI-редактор (`MarkdownEditorDialog` → `EditService`), с пересчётом эмбеддинга в той же транзакции; `review_after` не меняется.

### Конфликт (Conflict)

Ситуация, когда два саммари содержат противоречащие утверждения. Фиксируется в поле `contradicts`. Разрешается пользователем через бриф. Решение обновляется в `reflection_runs.resolutions[]` (`action: accept_new | keep_old | deferred`) через `UPDATE` — поле JSON, а не отдельная таблица. Вытесненное саммари удаляется.

**Синоним:** противоречие.

### Профиль пользователя (User profile)

Накопленные характеристики: интересы, стиль общения, эмоциональный фон, открытые предпочтения. Единственная запись в таблице `user_profile`. Обновляется ночью (`reflect-user`) или командой `/reflect user`. В контекст диалога попадает сжатая версия; полная — через `@Tool getProfile`. Ручное редактирование — через UI-редактор (`EditService`).

### Рефлексия (Reflection)

Фоновый процесс. Этапы:

- **L1** — проверка противоречий между саммари внутри одной темы.
- **L2** — проверка между темами.
- **L3** — генерация обобщённых обзоров темы.
- **reflect-user** — обновление профиля пользователя (чанкование по дням).
- **reflect-soul** — формирование предложений по душе.
- **reflect-knowledge** — проверка `review_after` знаний и git-check `self`.

Запускается по расписанию или вручную (`/reflect`, `/reflect user`).

**Fail-fast:** если NLI или LLM недоступны — **вся рефлексия падает** с явной ошибкой. Бриф содержит `failed_reason`. Не «продолжаем без NLI/L3/user/soul».

**UI:** рефлексия отображается в статус-баре и **не блокирует UI**. Оверлей блокировки применяется только к операциям `archive`, `summarize`, `persist`.

### Саммари (Summary)

Запись в таблице `summaries` с извлечёнными из диалога знаниями. Содержит метаданные (`status`, `contradicts`, `superseded_by`, `tags`, `created`, `revision`) и структурированное содержимое (решения, факты, открытые вопросы). Индексируется в FTS5 и `vec_embeddings`.

**Уровни:**
- **L1** — саммари одного диалога по одной теме.
- **L2** — синтез нескольких L1 внутри или между темами.
- **L3** — обзорное саммари всей темы. Одно на тему, обновляется через `UPDATE`; поле `revision` инкрементируется, запись о новой ревизии добавляется в `l3_history` (`reflection_runs.l3_history`: `{topic_id, revision, updated_at, content_hash}`). Экспорт в markdown (`topics/<topic>/L3-overview.md`) — опциональная команда.

**Статус:**
- `saved` — проверено рефлексией, противоречий нет.
- `on_clarification` — новое или противоречивое.

Все новые саммари — `on_clarification`.
**Редактирование:** L3 — через UI-редактор (`EditService`) с инкрементом `revision` и записью в `l3_history`; L1/L2 — через UI-редактор без смены статуса.

### Сессия (Session)

Один непрерывный диалог. Завершается по команде (`/end`), таймауту (1 час), закрытию приложения или аварийно. Метаданные в таблице `sessions`.

**Идентификатор:** `session-` + 6 hex-символов.
**end_reason:** `user_command` | `timeout` | `crash` | `shutdown` — заполняется при завершении. **Активная сессия имеет `ended_at IS NULL` и `end_reason IS NULL`** (инвариант `INVARIANTS.md`).

**Crash-определение:** сессия считается упавшей, если при старте обнаружена запись в `sessions` с `ended_at IS NULL` и живым PID отсутствует.

### Тема (Topic)

Проект или область знаний, к которой привязаны саммари, артефакты и тематические знания. Запись в таблице `topics`.

**Идентификатор:** `topic_id` (kebab-case, латиница).
**Синоним:** проект (в контексте пользователя).

---

## 3. Технологии

### ChatMemory

Контекст текущей сессии в Spring AI (`JdbcChatMemoryRepository`, таблица `chat_memory`). Содержит **только реплики**. Tool-calls и thinking не сохраняются. `conversationId = session_id`. Очищается при `/end` и `/new`. Схема создаётся Flyway при `initialize-schema=never`; точная версия Spring AI фиксируется в Version Catalog и покрывается интеграционным тестом на совместимость.

### vec_embeddings

Единая виртуальная таблица эмбеддингов в `remembrancer.db` (`vec0` из `sqlite-vec`) с metadata columns: `scope` (`summary` | `knowledge` | `artifact`), `entity_id`, `model`, `updated_at`. Используется для семантического поиска.

**Размерность:** `float[768]` — модель эмбеддингов **всегда локальная** (`nomic-embed-text`). Облачные LLM используются только для генерации текста и не влияют на векторный индекс.

**Логический ключ:** `(scope, entity_id)` — уникален. Перед `INSERT` старая запись с тем же ключом удаляется.

**Ограничение:** `vec0` не поддерживает `ALTER`. Изменение схемы — только через `DROP`/`CREATE`/re-embed (см. `D-VEC0-ALTER-DESTRUCTIVE`). Выполняется только при явной смене модели эмбеддингов в конфигурации.

**Связано:** RRF, searchMemory.

### sqlite-vec

Native-расширение SQLite для векторного поиска. Загружается через `enableLoadExtension(true)` и `SELECT load_extension("vec0")`. Native-библиотеки (`vec0.so` / `.dylib` / `.dll`) упаковываются в jpackage-образ.

### Guardrails (input guardrails)

Проверка пользовательского ввода **до** вызова модели: `RulesGuardAdvisor` (детерминированные правила —
пустой ввод, `remembrancer.guardrails.max-length`, `remembrancer.guardrails.denylist`) и
`LlmJudgeGuardAdvisor` (LLM-судья на `judgeInputChatClient`).

Оба — Spring AI-советники внутри цепочки `ChatClient`, **снаружи** `MessageChatMemoryAdvisor`:
отклонённый запрос не попадает в историю диалога и не тратит токены (`D-GUARDRAILS-IN-CHAIN`).
Отказ передаётся как `GuardrailDeniedException`, UI показывает `guard.deny`, ответ не сохраняется.

### ConfidenceService

Spring-бин: оценка надёжности ответа ассистента. Вызывает `JudgeService.judgeAnswer(вопрос, ответ)`
и сравнивает `score` с `remembrancer.confidence.threshold`. Пост-обработка: при низкой оценке
показывается пометка `confidence.low`, **ответ не удаляется**. Сбой судьи логируется.

### JudgeService

Spring-бин — единая точка вызова модели-судьи (`qwen2.5:7b-instruct`, температура 0.0).
Две задачи с разными системными промптами **и разными клиентами**: input guardrail (`JudgeVerdict`,
`judgeInputChatClient`, `num_ctx` = `judge.context-tokens`) и confidence gating (`ConfidenceVerdict`,
`judgeAnswerChatClient`, `num_ctx` = `judge.answer-context-tokens` — на вход идёт весь ответ).
Оба клиента создаются без advisors и без памяти, чтобы вызов судьи не проходил через собственные
guardrails (D-JUDGE-PER-TASK-CONTEXT).

### NLI (Natural Language Inference)

Классификация пары текстов как `entailment` / `contradiction` / `neutral`. Модель `cointegrated/rubert-base-cased-nli-threeway` через ONNX Runtime. Используется для детекции противоречий.

**Fail-fast:** NLI недоступна при запущенной рефлексии → вся рефлексия падает.
**Pre-flight:** NLI — **критичная** проверка, если `remembrancer.reflection.enabled=true` (default). Если рефлексия отключена в конфигурации — проверка не выполняется.

### Ollama

Локальный сервер LLM. Провайдер по умолчанию. **Cloud LLM** (OpenAI, Anthropic) — опциональная альтернатива через `remembrancer.llm.provider`, без смены стартера. Облачные провайдеры используются только для генерации текста; эмбеддинги остаются локальными.

### PlantUML

Java-библиотека для рендеринга схем и диаграмм (UML, sequence, activity и др.) из текстового описания в **SVG headless** — без DOM, без браузера, без Docker. Используется через `@Tool generateDiagram(code)` → SVG → `ImageMessage`.

**Раскладка:** ELK (Eclipse Layout Kernel), встроенный в `plantuml.jar` с версии 1.2024.6. Graphviz не требуется.

**Поддерживаемые типы:** sequence, activity, gantt, mindmap. Class/component — с пометкой о возможных артефактах раскладки.

**Failure modes:**
- Инфраструктурный сбой (PlantUML не загрузился) → ERROR в UI.
- Per-diagram сбой (невалидный код от LLM) → показать код как код-блок с пометкой.

### JFreeChart

Java-библиотека для графиков данных (bar, line, pie, area, scatter, bubble). Экспорт в **SVG, PNG, PDF**; работает headless. Для SVG-экспорта используется `JFreeSVG`. Используется для графиков, отображаемых через `ImageMessage`.

### Whisper JNI

JNI-обёртка над whisper.cpp (`GiviMAD/whisper-jni`, Maven Central). Используется для STT. Модель — `ggml-base`. Локально, без Python.

**jpackage:** native-библиотеки извлекаются из JAR при сборке, упаковываются в `app/native/`, загрузка через `System.load()`.

**Windows:** требует CPU с AVX2/FMA/F16C. macOS и Linux — без ограничений.

### Voices

ONNX-модель для TTS. Работает через ONNX Runtime локально. Используется для озвучки реплик ассистента.

### RRF (Reciprocal Rank Fusion)

Алгоритм объединения двух ранжированных списков. Применяется только к саммари (единый корпус: FTS5 + vector). Формула: `score = Σ 1/(k + rank)`. CPU-операция в приложении, LLM не участвует.

### MediaFetcher

Компонент Spring AI для безопасного **HTTP-fetch** с защитой от SSRF через `SsrfSafeDnsResolver` (проверка на уровне DNS при `connect`). Используется в `WebSearchService`, `UrlFetchService` и для **URL-путей** из result-marker. Заменяет самописный `SsrfFilter`. Для локальных путей не применяется.

### FileAccessValidator

Компонент валидации **локальных файловых путей** из result-marker и `@Tool showImage`. Проверяет:

- whitelist директорий (`workspace/`, `~/Downloads/`, `/tmp/`);
- whitelist расширений (`png`, `jpg`, `jpeg`, `gif`, `webp`, `svg` для изображений);
- лимит размера (10 МБ).

Используется совместно с `ImageService`. Заменяет применение `MediaFetcher` к локальным путям.

### ToolSearchToolCallingAdvisor

Компонент Spring AI для tool selection через recursive search advisor. Индексирует `@Tool`-методы и предоставляет LLM один поисковый инструмент вместо полного списка. Экономия токенов 34–64%. Zero-config (включается property).

### ToolCallingAdvisor

Компонент Spring AI, управляющий циклом вызова инструментов. Обеспечивает gate tool calls совместно с `ToolExecutionEligibilityChecker`.

### ToolExecutionEligibilityChecker

Компонент Spring AI, решающий, можно ли выполнять конкретный инструмент в данном контексте. Встроенный механизм gate tool calls.

### Result-marker

Контракт между внешним CLI-инструментом и `ExternalToolService`. Инструмент возвращает тег `<result path="..." type="image|text|log"/>` в stdout. Сервис парсит теги, заполняет `ExternalToolResult.artifacts`, очищает stdout.

**Проверка path:**
- если path — URL → `MediaFetcher` (Spring AI);
- если path — локальный файл → `FileAccessValidator` (whitelist директорий и расширений, лимит размера).

### Retrieval

Запрос LLM содержимого сущности через `@Tool`-метод. `RetrievalService` предоставляет: `readSummary`, `readArtifact`, `readKnowledge`, `getL3`, `listSummaries`, `listArtifacts`, `listKnowledge`, `getProfile`, `searchMemory`, `searchTopicMemory`.

**Lazy retrieval** — принцип: в контекст диалога подгружается только лёгкое (душа, сжатый профиль, L3 темы, список названий саммари, оглавление знаний). Описан в `CONCEPT §Принципы`.

### Web Search

`@Tool webSearch(query)` — поиск через DuckDuckGo HTML-эндпоинт (топ-5). `@Tool fetchUrl(url)` — текст страницы через `HttpClient` + `jsoup`. Нативная Java-реализация, без MCP. Защита от SSRF — через `MediaFetcher` (Spring AI).

### EditService

Сервис редактирования сущностей (**душа, профиль, знания, артефакты, саммари**). Принимает тип сущности, ID, новый контент; выполняет `UPDATE` в БД в одной транзакции через writer-pool; пересчитывает эмбеддинг для знаний и артефактов. Для души — `version++`, `updated=now`. Для L3-саммари — `revision++` и запись в `l3_history`.

### MarkdownEditorDialog

JavaFX-компонент диалогового окна редактирования Markdown. Редактор — RichTextFX, парсер — commonmark, live-превью — WebView. Используется для души, профиля, знаний, артефактов и саммари (включая L3).

### Plugin (плагин)

Подготавливаемая единица расширения: POJO, обнаруживаемый через `ServiceLoader`, **не Spring-бин** и не дочерний `ApplicationContext`. Зависит только от `plugin-api`; не импортирует внутренние `services/`, `storage/`, `ui/`, `llm/`. Взаимодействие с ядром — через реестры `core` (`ARCHITECTURE §27`, D-PLUGIN-POJO).

### Plugin API

Два контрактных слоя для будущих плагинов — **пакеты**, не Gradle-модули (`NFR-P-08`,
D-PLUGIN-API-AS-PACKAGES). `kavalex.remembrancer.plugin.api` — чистый Java без Spring и
JavaFX (`Plugin`, `PluginDescriptor`, `ApiVersion`, `Permission`, `ToolContribution`,
`CommandContribution`, `I18nContribution`). `kavalex.remembrancer.plugin.api.ui` — UI-контракты
(`UiExtension`, `UiSlot`), зависит только от `plugin.api`. Направление зависимостей:
`plugin → plugin-api → core` (D-PLUGIN-API-LAYERS). Загрузчик плагина отдаёт классам
плагина только JDK и `plugin.api` (I-52).

### Движок речи (Speech engine)

Реализация распознавания (`SpeechToText`) или синтеза (`TextToSpeech`), подключённая к
`SpeechEngineRegistry`. Встроенные Whisper и Voices регистрируются тем же SPI с
`source = BUILTIN` (D-PLUGIN-BUILTIN-SOURCE); сторонние поставляются плагином. Движок —
чистая функция «байты → байты»: микрофон и динамики открывает только ядро
(D-PLUGIN-AUDIO-IN-CORE, I-51).

### Региональная модель (Regional model)

Файл модели распознавания или синтеза в `models/stt/<engine>/` или `models/tts/<engine>/`.
Роль `MODELS`: в профиль не входит, при восстановлении не трогается, при старте не
создаётся; скачивается по требованию. В отличие от движка (JAR плагина) модель — данные,
а не код (D-PLUGIN-MODELS-AS-DATA).

### AudioClip

Неизменяемый фрагмент PCM-аудио, передаваемый между ядром и движком речи: буфер только
для чтения (read-only `ByteBuffer`), частота дискретизации, число каналов, формат.
Не содержит ссылок на устройства и файлы — ресемплинг и ввод-вывод выполняет ядро.


### ToolDescriptor

Описание инструмента, которое плагин передаёт через `ToolContribution`: `name`,
`description`, `inputSchema`, `invoke(Map)`. Вендорных типов (Spring AI `@Tool`) в
описании нет (I-52, D-PLUGIN-NO-VENDOR-IN-API): адаптер в ядре превращает описание в
`ToolCallback`. Реестр `ToolRegistry` собирает такие описания и отдаёт их диалоговому
`ChatClient` через `ToolCallbackProvider`: Spring AI вызывает `getToolCallbacks()` на
каждый запрос (D-PLUGIN-TOOLCALLBACK).

### UiExtension

UI-вклад плагина в слот `UiSlot`: `MENU`, `SETTINGS_TAB`, `STATUS_ITEM`. Регистрируется в `UiExtensionRegistry`, не обращается к внутреннему `ui` напрямую (`ARCHITECTURE §27`).

### Permission

Явно выдаваемое плагину разрешение из `plugin-api`. Подписанный плагин получает только перечисленные разрешения и требует согласия пользователя; это отдельная категория, не снимающая whitelist и защиту ядра (I-28, D-PLUGIN-SECURITY).

---

## 4. Операции

### Workspace

Корневая директория приложения (`~/.remembrancer/`). Содержит `remembrancer.db`, `archives/`, `prompts/`, `knowledge/`, `config/`, `backups/`, `generated/`, `scratch/`, `logs/`.

Все структурированные и курируемые данные — в `remembrancer.db`. Архивы (ZIP), промпты, настройки, сгенерированные изображения и логи остаются файлами.

### Профиль рабочей директории (Workspace profile)

Содержимое рабочей директории целиком — единица переноса и резервного копирования. Не путать с «профилем пользователя» (`user_profile`): профиль — это файлы и БД, а не характеристики личности. Один ZIP (`backups/remembrancer-profile-<timestamp>.zip`) содержит согласованный снимок БД, пользовательские файлы, настройки, архивы и `workspace-manifest.json`. Состав и поведение при восстановлении задаются ролями `WorkspaceLayout` (D-PORTABLE-WORKSPACE-UNIT, D-PORTABLE-ROLES).

### Роль компонента (Component role)

Классификация записи рабочей директории в `WorkspaceLayout`: `CORE`, `USER_INPUT`, `CONFIG`, `ARCHIVE`, `DERIVED`, `MODELS`, `USER_ZONE`, `SECRET`. Роль одновременно отвечает на три вопроса: попадает ли компонент в резервную копию, что с ним делать при восстановлении (замена/слияние/игнор) и создаётся ли он при старте (D-PORTABLE-ROLES).

### Манифест профиля (Workspace manifest)

Файл `workspace-manifest.json` в корне архива профиля: формат `remembrancer-profile/1`, время создания, версия приложения, `schemaVersion` и `flywayVersion`, компоненты с SHA-256 и размером, список плагинов и флаги включения. Все пути в нём workspace-относительные (I-48, D-PORTABLE-MANIFEST-VERSIONS).

### Восстановление в две фазы (Two-phase restore)

Подготовка на работающем приложении (`RestoreService`: проверка архива, распаковка в `.restore/staged`, `plan.json`, затем штатное завершение) и применение при следующем старте (`RestoreApplier` до открытия соединений: резервная копия текущей БД, замена/слияние компонентов). Заменить `remembrancer.db` под открытыми соединениями нельзя (I-50, D-PORTABLE-TWO-PHASE-RESTORE).

### Внешний инструмент (External tool)

CLI-программа из **белого списка** (`application.yml`). Работает в headless-режиме. cwd — параметр `@Tool`, дефолт `workspace/`. env — whitelist (`PATH`, `HOME`, `LANG`). stdout — лимит 1 МБ. Логи в `workspace/logs/external/`, аудит в `audit.jsonl`. Запрещены интерпретаторы (`sh`, `bash`, `python`, `node`).

### Reminder

Уведомление о событии календаря за N минут/часов/дней до начала. Реализуется через Spring Scheduler и очередь `pending_operations`. Догоняющие напоминания (пропущенные при закрытом приложении) показываются при старте в окне 24 часа.

### Ralph loop

Внешний loop-агент, запускающий итерации по шагам из `INDEX.md`. Управляется через `ralph/PROMPT.md`, `ralph/STATE.md`, `ralph/BLOCKED.md`, `ralph/DECISIONS.md`.

### Pre-flight check

Проверка критичных ресурсов при старте: LLM, модели, workspace, SQLite, `sqlite-vec` extension, `processing`, `pending_operations`, версия схемы БД (таблица `schema_version`), душа, структура БД, ресурсы системы.

**Критичные проверки:**
- LLM, модели, workspace, SQLite, `sqlite-vec`;
- **NLI** — если `remembrancer.reflection.enabled=true`.

**Условные проверки:** внешние CLI — если whitelist не пуст.

**WARN (не блокируют):** RAM, диск.

Создаёт дефолтную душу в БД, если её нет. Не пересобирает знания категории `self`.

**Fail-fast:** функциональные сбои → ERROR + сообщение в UI. WARN — только для ресурсов.

---

## 5. Роли и сущности

### Пользователь

Единственный человек, работающий с приложением. Владелец данных. Разрешает конфликты, задаёт темы, управляет саммари, подтверждает предложения по душе, курирует знания, редактирует сущности через UI.

### Ассистент

LLM-агент, ведущий диалог. Имеет характер и стиль (душа), учитывает профиль пользователя, опирается на знания при retrieval.

### Система

Совокупность приложения, задач, сервисов и хранилища. Выполняет автоматические процессы (архивация, суммаризация, рефлексия, обновление профиля) без участия пользователя, кроме точек разрешения конфликтов и подтверждения правок души.

---

## 6. Соглашения именования

### Идентификаторы

- `summary_id` — 8 hex.
- `session_id` — `session-` + 6 hex (например, `session-a1b2c3`).
- `topic_id` — kebab-case, латиница, без пробелов (например, `opencode-memory`).
- `operation_id` — `op-` + 6 hex.
- `event_id` — `ev-` + 8 hex.
- `artifact_id` — `ar-` + 8 hex.
- `knowledge_id` — `kn-` + 8 hex.
- `proposal_id` — `sp-` + 8 hex.
- `run_id` — `run-` + 8 hex.
- `brief_id` — `br-` + 8 hex.

### Slug

- Формат: `kebab-case`, латиница, ≤ 50 символов.
- Используется для отображения и экспорта (имя файла при `/export`), не как идентификатор.
- При коллизии — суффикс `-2`, `-3`.

### Архивы

- Формат: `session-<id>.zip`.
- Разбивка: `archives/YYYY-MM-DD/`.

### Логи внешних инструментов

- Формат: `YYYY-MM-DD-<tool>-<HHMMSS>.log`.

### Промпты

- Формат: `<task>.md` в `workspace/prompts/`.

### Экспорт в markdown

- Душа, профиль, знания, артефакты, саммари: `<slug>.md`.
- L3-обзор темы: `topics/<topic>/L3-overview.md`.
- Имена файлов — производные от slug; не участвуют в идентификации сущностей.

---

## 7. Что НЕ является термином проекта

- **«Заметка»** — используйте «саммари», «артефакт» или «знание».
- **«Проект»** — используйте «тема» (кроме контекста пользователя).
- **«Память»** — уточняйте: «саммари», «архив», «знание».
- **«Агент»** — в проекте только задачи и сервисы. Исключение — «внешний инструмент».
- **«MCP-сервер»** — не используется. Web Search — нативный Java.
- **«Router»** — используйте «Greeting-router».
- **«Fallback»** — **не используется** (fail-fast). Если что-то недоступно — падает с ошибкой.
- **«Deferred»** — как имя файла не используется. Сохраняется только как атрибут брифа `deferred: true`.
- **«Frontmatter»** — не используется. Метаданные в БД.
- **`file_schema_version`** — не существует. Версия схемы БД — таблица `schema_version` (единственная версия, `D-ALL-IN-SQLITE`).
- **`db_schema_version`** как имя таблицы/поля — не используется. Понятие «версия схемы БД» относится к таблице `schema_version`.
- **«Laya»**, **«Jev»**, **«Mermaid»**, **«GraalJS»**, **«Batik»**, **«SsrfFilter»** — заменены. См. `PlantUML`, `JFreeChart`, `MediaFetcher`.
- **`/soul edit`** — команда не вводится (`D-SOUL-EDIT-COMMAND`). Используйте `/edit soul` или кнопку в `SoulView`.

---

## 8. Связанные документы

- `CONCEPT.md` — общее видение, принципы.
- `INVARIANTS.md` — инварианты проекта.
- `REQUIREMENTS.md` — требования.
- `DATA_MODEL.md` — схема SQLite.
- `WORKFLOWS.md` — бизнес-процессы.
- `ARCHITECTURE.md` — слои, задачи, модели.
- `ROADMAP.md` — порядок реализации.
- `INDEX.md` — сводная таблица шагов.
- `DECISIONS.md` — принятые решения.
- `ralph/PROMPT.md` — инструкция агенту.