# REQUIREMENTS.md — Remembrancer

## 1. Область применения

Функциональные и нефункциональные требования к приложению. Основа для проектирования, разработки и приёмки.

**MVP = Phase 0–20** (см. `ROADMAP.md`, `INDEX.md`). Все FR входят в MVP, кроме явно помеченных как отложенные (§6).

**Правило ссылок.** `REQUIREMENTS.md` — владелец требований (FR/NFR) и acceptance criteria (AC). Downstream-документы (`ROADMAP`, `INDEX`, `phases/*`) ссылаются на `FR-*` и `NFR-*`, а не пересказывают их. Технические решения — `D-*` в `DECISIONS.md`. Инварианты — `I-*` в `INVARIANTS.md`. Схема — `DATA_MODEL.md`. Сценарии — `WORKFLOWS.md`. Слои — `ARCHITECTURE.md`. При конфликте: `DECISIONS.md` → `GLOSSARY.md` → `DATA_MODEL.md` → `REQUIREMENTS.md`.

**E1-констрейнты** (schema-level) вынесены в `INVARIANTS.md §2`; FR ссылаются на `I-*`, а не дублируют `CHECK`.

---

## 2. Функциональные требования

### 2.1 Диалог (dialog)

**FR-D-01.** Диалог в одном окне JavaFX.
**FR-D-02.** История сессии — в `chat_memory` (SQLite), доступна в течение сессии.
**FR-D-03.** Ответы стримятся в UI.
**FR-D-04.** Lazy retrieval: в контекст — только душа, сжатый профиль, L3 темы, список названий саммари, оглавление знаний. Содержимое — через `@Tool`.
**FR-D-05.** Слэш-команды. Полный список — `README.md §Команды`.
**FR-D-06.** Автоопределение темы через greeting-router; при низкой уверенности — выбор из списка.
**FR-D-07.** Активная тема — в заголовке чата.
**FR-D-08.** При новой сессии с незакрытой — предложить завершить или продолжить.
**FR-D-09.** Результат отложенной операции — в чате.
**FR-D-10.** Профиль пользователя и душа используются в ответах.
**FR-D-11.** При конфликте знаний и саммари приоритет — у знаний; LLM указывает на противоречие.
**FR-D-12.** Каждая слэш-команда имеет естественно-языковой аналог через `@Tool`. Полная таблица соответствия — в `ROADMAP.md Phase 20` и `DECISIONS.md` (D-FULL-NL-MAPPING).
**FR-D-13.** Input guardrails выполняются **внутри цепочки `ChatClient` до вызова модели** (D-GUARDRAILS-IN-CHAIN). При `deny` модель не вызывается, исключение `GuardrailDeniedException` доходит до UI, ответ ассистента не сохраняется.
**FR-D-14.** UI блокируется оверлеем «Идёт обработка…» **только при `processing.step ∈ {archive, summarize, persist}`** (D-REFLECTION-NON-BLOCKING-UI, I-23). Во время рефлексии UI остаётся доступным; статус отображается в статус-баре.
**FR-D-15.** При сбое LLM во время диалога — ERROR в UI, без отложенного повтора. Реплика пользователя сохраняется в `messages`; ответ не ставится в `pending_operations` (D-DIALOG-NO-QUEUE, I-22).

### 2.2 Сохранение диалога (raw-persist)

**FR-RP-01.** Каждая реплика пишется в `messages` (SQLite) транзакционно. `.jsonl.tmp` не используется.
**FR-RP-02.** При завершении сессии `messages.json` и `metadata.json` упаковываются в `archives/YYYY-MM-DD/session-<id>.zip`.
**FR-RP-03.** Архив содержит полный диалог и метаданные (см. `DATA_MODEL §4`).
**FR-RP-04.** Архивы иммутабельны.
**FR-RP-05.** Crash-сессия (`sessions.ended_at IS NULL`) при старте закрывается с `end_reason = crash`; архивируется; суммаризация идёт по общему сценарию.
**FR-RP-06.** В архив и SQLite — только `user.content` и `assistant.content`. Tool-calls, tool-responses, thinking не сохраняются (I-15).
**FR-RP-07.** Сессия без реплик при завершении закрывается с `ended_at`, `end_reason`, `message_count=0`; архив не создаётся (D-SESSION-WITHOUT-MESSAGES).
**FR-RP-08.** Активная сессия имеет `ended_at IS NULL` и `end_reason IS NULL`. Завершённая — оба заполнены (D-SESSION-ACTIVE-NULLABLE, I-1, I-2).

### 2.3 Суммаризация (summarize)

**FR-S-01.** После завершения сессии запускается суммаризация.
**FR-S-02.** Суммаризация определяет затронутые темы.
**FR-S-03.** Для каждой темы — отдельное саммари.
**FR-S-04.** Саммари — запись в `summaries` с метаданными (`revision`, `content_hash`) и содержимым (решения, факты, открытые вопросы). Обновление FTS5 (`summaries_fts`, I-18) и `vec_embeddings` (`scope='summary'`, I-16) — в одной транзакции.
**FR-S-05.** Привязка к теме через `topic_id`; L3 — `session_id = NULL` (I-12).
**FR-S-06.** Все новые саммари — `on_clarification`.
**FR-S-07.** Structured output (JSON Schema) для парсимости.
**FR-S-08.** Сбой суммаризации → операция в `pending_operations` (тип `summarize`).

### 2.4 Приветствие и выбор темы (greeting-router)

**FR-G-01.** При старте: если есть необработанный бриф (`deferred=0`) — показывается бриф; иначе — приветствие с итогом.
**FR-G-02.** Определение темы — список активных тем для выбора. Авто-выбор по эмбеддингам (`nomic-embed-text`, cosine) — Phase 4 (D-GLINER-RETIRED).
**FR-G-03.** При неуверенности — кнопки с темами + «Создать новую».
**FR-G-04.** Явное задание темы через `/topic`.
**FR-G-05.** Возможность начать чат без темы (`topic_id = NULL`).
**FR-G-06.** Список тем по умолчанию — в конфигурации.
**FR-G-07.** Сбой определения темы (Phase 4: недоступность эмбеддингов) → операция падает с ERROR. Fallback не используется (D-FAIL-FAST).

### 2.5 Поиск (search)

**FR-SR-01.** Поиск по саммари, артефактам, знаниям.
**FR-SR-02.** Scope: в теме или глобально; знания — всегда глобально.
**FR-SR-03.** `/search <query>` — глобальный поиск.
**FR-SR-04.** Результаты — с типом (📝 / 📄 / 📚) и ссылкой; для знаний — `sources`.
**FR-SR-05.** Саммари — RRF (FTS5 + vector). Знания и артефакты — cosine similarity по `vec_embeddings`.
**FR-SR-06.** При равном `score` — приоритет knowledge > summary > artifact (I-19).
**FR-SR-07.** Web Search и URL Fetch — нативные Java `@Tool`. Защита от SSRF для URL — через `MediaFetcher` из Spring AI (D-SSRF-SPRING-AI, I-30). Для локальных путей — `FileAccessValidator` (D-LOCAL-PATH-VALIDATOR, I-29).

### 2.6 Рефлексия (reflection)

**FR-R-01.** Запуск по расписанию (ночью) или вручную (`/reflect`, `/reflect user`).
**FR-R-02.** Этапы: L1 (внутри темы) → L2 (между темами) → L3 (обзоры) → reflect-user → reflect-soul → reflect-knowledge.
**FR-R-03.** Детекция противоречий: эмбеддинг-фильтр + NLI.
**FR-R-04.** Результат — `contradicts[]` в саммари.
**FR-R-05.** Саммари без противоречий → `saved`; с противоречиями → `on_clarification`.
**FR-R-06.** Результаты — в таблицах `reflection_runs` и `pending_briefs` в SQLite.
**FR-R-07.** Рефлексия отображается в статус-баре и **не блокирует UI** (D-REFLECTION-NON-BLOCKING-UI, I-23). Оверлей `OverlayBlocker` применяется только при `processing.step ∈ {archive, summarize, persist}`.
**FR-R-08.** **Fail-fast:** при недоступности NLI или LLM — вся рефлексия падает. Бриф содержит `failed_reason`. Не «продолжаем без NLI/L3/user/soul». Пользователь исправляет причину и запускает `/reflect` вручную (D-NO-FALLBACK-REFLECTION, I-21).
**FR-R-09.** `reflect-knowledge` формирует два списка в брифе: `reviews[]` (откладываемо) и `self_stale[]` (неоткладываемо).
**FR-R-10.** L3 обновляется через `UPDATE summaries` (`level='L3'`). При изменении содержимого инкрементируется `revision`, обновляется `content_hash`, запись добавляется в `l3_history` (формат `{topic_id, revision, updated_at, content_hash}`, D-L3-REVISION-HISTORY, D-L3-HISTORY-LOCATION, I-6, I-11).

### 2.7 Утренний бриф

**FR-B-01.** Формируется после рефлексии.
**FR-B-02.** Показывается при следующем открытии UI вместо приветствия.
**FR-B-03.** Содержит: статистику, `contradictions[]`, `reviews[]`, `self_stale[]`, `soul_proposals[]`, `failed_reason` (если упала).
**FR-B-04.** Пользователь может отложить бриф (`deferred=1`); доступ через `/brief`.
**FR-B-05.** Новая рефлексия не перезаписывает отложенный бриф; новый добавляется в таблицу `pending_briefs`.
**FR-B-06.** `self_stale[]` повторяется в каждом брифе, пока не обновлено (I-24 → NFR-R-07).

### 2.8 Просмотр и управление саммари

**FR-M-01.** Дерево тем в левой панели.
**FR-M-02.** Список саммари темы: L3 → L2 → L1 (хронологически).
**FR-M-03.** Одинарный клик — просмотр содержимого в чате.
**FR-M-04.** Кнопка «В редактор» открывает `MarkdownEditorDialog`; сохранение — через `EditService` (D-EDIT-SERVICE-SUMMARY). Для L1/L2 — без смены статуса; для L3 — `revision++`, обновление `content_hash`, запись в `l3_history`.
**FR-M-05.** Кнопки: «Удалить», «Перегенерировать», «Перепривязать».
**FR-M-06.** Экран обработки архива: показать существующие саммари, создать новые, перегенерировать, удалить.
**FR-M-07.** Ручная пометка `saved`.
**FR-M-08.** Удаление саммари не удаляет архив.

### 2.9 Артефакты

**FR-A-01.** Сохранение заметок, выдержек, результатов поиска, черновиков в теме.
**FR-A-02.** Артефакт — запись в таблице `artifacts` (`artifact_id`, `topic_id`, `type`, `title`, `content`, `source`, `tags`, `created`, `updated`).
**FR-A-03.** Типы: `note`, `excerpt`, `search_result`, `draft`.
**FR-A-04.** Не участвуют в рефлексии.
**FR-A-05.** `@Tool`: `saveArtifact`, `listArtifacts`, `readArtifact`.
**FR-A-06.** Индексируются в `vec_embeddings` (`scope='artifact'`) в одной транзакции с записью (D-VEC-UNIQUE-LOGICAL-KEY, I-13, I-17).
**FR-A-07.** Удаление и перепривязка к другой теме.
**FR-A-08.** Promotion артефакта в знание через `@Tool promoteToKnowledge` или `/knowledge from`. Создаётся знание с `source=artifact:<id>`, URL из артефакта → в `sources`, `needs_review=1`.
**FR-A-09.** Редактирование артефакта через UI-редактор (`EditService`, WF-23).

### 2.10 Знания

**FR-K-01.** Курируемая база постоянной информации (документация, репозитории, знания о себе, общие факты).
**FR-K-02.** Scope: `global` или `<topic_id>` (тематическое знание). Знание — запись в таблице `knowledge`.
**FR-K-03.** Категории (enum): `self`, `tool`, `repo`, `general`.
**FR-K-04.** Ключевые поля: `sources`, `review_after`, `commit_hash` (только `self`, nullable), `needs_review`, `source` (при promotion). Поле `verified_at` отсутствует (D-NO-VERIFIED-AT).
**FR-K-05.** Не участвуют в рефлексии L1/L2/L3, не имеют статусов `saved`/`on_clarification`.
**FR-K-06.** Содержимое — по запросу LLM через `@Tool readKnowledge`. В контексте — только оглавление знаний.
**FR-K-07.** Включены в `/search` с иконкой 📚.
**FR-K-08.** При первом запуске — `KnowledgeInitializer` записывает в таблицу `knowledge` структуру и категорию `self` из hardcoded шаблонов. При последующих — только проверка существования (D-F5, I-33).
**FR-K-09.** Команды: `/knowledge add/open/verify/postpone/refresh/from/stale/self/tools`. Список — `README.md §Команды`.
**FR-K-10.** `/knowledge stale` — знания с истёкшим `review_after` или `needs_review=1`.
**FR-K-11.** Дефолт `review_after` — `now + 3 месяца`. `/knowledge verify` обновляет `review_after = now + 3 месяца`, `needs_review=0`. `/knowledge postpone` — `now + duration` (`1y|6m|3m|1m|1w`).
**FR-K-12.** Знания категории `self` содержат `commit_hash` (полный git-хэш). Вне git-репозитория `commit_hash = NULL`; `self_stale[]` пуст, не считается сбоем (D-COMMIT-HASH-NULLABLE, I-8).
**FR-K-13.** `/knowledge refresh <id>` — fetch `sources`, diff, решение пользователя. HTTP-режимы (D-HTTP-KNOWLEDGE-FAILURE-MODES): 404 → `needs_review=1`; 5xx/сеть → ERROR без пометки.
**FR-K-14.** `/knowledge refresh self` — пересборка категории `self` из шаблонов; обновление `commit_hash` (если в git).
**FR-K-15.** `/knowledge refresh all` — пакетный refresh.
**FR-K-16.** Редактирование знания через UI-редактор (`EditService`, WF-23), включая обновление эмбеддинга (I-17). `review_after` не меняется.

### 2.11 Векторный индекс

**FR-IDX-01.** Эмбеддинги хранятся в единой виртуальной таблице `vec_embeddings` (`vec0`, `sqlite-vec`) с metadata-колонками `scope` (`summary` | `knowledge` | `artifact`) и `entity_id` (доступны в `WHERE` KNN-запроса), а также auxiliary-колонками `+model`, `+updated_at` (D-VEC-SCOPE-METADATA). Размерность вектора — 768 (D-EMBEDDINGS-LOCAL-ONLY, I-14).
**FR-IDX-02.** Индексация при создании/изменении сущности — в одной транзакции с основной записью; пересборка через `/reindex`.
**FR-IDX-03.** `vec0` не поддерживает `ALTER`. Изменение схемы — только через `DROP`/`CREATE`/re-embed (D-VEC0-ALTER-DESTRUCTIVE).
**FR-IDX-04.** Загрузка расширения `sqlite-vec` — через `enableLoadExtension(true)` + `load_extension("vec0")` (D-SQLITE-VEC-EXTENSION).
**FR-IDX-05.** Логический ключ `(scope, entity_id)` — уникален; перед `INSERT` старая запись удаляется (D-VEC-UNIQUE-LOGICAL-KEY, I-13).

### 2.12 Календарь и напоминания

**FR-C-01.** Локальное хранение событий — таблица `calendar_events` в SQLite.
**FR-C-02.** Создание, редактирование, удаление.
**FR-C-03.** Напоминания за N минут/часов/дней (дефолт — 15 минут).
**FR-C-04.** Уведомление в чате при наступлении.
**FR-C-05.** `@Tool`: `listEvents`, `createEvent`, `findEvent`, `deleteEvent`.
**FR-C-06.** Экспорт в `.ics` — опционально.
**FR-C-07.** Календарь может отображаться в окне CalendarFX (опционально).
**FR-C-08.** Догоняющие напоминания: пропущенные за 24 часа показываются одним сообщением при старте.
**FR-C-09.** Валидация при создании/редактировании: `end ≥ start` (если задан `end`), `repeat_until ≥ start` (если задан `repeat_until`). Нарушение → ERROR, запись не создаётся (D-CALENDAR-VALIDATION, I-7).

### 2.13 Профиль пользователя

**FR-U-01.** Хранится в таблице `user_profile` (одна строка, I-3).
**FR-U-02.** Содержит: интересы, стиль общения, эмоциональный фон, открытые предпочтения.
**FR-U-03.** Обновление ночью (`reflect-user`) с чанкованием по дням; вручную — `/reflect user`.
**FR-U-04.** Сжатая версия в контексте диалога; полная — через `@Tool getProfile`.
**FR-U-05.** Просмотр через `/profile`, редактирование через UI-редактор (`EditService`, WF-23).
**FR-U-06.** Профиль не меняет душу автоматически.

### 2.14 Душа

**FR-SO-01.** Хранится в таблице `soul` (одна строка, I-3): `content`, `version`, `updated`. Секции: `## Характер`, `## Ценности`, `## Стиль`.
**FR-SO-02.** Используется в системном промпте.
**FR-SO-03.** Меняется только с согласия пользователя (I-32).
**FR-SO-04.** Предложения формируются ночью (`reflect-soul`) и записываются в таблицу `soul_proposals` (`status=pending`).
**FR-SO-05.** Пользователь может принять (`/soul apply`), отклонить (`/soul reject`), отредактировать через UI-редактор (`/edit soul` или кнопка в `SoulView`; D-SOUL-EDIT-COMMAND). Команда `/soul edit` не вводится.
**FR-SO-06.** История версий не хранится — только `version` и `applied_at` в `soul_proposals` (D-E4).

### 2.15 Внешние инструменты

**FR-EXT-01.** Запуск CLI-инструментов из белого списка (I-28).
**FR-EXT-02.** `@Tool runExternalAgent(name, task, cwd?, timeout?)`.
**FR-EXT-03.** Результат (stdout/stderr, усечено до 1 МБ) — в чат. stdout очищается от result-marker тегов.
**FR-EXT-04.** Логи в `workspace/logs/external/`, аудит в `audit.jsonl` (I-31).
**FR-EXT-05.** Headless-режим.
**FR-EXT-06.** cwd — параметр или `workspace/`; env — whitelist (`PATH`, `HOME`, `LANG`).
**FR-EXT-07.** Result-marker: `<result path="..." type="image|text|log"/>`. Проверка path:
- URL → `MediaFetcher` (Spring AI, D-SSRF-SPRING-AI, I-30);
- локальный файл → `FileAccessValidator` (whitelist директорий и расширений, лимит 10 МБ, D-LOCAL-PATH-VALIDATOR, I-29).
**FR-EXT-08.** Команды `/tools`, `/run`, `/logs`.

### 2.16 Очередь отложенных операций

**FR-Q-01.** Хранится в `pending_operations`.
**FR-Q-02.** Операция попадает в очередь при временном сбое. Тип `dialog` не используется (D-DIALOG-NO-QUEUE, I-22).
**FR-Q-03.** Auto-retry с backoff: 1 мин → 5 → 15 → 1 час (I-26).
**FR-Q-04.** Retry по событию «ресурс доступен».
**FR-Q-05.** Ручной retry: `/pending`, `/retry <id>`, `/retry all`, `/cancel <id>`.
**FR-Q-06.** `attempts` с 1; `failed` после 4 попыток (I-4, I-25).
**FR-Q-07.** Идемпотентность (I-27).
**FR-Q-08.** Retry-операции **не блокируют UI**, но сериализуют запись через writer-pool (D-CONCURRENCY).
**FR-Q-09.** Проверка очереди при старте.
**FR-Q-10.** Результат — в чате.

### 2.17 Pre-flight check

**FR-PF-01.** Проверка критичных ресурсов: LLM, модели, workspace, SQLite, `sqlite-vec` extension, `processing`, `pending_operations`, версия схемы БД (таблица `schema_version`), душа, структура БД.

**Критичные проверки:**
- LLM, модели, workspace, SQLite, `sqlite-vec`;
- **NLI** — критичная, если `remembrancer.reflection.enabled=true` (default). Заменяет D-NLI-NOT-CRITICAL (D-NLI-CRITICAL-IF-REFLECTION).

**Условные проверки:** внешние CLI — если whitelist не пуст.
**FR-PF-02.** Критичные ошибки блокируют запуск; экран диагностики (I-24).
**FR-PF-03.** WARN — только для ресурсов (RAM, диск); не блокирует.
**FR-PF-04.** Фоновая проверка LLM раз в 30 секунд.
**FR-PF-05.** Проверка моделей перед тяжёлыми операциями.
**FR-PF-06.** `@Tool checkSystemResources()`.
**FR-PF-07.** При включённой рефлексии NLI обязательна: модель должна быть загружена до открытия `MainWindow`.

### 2.18 Версионирование

**FR-V-01.** Единственная версия схемы БД — таблица `schema_version` (Flyway). `file_schema_version` не существует (D-ALL-IN-SQLITE). Имя `db_schema_version` как таблицы/поля не используется.
**FR-V-02.** Проверка при старте.
**FR-V-03.** При расхождении — Flyway-миграция.
**FR-V-04.** Бэкап `workspace/remembrancer.db` перед миграцией.
**FR-V-05.** Миграция `vec_embeddings` — разрушительная (`DROP`/`CREATE`/re-embed), выполняется только при явной смене модели эмбеддингов (D-VEC0-ALTER-DESTRUCTIVE).

### 2.19 Мультиязычность

**FR-I18N-01.** Все UI-строки в `ResourceBundle`.
**FR-I18N-02.** Русский — по умолчанию; английский — опционально.
**FR-I18N-03.** Новый язык — новый `.properties` без изменений кода.

### 2.20 Изображения

**FR-IMG-01.** `ImageMessage` в `ChatView`.
**FR-IMG-02.** `@Tool showImage(path, caption)`.
**FR-IMG-03.** Валидация path через `FileAccessValidator` (D-LOCAL-PATH-VALIDATOR, I-29): whitelist директорий (`workspace/`, `~/Downloads/`, `/tmp/`), whitelist расширений (png/jpg/jpeg/gif/webp/svg), лимит 10 МБ.
**FR-IMG-04.** Result-marker `type="image"` показывает изображение автоматически.
**FR-IMG-05.** Клик — открытие во внешнем просмотрщике.

### 2.21 Диаграммы и графики

**FR-DIA-01.** `@Tool generateDiagram(code)` — PlantUML для схем и диаграмм. `@Tool generateChart(spec)` — JFreeChart для графиков данных.
**FR-DIA-02.** Рендеринг: PlantUML → SVG headless с ELK layout (встроен в `plantuml.jar` с V1.2024.6, Graphviz не требуется). JFreeChart → SVG (через JFreeSVG) / PNG. Отображение через `ImageMessage`. Без Docker (D-PLANTUML-ELK, D-MERMAID-REPLACED-ADDENDUM).
**FR-DIA-03.** Поддерживаемые типы PlantUML: sequence, activity, gantt, mindmap. Class/component — с пометкой о возможных артефактах раскладки.
**FR-DIA-04.** **Failure modes:**
- Инфраструктурный сбой (PlantUML или JFreeChart не загрузился) → ERROR в UI.
- Per-diagram сбой (невалидный код от LLM) → показать код как код-блок с пометкой.

### 2.22 Голос

**FR-VO-01.** Push-to-talk (кнопка «🎤»).
**FR-VO-02.** STT-движок по умолчанию — Whisper JNI (`GiviMAD/whisper-jni`, `ggml-base`), зарегистрированный через Speech SPI как `BUILTIN` (D-PLUGIN-BUILTIN-SOURCE). Пользователь может выбрать другой движок, установленный плагином.
**FR-VO-03.** TTS-движок по умолчанию — Voices (ONNX), кнопка «🔊» на репликах; сторонний движок подключается тем же SPI.
**FR-VO-04.** Индикаторы: **«Слушаю…» → «Распознаю…» → «Думаю…» → «Говорю…»** (D-VOICE-INDICATORS-ORDER).
**FR-VO-05.** Настройки: движок, модель (включая региональную), язык, голос, скорость.
**FR-VO-06.** **jpackage:** native-библиотеки Whisper извлекаются из JAR при сборке, упаковываются в `app/native/`, загрузка через `System.load()` (D-WHISPER-JPACKAGE).
**FR-VO-07.** Аудиоустройства открывает только ядро (`AudioService`): движок получает и возвращает байты, микрофон и колонки ему недоступны (D-PLUGIN-AUDIO-IN-CORE).

### 2.23 Decision-слой

**FR-JEV-01.** Децентрализованный decision-слой. Заменяет Laya/Jev. Распределение 10 точек по четырём механизмам.
**FR-JEV-02.** 10 точек: greeting-router, gate tool calls, model router, tool selection, judge, queue prioritization, reflection check, RAG post-processor, input guardrails, confidence gating.
**FR-JEV-03.** Распределение:
- **Эмбеддинги (`nomic-embed-text`):** greeting-router (Phase 4).
- **Spring AI advisors + правила:** input guardrails (`RulesGuardAdvisor` + `LlmJudgeGuardAdvisor`, D-GUARDRAILS-IN-CHAIN).
- **LLM-судья:** confidence gating (`ConfidenceService`, `judgeAnswerChatClient`).
- **Spring AI встроенные:** gate tool calls (`ToolCallingAdvisor` + `ToolExecutionEligibilityChecker`), tool selection (`ToolSearchToolCallingAdvisor`).
- **Основная LLM:** judge, RAG post-processor, model router.
- **Правила:** queue prioritization, reflection check.
**FR-JEV-04.** Input guardrails — детерминированные правила (пусто, длина, `denylist`) плюс LLM-судья на `qwen2.5:7b-instruct` (temperature 0.0). Задержка судьи — один LLM-вызов до генерации (D-GUARDRAILS-IN-CHAIN).
**FR-JEV-05.** Типизированные решения: `JudgeVerdict` (allowed/reason), `ConfidenceVerdict` (score/reason). Нарушение — `GuardrailDeniedException` с причиной `RULE` или `JUDGE`.
**FR-JEV-06.** **Fail-fast:** сбой LLM-судьи (недоступность модели, невалидный JSON) → операция падает без fallback (D-FAIL-FAST).
**FR-JEV-07.** Порог confidence gating конфигурируем (`remembrancer.confidence.threshold`).
**FR-JEV-08.** Input guardrails выполняются внутри цепочки `ChatClient` — до вызова модели: отклонённый запрос не тратит токены, не попадает в историю диалога и не сохраняется как ответ ассистента (D-GUARDRAILS-IN-CHAIN, I-44, I-45).

### 2.24 UI-редактор

**FR-EDIT-01.** Диалоговое окно редактирования (`MarkdownEditorDialog`) для души, профиля, знаний, артефактов и **саммари (включая L3)** (D-EDIT-SERVICE-SUMMARY).
**FR-EDIT-02.** Markdown-редактор (RichTextFX) + live-превью (commonmark + WebView).
**FR-EDIT-03.** Сохранение — через `EditService` в транзакции через writer-pool. Для знаний/артефактов — пересчёт эмбеддинга в той же транзакции (I-17).
**FR-EDIT-04.** Для души — `version++`, `updated=now`. Для знаний — `updated=now`, без изменения `review_after`. Для L3-саммари — `revision++`, обновление `content_hash`, запись в `l3_history` (D-EDIT-SERVICE-SUMMARY, D-L3-REVISION-HISTORY, I-6).
**FR-EDIT-05.** Команда `/edit <entity> <id>` и NL-аналог («отредактируй душу»).
**FR-EDIT-06.** Экспорт/импорт markdown (`/export soul`, `/export knowledge <id>`, `/export l3 <topic>`, `/import`) — опционально, через тот же `EditService`.
**FR-EDIT-07.** Редактор недоступен только при `processing.step ∈ {archive, summarize, persist}` (D-REFLECTION-NON-BLOCKING-UI, I-23). Во время рефлексии редактор доступен.
**FR-EDIT-08.** Валидация: для души — обязательные секции; для знаний — `display_name`, `category`.

### 2.25 Конкурентность

**FR-CONC-01.** Writer-pool: `maximumPoolSize=1`. Read-pool: 4–8. `journal_mode=WAL`, `busy_timeout=5000`, `synchronous=NORMAL`, `foreign_keys=ON` (D-CONCURRENCY).
**FR-CONC-02.** Все записи проходят через `ConcurrencyGuard` (writer-lock).
**FR-CONC-03.** UI блокируется оверлеем **только при `processing.step ∈ {archive, summarize, persist}`** (D-REFLECTION-NON-BLOCKING-UI, I-23). Во время рефлексии UI не блокируется.
**FR-CONC-04.** Retry-операции не блокируют UI, но сериализуют запись через writer-pool.

### 2.26 Плагины

**FR-PLG-01.** `plugin.api` — пакет внутри единственного Gradle-модуля (NFR-P-08): `Plugin`, `PluginDescriptor`, `ApiVersion`, `Permission`, `PluginContext`, `ToolContribution`, `CommandContribution`, `I18nContribution`. Вендорных типов (Spring AI, ONNX, JavaFX) в контрактах нет (D-PLUGIN-NO-VENDOR-IN-API).
**FR-PLG-02.** Плагин — POJO, обнаруживаемый через `ServiceLoader` из `plugins/*.jar`; не Spring-бин и не дочерний контекст (D-PLUGIN-POJO). Класслоадер фильтрующий: видит только JDK и `plugin.api`.
**FR-PLG-03.** Включение плагина требует явного согласия пользователя с перечнем разрешений; согласие хранится в `plugins.consent_at`. Плагин без `Permission.NATIVE_LIB` не может загрузить нативную библиотеку.
**FR-PLG-04.** Сбой плагина изолирован: ERROR в журнал, `plugins.last_error`, плагин отключается, ядро продолжает работу (исключение из `NFR-R-04`).
**FR-PLG-05.** Включение и выключение установленного плагина применяются без перезапуска и без выгрузки класслоадера; замена JAR, установка нового плагина и смена `ApiVersion` требуют перезапуска, о чём UI сообщает причиной (D-PLUGIN-RESTART-FOR-CODE).
**FR-PLG-06.** Реестры вкладов адресуются по `{pluginId, generation}` и резолвятся в момент вызова, без кэшированных ссылок (I-53, I-54).
**FR-PLG-07.** Каталоги `plugins/` и `plugins/data/` входят в профиль (`PLUGIN`, `MERGE`); `plugins/native/` и `plugins/.pending/` — `DERIVED` и в профиль не входят.
**FR-PLG-08.** Установка и обновление идут через стейджинг `plugins/.pending/` с проверкой `manifest_sha256` и `ApiVersion`; `/plugins install` недоступен через natural language (D-PLUGIN-NO-NL-INSTALL).
**FR-PLG-09.** Инструменты плагинов подключаются только к диалоговому `ChatClient`; клиенты судьи и задач получают статический набор (D-PLUGIN-DIALOG-TOOLS-ONLY).

---

## 3. Нефункциональные требования

### Локальность

**NFR-L-01.** По умолчанию — без облаков. Облачные LLM, Web Search — опционально.
**NFR-L-02.** Смена LLM-провайдера — одной конфигурационной настройкой, без смены стартера.
**NFR-L-03.** Встроенные движки NLI, Whisper и Voices — всегда локальные и сети не используют. Сторонний плагинный движок обязан объявить `Permission.NETWORK`, если обращается в сеть; это разрешение показывается в диалоге согласия (D-PLUGIN-SECURITY).
**NFR-L-04.** Эмбеддинги всегда локальные: модель `nomic-embed-text`, размерность 768 (D-EMBEDDINGS-LOCAL-ONLY, I-14). Облачные LLM используются только для генерации текста и не влияют на векторный индекс.
**NFR-L-05.** Данные — в SQLite (`remembrancer.db`).

### Платформа

**NFR-P-01.** Java 25, Spring Boot 4.x, Gradle (Kotlin DSL, Version Catalog). **OpenJDK 25** — достаточно. GraalVM не требуется (D-GRAALVM-OPTIONAL).
**NFR-P-02.** JavaFX, нативное оконное приложение.
**NFR-P-03.** Хранение: SQLite; файлы — только архивы, промпты, generated, логи.
**NFR-P-04.** Docker не требуется (D-A4).
**NFR-P-05.** Браузер не требуется.
**NFR-P-06.** Python, Node.js, uvx не требуются.
**NFR-P-07.** Web Search, URL Fetch, календарь — нативно на Java (без MCP, D-F7).
**NFR-P-08.** Один Gradle-модуль.

### Производительность

**NFR-PF-01.** Первый токен ответа < 3 сек (локальная LLM).
**NFR-PF-02.** Guardrails (правила + LLM-судья) добавляют не более одного LLM-вызова до генерации.
**NFR-PF-03.** Суммаризация сессии ≤ 5 мин.
**NFR-PF-04.** Поиск по саммари (RRF) < 150 мс при 5000 записях.
**NFR-PF-05.** Pre-flight < 10 сек.
**NFR-PF-06.** Retrieval `@Tool` < 200 мс.
**NFR-PF-07.** Рендеринг PlantUML/JFreeChart < 2 сек.
**NFR-PF-08.** STT (`ggml-base`) < 5 сек на 10-секундную реплику.

### Надёжность

**NFR-R-01.** Crash: реплики восстанавливаются из `messages`; сессия закрывается с `end_reason = crash`; теряются только tool-calls и thinking.
**NFR-R-02.** Архивы записываются атомарно (`.zip.tmp` → `.zip`).
**NFR-R-03.** Фоновые процессы идемпотентны (I-27).
**NFR-R-04.** **Fail-fast:** функциональные сбои → ERROR + сообщение в UI. WARN — только для ресурсов (D-FAIL-FAST).
**NFR-R-05.** Висящая запись `processing` → предложить восстановление при старте.
**NFR-R-06.** Брифы и отложенные операции не теряются при выключении.
**NFR-R-07.** `self_stale` повторяется в каждом брифе, пока не обновлено.

### Безопасность

**NFR-S-01.** Локальный однопользовательский режим, без аутентификации.
**NFR-S-02.** Не открывает входящих портов. Исходящие — только Ollama, опционально облачные LLM / Web Search.
**NFR-S-03.** Не выполняет произвольные команды. Внешние инструменты — только из whitelist (I-28). Интерпретаторы (`sh`, `bash`, `python`, `node`) запрещены в whitelist. Подписанный плагин с явно выданными разрешениями и согласием пользователя — отдельная категория доверия: он не снимает whitelist и не ослабляет защиту ядра; недоверенный код выполняется отдельным процессом (D-PLUGIN-SECURITY).
**NFR-S-04.** Защита от SSRF для URL — через `MediaFetcher` (Spring AI, D-SSRF-SPRING-AI, I-30). Для локальных путей — `FileAccessValidator` (D-LOCAL-PATH-VALIDATOR, I-29).
**NFR-S-05.** ImageMessage: whitelist директорий и расширений, лимит размера (через `FileAccessValidator`).
**NFR-S-06.** Душа, профиль, знания не меняются автоматически (кроме первичной инициализации категории `self`, I-32, I-33).

### Удобство

**NFR-U-01.** Все действия в одном окне (CalendarFX — опционально отдельно).
**NFR-U-02.** Прогресс-бар при блокировке UI.
**NFR-U-03.** Ошибки — в чате, читаемо.
**NFR-U-04.** Автодополнение команд по Tab.
**NFR-U-05.** Статус-бар: состояние LLM, модель, очередь, шаг текущей операции.
**NFR-U-06.** Splash screen с прогрессом pre-flight.
**NFR-U-07.** UI-строки в `ResourceBundle` (ru + en).

### Расширяемость

**NFR-E-01.** Модель на задачу — в конфигурации.
**NFR-E-02.** Промпты в `workspace/prompts/`, правятся без пересборки (D-A3).
**NFR-E-03.** Новые задачи не требуют изменений UI.
**NFR-E-04.** `@Tool`-методы регистрируются автоматически; наборы различаются по задачам (D-D4).
**NFR-E-05.** Белый список и категории знаний расширяемы через конфигурацию.

### Ограничения

**NFR-C-01.** Масштаб: до 50 тем, 5000 саммари, 1000 знаний.
**NFR-C-02.** Один пользователь.
**NFR-C-03.** Потери при kill — только tool-calls и thinking.
**NFR-C-04.** Windows: встроенный Whisper требует AVX2/FMA/F16C. macOS и Linux — без ограничений. Требования стороннего движка объявляет сам плагин в `capabilities()`.

---

## 4. Acceptance criteria (ключевые сценарии)

Полные сценарии — в `WORKFLOWS.md`. Здесь — краткие критерии приёмки.

**AC-1. Завершение сессии.** Архив создан, саммари в `summaries` со статусом `on_clarification`, индексы FTS5 и `vec_embeddings` обновлены, `chat_memory` очищен, показан бриф (или приветствие). Сессия имеет заполненные `ended_at` и `end_reason` (I-1).

**AC-2. Определение темы.** Первое сообщение сессии без темы → показывается список активных тем с кнопками «Создать новую» и «Без темы»; диалог не блокируется (WF-6).

**AC-3. Ночная рефлексия.** L1/L2/L3, `contradicts` записан, `saved`/`on_clarification` обновлены, `reviews[]` и `self_stale[]` в брифе. При сбое NLI или LLM — `failed_reason` (I-21). UI не блокируется; статус в статус-баре (I-23).

**AC-4. Утренний бриф.** Показывается вместо приветствия. Кнопки: конфликты, `reviews[]`, `self_stale[]`, `soul_proposals[]`.

**AC-5. Разрешение конфликта.** «Принять новое» → старое удаляется. «Оставить старое» → новое удаляется. Решение обновляется в `reflection_runs.resolutions` через `UPDATE` (D-RESOLUTIONS-UPDATE).

**AC-6. Pre-flight check.** Критичные ошибки → экран диагностики (I-24). **NLI — критичная при `remembrancer.reflection.enabled=true`** (D-NLI-CRITICAL-IF-REFLECTION).

**AC-7. Отложенная операция.** `attempts = 1` (I-25), backoff (I-26), `failed` после 4 попыток (I-4). Не блокирует UI. Тип `dialog` не используется (I-22).

**AC-8. Календарь.** Создание → таблица `calendar_events` с валидацией (I-7); напоминание → чат; догоняющие — окно 24 часа.

**AC-9. Артефакт.** Запись в `artifacts`, тип в поле `type`, индексация в `vec_embeddings` (scope=`artifact`) с уникальностью по `(scope, entity_id)` (I-13, I-17).

**AC-10. Promotion.** Артефакт → знание с `source=artifact:<id>`, `needs_review=1`.

**AC-11. Внешний инструмент.** cwd/env/лимит/result-marker. Локальные пути проверяются `FileAccessValidator` (I-29), URL — `MediaFetcher` (I-30). Аудит в `audit.jsonl` (I-31).

**AC-12. Инициализация знаний.** Первый запуск → категория `self` из шаблонов. Последующие — только проверка (I-33). Вне git `commit_hash = NULL`, не сбой (I-8).

**AC-13. Векторный поиск.** RRF (FTS5 + vector) для саммари; cosine для знаний и артефактов; приоритет knowledge > summary > artifact (I-19).

**AC-14. Мультиязычность.** Переключение языка → перерисовка из `messages_<lang>.properties`, состояние сохраняется.

**AC-15. UI-редактор.** Правка души/профиля/знания/артефакта/саммари через `MarkdownEditorDialog` → `EditService` → транзакционное обновление в БД (для знаний/артефактов — пересчёт эмбеддинга; для L3 — `revision++`, `content_hash`, `l3_history`).

**AC-16. Конкурентность.** UI блокируется оверлеем только при `processing.step ∈ {archive, summarize, persist}` (I-23). Во время рефлексии UI доступен. Retry-операции выполняются в фоне, не блокируя UI.

**AC-17. Голос.** Индикаторы в порядке: Слушаю → Распознаю → Думаю → Говорю.

**AC-18. PlantUML.** Рендеринг sequence/activity без Graphviz через ELK. Class/component — с пометкой о возможных артефактах.

---

## 5. Привязка FR к фазам

Фазы соответствуют `ROADMAP.md` (D-PHASE-RESTRUCTURE). Сводная таблица шагов — `INDEX.md`.

| Фаза | FR |
|---|---|
| 0. Скелет + spike внешних зависимостей | FR-PF-01..03 (частично), NFR-P-01..08, FR-CONC-01 (инфраструктура), FR-IDX-04; spike — `D-SPIKE-EXTERNAL-DEPS` |
| 1. Диалог и raw-persist | FR-D-01..04, FR-D-15, FR-RP-01..08, FR-D-09 |
| 2. Суммаризация | FR-S-01..08, FR-M-01..03, FR-M-08 |
| 3. Темы + guardrails + confidence | FR-G-01..07, FR-D-06..07, FR-D-13, FR-JEV-04..08 |
| 4. Управление саммари + vector | FR-M-04..07, FR-SR-01..06, FR-IDX-01..03, FR-IDX-05 |
| 5. Артефакты, знания, promotion + vector + UI-редактор | FR-A-01..09, FR-K-01..16, FR-EDIT-01..08 |
| 6. Pre-flight + очередь + конкурентность | FR-PF-01..07, FR-Q-01..10, FR-D-08, FR-D-14, FR-CONC-02..04 |
| 7. Рефлексия, профиль, душа | FR-R-01..10, FR-B-01..06, FR-U-01..06, FR-SO-01..06 |
| 8. L3 | FR-R-10 (в рамках FR-S-04, FR-M-02) |
| 9. Календарь | FR-C-01..09 |
| 10. L2 | FR-R-02 (L2) |
| 11. Web Search + URL Fetch | FR-SR-07 |
| 12. Миграции | FR-V-01..05, FR-IDX-03 |
| 13. jpackage | NFR-P-04..06, FR-VO-06 |
| 14. UI-полировка | NFR-U-01..07, FR-I18N-01..03 |
| 15. Внешние инструменты + result-marker | FR-EXT-01..08 |
| 16. Изображения | FR-IMG-01..05 |
| 17. Диаграммы и графики | FR-DIA-01..04 |
| 18. Голос | FR-VO-01..06 |
| 19. Decision-слой (остальные точки) | FR-JEV-01..03 |
| 20. Natural language access | FR-D-12 |

**Сквозные:** FR-D-05 (команды — по фазам), FR-D-10, FR-D-11, FR-EDIT-01..08, FR-CONC-01..04.

---

## 6. Отложено (вне Phase 0–20)

- Семантическая кластеризация тем (вместо группировки по тегам).

---

## 7. Связанные документы

- `CONCEPT.md` — общее видение, принципы.
- `INVARIANTS.md` — инварианты проекта (I-*).
- `DECISIONS.md` — принятые решения (D-*).
- `ARCHITECTURE.md` — слои, задачи, модели.
- `DATA_MODEL.md` — схемы SQLite.
- `WORKFLOWS.md` — детальные сценарии (WF-*).
- `ROADMAP.md` — порядок реализации.
- `INDEX.md` — сводная таблица шагов.
- `GLOSSARY.md` — термины.
- `README.md` — команды, установка.