# ROADMAP.md — Remembrancer

## 1. Область применения

Порядок разработки: фазы, содержание, критерии завершения. Каждая фаза заканчивается работающим приложением.

Принцип: **вертикальный срез, а не горизонтальные слои.** Один работающий сценарий end-to-end, потом расширение.

**MVP = Phase 0–20.** Единый план.

**Правило ссылок.** `ROADMAP.md` — владелец фаз и их содержания. Детали (схемы, FR, D-*, I-*) — в `DATA_MODEL.md`, `REQUIREMENTS.md`, `DECISIONS.md`, `ARCHITECTURE.md`, `INVARIANTS.md`. Здесь — только последовательность и содержание фаз. Сводная таблица шагов — в `INDEX.md`.

**Иерархия при конфликте:** `DECISIONS.md` → `INVARIANTS.md` → `DATA_MODEL.md` → `REQUIREMENTS.md` → `ROADMAP.md`.

---

## 2. Общие правила

- Каждая фаза — 1–4 вечера.
- Фаза не начинается, пока предыдущая не завершена.
- Каждая фаза заканчивается запуском `./gradlew run` и проверкой в приложении.
- Тесты на первом этапе не пишутся. Логика тестируется вручную.
- Промпты — в `workspace/prompts/<task>.md` (D-A3).
- Модели начинаются с маленьких, переключаются на большие после стабилизации flow.
- Сборка — Kotlin DSL + Version Catalog.
- **Java 25, Spring Boot 4.x, OpenJDK 25** (D-A1, D-GRAALVM-OPTIONAL).
- Один Gradle-модуль.
- **Flyway** с Phase 0 для всех таблиц, включая `chat_memory`, **и seed-строк `soul`/`user_profile` (`id=1`)** (D-FLYWAY-CHAT-MEMORY, D-ALL-IN-SQLITE).
- **Фиксация версии Spring AI** в Version Catalog (D-CHAT-MEMORY-SCHEMA-LOCK).
- **i18n** — все UI-строки в `ResourceBundle` (ru + en). **Закладывается в Phase 0 (`00-06`), полируется в Phase 14 (`14-02`)** (FR-I18N-01).
- **Fail-fast** — функциональные сбои → ERROR в UI; WARN — только для ресурсов (D-FAIL-FAST).
- **Всё в SQLite**, кроме архивов, промптов, generated и логов (D-ALL-IN-SQLITE).
- **UI-редактор** для души, профиля, знаний, артефактов, **саммари (включая L3)** (D-UI-EDITOR, D-EDIT-SERVICE-SUMMARY).
- **Single writer** (D-CONCURRENCY); UI-блокировка **только при `processing.step ∈ {archive, summarize, persist}`** (D-REFLECTION-NON-BLOCKING-UI, I-23).
- **Эмбеддинги всегда локальные** (`nomic-embed-text`, 768) (D-EMBEDDINGS-LOCAL-ONLY, I-14).
- **`dialog` не ставится в очередь** при сбое LLM (D-DIALOG-NO-QUEUE, I-22).
- **Локальные пути — через `FileAccessValidator`**; URL — через `MediaFetcher` (D-LOCAL-PATH-VALIDATOR, D-SSRF-SPRING-AI, I-29, I-30).
- **Нет** `.jsonl.tmp`, `frontmatter`, `file_schema_version`, `.state/migrations/`, `verified_at`.

---

## 3. Фаза 0: Скелет и spike внешних зависимостей

**Цель:** работающее JavaFX-приложение с pre-flight check, SQLite и одним вызовом LLM. Плюс — короткие проверки критичных внешних зависимостей до начала Phase 1.

**Содержание:**
- Gradle: 1 модуль, Kotlin DSL, Version Catalog.
- Java 25, Spring Boot 4.x внутри JavaFX.
- SQLite + `sqlite-vec` (**загрузка extension через `enableLoadExtension(true)` + `load_extension("vec0")`**, D-SQLITE-VEC-EXTENSION).
- **Flyway-миграции с Phase 0** для **всех** таблиц, включая `chat_memory` (D-FLYWAY-CHAT-MEMORY). Spring AI — `initialize-schema=never`. **Версия Spring AI зафиксирована** в Version Catalog (D-CHAT-MEMORY-SCHEMA-LOCK).
- **Seed-строки** `soul` (`id=1`) и `user_profile` (`id=1`) создаются Flyway-миграцией Phase 0 (D-ALL-IN-SQLITE). Это позволяет `EditService` править их с Phase 5 без явного INSERT. Pre-flight (`06-01`, D-F6) только проверяет наличие.
- Writer-pool (max=1) и read-pool (4–8) с `journal_mode=WAL`, `busy_timeout=5000`, `synchronous=NORMAL`, `foreign_keys=ON` (D-CONCURRENCY).
- `ConcurrencyGuard` — сервис захвата writer-lock.
- `SplashScreen` с pre-flight: workspace, SQLite, LLM, модели.
- `MainWindow` с пустым чатом, один `ChatClient` (`qwen2.5:14b-instruct`).
- Простая форма: ввод → отправка → ответ.
- **i18n (закладка):** `messages_ru.properties` и `messages_en.properties`; все UI-строки Phase 0 — через `ResourceBundle` (FR-I18N-01). Полировка — в Phase 14.
- **Spike внешних зависимостей** (D-SPIKE-EXTERNAL-DEPS) — короткие проверки **до начала Phase 1** (не привязывается к шагу `00-04`; шаги `00-05`…`00-07` от spike не зависят):
  - NLI (ONNX): tokenizer (собственная реализация BertWordPiece), latency на CPU, RAM.
  - `sqlite-vec` в jpackage-сборке.
  - NLI ONNX: конвертация, tokenizer.
  - PlantUML ELK — факт встроенности.
  - JFreeChart SVG — через JFreeSVG.
  - Whisper JNI на Java 25.
  - `chat_memory` с фиксированной версией Spring AI.

**Критерий:** приложение запускается как JavaFX-окно; splash показывает прогресс; ввод → ответ; `remembrancer.db` создан через Flyway, **включая seed-строки `soul`/`user_profile`**; `sqlite-vec` загружен; все spike-проверки пройдены или выявлены проблемы до Phase 1.

**Что НЕ делается:** стриминг, история, темы, саммари, архивы, очередь, артефакты, знания, профиль, душа, decision-слой, NLI.

**При провале spike:** пересмотр соответствующей фазы (3, 7, 13, 17, 18) **до** её начала.

---

## 4. Фаза 1: Диалог и raw-persist

**Цель:** полноценный чат с историей и сохранением диалога.

**Содержание:**
- История в `chat_memory`; `conversationId = session_id` (D-B3); только реплики (D-B1, I-15).
- Очистка при `/end` и `/new` (D-B2).
- Стриминг ответов через `Platform.runLater`.
- Запись каждой реплики в `messages` транзакционно (D-NO-TMP).
- Кнопка «Завершить сессию».
- `raw-persist`: читает `messages` по `session_id`, формирует `messages.json` и `metadata.json`, упаковывает в `archives/YYYY-MM-DD/session-<id>.zip` (атомарно), пишет метаданные в `sessions`.
- **Активная сессия:** `ended_at IS NULL` и `end_reason IS NULL`; завершённая — оба заполнены (D-SESSION-ACTIVE-NULLABLE, I-1, I-2).
- Crash-сценарий: при старте `sessions.ended_at IS NULL` → `end_reason = crash`, архивация, суммаризация (D-NO-TMP).
- Сессия без реплик: закрывается с `ended_at`, `end_reason`, `message_count=0`; архив не создаётся (D-SESSION-WITHOUT-MESSAGES).
- **Сбой LLM во время диалога:** ERROR в UI, **без очереди** (D-DIALOG-NO-QUEUE, I-22).
- Статус-бар с состоянием LLM.

**Критерий:** диалог с историей и стримингом; по «Завершить» — ZIP в `archives/`; реплики в `messages`; статус-бар «Ollama: OK»; сбой LLM не создаёт запись в `pending_operations`.

**Что НЕ делается:** суммаризация, темы, рефлексия.

---

## 5. Фаза 2: Суммаризация

**Цель:** после завершения сессии создаётся саммари в SQLite.

**Содержание:**
- `summarize` со structured output (JSON Schema): `summary`, `facts`, `decisions`, `open_questions`.
- Запись в `summaries` (метаданные + содержимое). Статус `on_clarification`. `revision=1`, `content_hash` (D-L3-REVISION-HISTORY, I-6).
- Индексация в `summaries_fts` (через триггеры, I-18).
- `EmbeddingService` + `nomic-embed-text` (D-EMBEDDINGS-LOCAL-ONLY, I-14); **запись в `vec_embeddings` (`scope='summary'`)** в одной транзакции с `summaries` (I-16).
- **`upsert` через `DELETE` + `INSERT`** по `(scope, entity_id)` (D-VEC-UNIQUE-LOGICAL-KEY, I-13).
- Приветствие после завершения (если нет брифа).
- Экран просмотра саммари (клик — в чате).

**Критерий:** после сессии запись в `summaries`, индексирована в FTS5 и `vec_embeddings`; в чате приветствие; клик показывает содержимое; `revision=1`.

**Что НЕ делается:** определение темы, рефлексия, L3.

---

## 6. Фаза 3: Темы, guardrails и confidence (rules + LLM judge)

**Цель:** диалоги привязываются к темам; input guardrails работают внутри цепочки `ChatClient`; confidence gating готов; авто-определение темы — Phase 4 (эмбеддинги).

**Содержание:**
- **Темы и `TopicRouter`**: список активных тем, `KeepExisting` / `NeedsSelection`; авто-выбор темы по эмбеддингам — Phase 4 (`D-GLINER-RETIRED`).
- Список тем по умолчанию в `application.yml`.
- **Input guardrails** — Spring AI advisors внутри цепочки: `RulesGuardAdvisor` (пусто, длина, стоп-фразы) + `LlmJudgeGuardAdvisor` (LLM-судья). Отказ — `GuardrailDeniedException`, модель не вызывается (D-GUARDRAILS-IN-CHAIN).
- **Confidence gating** — пост-обработка после генерации: `ConfidenceService` (LLM-судья + порог), при низкой оценке — пометка в UI, ответ сохраняется.
- Fallback **не используется**: модель недоступна → операция падает с ERROR (D-FAIL-FAST).
- Левая панель `TreeView`, заголовок чата с темой.
- Команды `/topic`, `/topics`, `/new`.
- Саммари без темы — `topic_id = NULL`.
- **`TopicRepository`** подключается к существующей таблице `topics` (создана Flyway Phase 0).
- Кэш эмбеддингов темы в `topics.embedding` — Phase 4 (авто-выбор темы).

**Критерий:** тема в заголовке и в дереве; `/topic` переключает; отказ guardrail не вызывает модель и не сохраняет ответ; confidence gating добавляет пометку, ответ не удаляется; модель недоступна → ERROR.

**Что НЕ делается:** рефлексия.

---

## 7. Фаза 4: Управление саммари и векторный поиск

**Цель:** полное управление саммари; семантический поиск через RRF.

**Содержание (порядок: сначала vector, потом search):**
- Кнопки «Удалить», «Перепривязать», «Перегенерировать».
- Обновление агрегатов UI.
- Экран списка сессий и экран обработки архива.
- **Векторный индекс:** интеграция `sqlite-vec`; `vec_embeddings` с metadata-колонками `scope` (=`summary`) и `entity_id` (фильтруются в KNN) и auxiliary-колонками `+model`, `+updated_at` (D-VEC-SCOPE-METADATA), размерность 768; индексация существующих и новых саммари.
- **`upsert` через `DELETE` + `INSERT`** по `(scope, entity_id)` (D-VEC-UNIQUE-LOGICAL-KEY, I-13).
- `/search` — RRF-поиск по саммари (FTS5 + vector) с приоритетом knowledge > summary > artifact (I-19).
- `/reindex` — агрегаты UI + FTS5 + `vec_embeddings` (для саммари).
- **`@Tool searchMemory`, `@Tool searchTopicMemory`** регистрируются в `dialogChatClient`.
- **Эмбеддинг-роутер тем** (точка решения №1, `D-GLINER-RETIRED`): cosine по `topics.embedding`, короткий список и авто-выбор темы первого сообщения — вынесено в отдельную ручную итерацию [`phases/phase-04-embedding-router/`](../phases/phase-04-embedding-router/README.md).

**Критерий:** клик на теме — список саммари; удаление/перепривязка/перегенерация работают; `/search` через RRF; `/reindex` пересобирает; после двойной индексации — одна запись на `(scope, entity_id)`.

**Что НЕ делается:** артефакты, знания, рефлексия, L3, календарь, **UI-редактор** (появится в Phase 5).

---

## 8. Фаза 5: Артефакты, знания, promotion, UI-редактор

**Цель:** артефакты, курируемая база знаний, promotion, UI-редактор.

**Содержание (артефакты):**
- `ArtifactRepository` — подключается к таблице `artifacts` (создана Flyway Phase 0).
- Типы: `note`, `excerpt`, `search_result`, `draft`.
- `@Tool`: `saveArtifact`, `listArtifacts`, `readArtifact`.
- Индексация в `vec_embeddings` (`scope='artifact'`) в одной транзакции (I-13, I-17).

**Содержание (знания):**
- `KnowledgeRepository` — подключается к таблице `knowledge` (создана Flyway Phase 0).
- Enum `category`: `self|tool|repo|general`. Поля: `sources`, `review_after`, `commit_hash` (только `self`, nullable), `needs_review`, `version`, `source`. **`verified_at` отсутствует** (D-NO-VERIFIED-AT).
- `KnowledgeInitializer` — только первичная инициализация (D-F5, I-33). Категория `self` из шаблонов, `commit_hash = git rev-parse HEAD` (или NULL вне git, D-COMMIT-HASH-NULLABLE, I-8). Выполняется в pre-flight при первом запуске.
- Retrieval через `@Tool`: `listKnowledge`, `readKnowledge`, **`getProfile`** (D-D1).
  - `getProfile` читает seed-строку `user_profile` (`id=1`), созданную Flyway Phase 0. Полные данные профиля доступны раньше, чем `UserProfileService` из Phase 7.
- Команды: `/knowledge add|self|tools|stale|open|verify|from|postpone|refresh`.
- Promotion: `/knowledge from` или `@Tool promoteToKnowledge`.
- Автодополнение `/knowledge`.

**Содержание (UI-редактор, D-UI-EDITOR, D-EDIT-SERVICE-SUMMARY):**
- `MarkdownEditorDialog` (RichTextFX + commonmark + WebView).
- `EditService` — сохранение правок в одной транзакции; пересчёт эмбеддинга для знаний/артефактов (I-17).
- **`EditService` покрывает саммари, включая L3** — для L3: `revision++`, `content_hash`, `l3_history` (D-EDIT-SERVICE-SUMMARY). **L3-ветка реализуется в `05-09`, но end-to-end тестируется в Phase 8 (`08-04`)** после появления L3 (`08-02`) — до этого момента L3-саммари не существует.
- **`EditService` покрывает душу и профиль.** Работает благодаря seed-строкам `soul`/`user_profile` (`id=1`), созданным Flyway Phase 0.
- Команда `/edit <entity> <id>`; **`/edit soul`** для души (D-SOUL-EDIT-COMMAND); `/soul edit` не вводится.
- **FR-M-04** — кнопка «В редактор» для саммари (реализуется здесь, а не в Phase 4).
- Экспорт/импорт markdown (`/export`, `/export l3 <topic>`, `/import`) — опционально.

**Критерий:** сохранение/просмотр/удаление артефактов; promotion; структура `knowledge` при первом запуске; retrieval через `@Tool` (`listKnowledge`, `readKnowledge`, `getProfile`); `/search` возвращает знания с 📚; `/knowledge *` работают; UI-редактор сохраняет правки с пересчётом эмбеддингов, включая саммари, **душу и профиль** (через seed-строки).

**Что НЕ делается:** git-check `self` (в Phase 7), L3-генерация (Phase 8), рефлексия, календарь.

---

## 9. Фаза 6: Pre-flight, очередь и конкурентность

**Цель:** устойчивость к недоступности ресурсов; блокировка UI только при критичных операциях.

**Содержание:**
- `StartupChecker`: workspace, SQLite, `sqlite-vec` extension, LLM, модели; **NLI — критичная, если `remembrancer.reflection.enabled=true` (default)** (D-NLI-CRITICAL-IF-REFLECTION, замена D-NLI-NOT-CRITICAL, I-24); внешние CLI — если whitelist не пуст; `processing`, `pending_operations`, версия в таблице `schema_version`.
- **Seed-строки `soul`/`user_profile`** созданы Flyway Phase 0. StartupChecker **проверяет их наличие** и восстанавливает дефолт только при внешнем удалении (fallback D-F6) — **не создаёт их штатно**.
- Таблица `knowledge` — только проверка (D-F5, I-33).
- `DiagnosticScreen` с инструкциями.
- `ResourceMonitor` — фоновая проверка LLM раз в 30 сек.
- `PendingOperationsService`: `attempts` с 1; backoff 1 мин → 5 → 15 → 1 час; `failed` после 4 (D-E8, I-4, I-25, I-26). **Тип `dialog` не используется** (D-DIALOG-NO-QUEUE, I-22).
- Retry по событию.
- Ручной retry: `/pending`, `/retry <id>`, `/retry all`, `/cancel <id>`.
- **`OverlayBlocker`** — блокировка UI **только при `processing.step ∈ {archive, summarize, persist}`** (D-REFLECTION-NON-BLOCKING-UI, I-23). Шаги `reflect-*` не блокируют UI; статус — в статус-баре.
- **Блокировка записей, а не только UI.** Суммаризация в `SessionEndService` выполняется под writer-lock вместе с LLM-вызовом, поэтому на время завершения блокируются **все** записи (не только UI). Фриз окна устранён в 05-audit-19 (завершение ушло на `chatExecutor`, прогресс + watchdog 120 с в `SessionLifecycleCoordinator`), но сама блокировка остаётся: задача фазы — снять её (очередь/`PendingOperationsService`), а не только скрыть симптом.
- Отображение очереди в статус-баре и чате.

**Критерий:** критичные проверки при старте; NLI блокирует запуск при включённой рефлексии; **seed-строки `soul`/`user_profile` присутствуют и восстанавливаются при удалении**; при провале LLM операция в очередь с `attempts = 1` (кроме `dialog`); auto-retry; команды работают; `failed` после 4; UI блокируется только при `archive/summarize/persist`.

**Что НЕ делается:** рефлексия, L3, календарь.

---

## 10. Фаза 7: Рефлексия, профиль и душа

**Цель:** конфликты, профиль, предложения по душе.

**Содержание:**
- ONNX Runtime; NLI-модель `cointegrated/rubert-base-cased-nli-threeway`.
- `reflection-l1` (**внутри темы**): эмбеддинг-фильтр + NLI. Поле `contradicts` в `summaries`.
- **L2 (cross-topic) выделена в отдельную Phase 10** (D-F8) — Phase 7 закрывает только L1, профиль, душу, knowledge-check.
- Ночной запуск (Spring Scheduler) + `/reflect`. Отдельно `/reflect user` (D-G2).
- **Рефлексия не блокирует UI** (D-REFLECTION-NON-BLOCKING-UI, I-23): `OverlayBlocker` не активируется; статус в статус-баре.
- Бриф в `pending_briefs`; экран разрешения конфликтов:
  - «Принять новое» → старое удаляется (D-E3); решение добавляется в `reflection_runs.resolutions` через **`UPDATE`** (D-RESOLUTIONS-UPDATE, D-B10);
  - «Оставить старое» → новое удаляется;
  - «Отложить» → оба остаются.
- `UserProfileService` + `user-reflection`: 7 дней, чанки по дням, **UPDATE seed-строки** `user_profile` (`id=1`).
- `SoulService` + `soul-reflection`: предложения в `soul_proposals` (`status=pending`); без применения; история не хранится (D-E4). Правки — **UPDATE seed-строки** `soul` (`id=1`).
- `reflect-knowledge`: `reviews[]` (`review_after < now`), `self_stale[]` (`commit_hash ≠ git rev-parse HEAD`); HTTP-проверка `sources` не выполняется; `self_stale` неоткладываемо.
- Fail-fast (D-NO-FALLBACK-REFLECTION, I-21): NLI/LLM недоступны → вся рефлексия падает, `failed_reason`; git недоступен (в git-проекте) → падает; **проект не в git → `self_stale[]` пустой, не сбой** (D-COMMIT-HASH-NULLABLE, I-8).
- Команды `/profile`, `/soul`, `/soul proposals`, `/soul apply <id>`, `/soul reject <id>` (D-G1).
- **UI-редактор для души и профиля** (`MarkdownEditorDialog` → `EditService`); доступ по **`/edit soul`** (D-SOUL-EDIT-COMMAND).

**Критерий:** пары проверяются; `contradicts` фиксируются; без конфликтов → `saved`; бриф утром; кнопки разрешения и применения; `user_profile` обновляется; душа меняется только по подтверждению или через UI-редактор; `self_stale[]` повторяется; `/reflect user` только `reflect-user`; сбои → `failed_reason`; UI не блокируется во время рефлексии; `resolutions` заполняется через `UPDATE`.

**Что НЕ делается:** **L2 (Phase 10)**, L3, календарь, внешние инструменты.

---

## 11. Фаза 8: L3-обзоры

**Цель:** у каждой темы обзорное саммари.

**Содержание:**
- Задача L3 (Суть, Состояние, Решения, Вопросы, Шаги).
- `UPDATE summaries` (`level = L3`) для темы (D-E7).
- **При изменении содержимого:** `revision++`, `content_hash = sha256(content)`, запись `{topic_id, revision, updated_at, content_hash}` в `l3_history` внутри `reflection_runs` (D-L3-REVISION-HISTORY, D-L3-HISTORY-LOCATION, I-6, I-11).
- Уникальный частичный индекс: одна L3 на тему (I-11).
- Отображение L3 сверху; ссылки `source_summaries`; визуальное выделение в дереве; агрегаты UI.
- **`@Tool getL3`** регистрируется в `dialogChatClient` (D-D1).
- Экспорт L3 в markdown — опционально (`/export l3 <topic>`).
- **Правка L3 через UI-редактор** — с `revision++`, `content_hash`, `l3_history` (D-EDIT-SERVICE-SUMMARY).
- **Тестирование L3-ветки `EditService`** (`08-04`) — end-to-end проверка правки L3.

**Критерий:** L3 появляется после рефлексии; первый в списке; клик показывает; `l3_history` записан с `revision` и `content_hash`; ровно одна L3 на тему; **L3-ветка `EditService` протестирована через UI-редактор**.

**Что НЕ делается:** L2 (Phase 10), календарь.

---

## 12. Фаза 9: Календарь и напоминания

**Цель:** календарь через чат.

**Содержание:**
- `CalendarRepository` — подключается к таблице `calendar_events` (создана Flyway Phase 0).
- `@Tool`: `createEvent`, `listEvents`, `findEvent`, `deleteEvent`.
- **Валидация при создании/редактировании:** `end ≥ start` (если задан `end`), `repeat_until ≥ start` (если задан `repeat_until`). Нарушение → ERROR, запись не создаётся (D-CALENDAR-VALIDATION, I-7).
- Spring Scheduler раз в минуту.
- Напоминания в чате; очередь при закрытом UI.
- Догоняющие: пропущенные за 24 часа — одним сообщением (D-E6/E14).
- `reminder_minutes` дефолт 15; `repeat_until`.
- Опционально: CalendarFX, `.ics` через ical4j.

**Критерий:** событие через чат → `calendar_events` с валидацией; напоминание в чат; догоняющие при следующем запуске; CalendarFX (если реализовано); невалидные события отклоняются.

**Что НЕ делается:** L2, внешние инструменты.

---

## 13. Фаза 10: L2

**Цель:** рефлексия между темами (cross-topic).

**Обоснование выделения в отдельную фазу** (D-F8): L2 имеет собственный критерий завершения (группировка по тегам, эмбеддинг-фильтр, счётчики `cross_topic_pairs_checked`, `cross_topic_contradictions`) и **не блокирует Phase 7** (L1, профиль, душа, knowledge-check). Отдельная фаза даёт чистый критерий и позволяет отложить L2 без ущерба для остальных сценариев рефлексии.

**Содержание:**
- L2 (D-F8): группировка по тегам, эмбеддинг + NLI.
- Запись `contradicts` в `summaries`; `cross_topic_pairs_checked`, `cross_topic_contradictions` в `reflection_runs`.
- Отображение в брифе.

**Критерий:** L2 работает; `contradicts` между темами фиксируются; счётчики в `reflection_runs` корректны.

---

## 14. Фаза 11: Web Search и URL Fetch

**Цель:** нативные Java-инструменты для веба (без MCP).

**Содержание (D-F7, D-SSRF-SPRING-AI):**
- `WebSearchService` — DuckDuckGo HTML-эндпоинт; топ-5; `@Tool webSearch(query)`.
- `UrlFetchService` — `HttpClient` + `jsoup`; лимит 50 000 символов; `@Tool fetchUrl(url)`.
- Защита от SSRF — через `MediaFetcher` из Spring AI с `SsrfSafeDnsResolver` (только для URL, I-30).
- Rate limit 5/мин; лимит редиректов 5.
- **MCP не используется.**

**Критерий:** Web Search и `fetchUrl` работают; `MediaFetcher` блокирует SSRF; rate limit соблюдается.

---

## 15. Фаза 12: Миграции схемы и vec0

**Цель:** версионирование схемы и миграции.

**Содержание:**
- Flyway-миграции; **единственная версия схемы БД — таблица `schema_version`** (D-ALL-IN-SQLITE). Имя `db_schema_version` как таблицы/поля не используется.
  - **Известное ограничение (05-audit-10):** колонка `schema_version.version` — `INTEGER`, в неё пишется только мажорная часть версии миграции (`FlywayRunner.schemaVersion`), при подверсии (`V2_1__…`) в лог уходит WARN. Точная версия всегда доступна в `flyway_schema_history`. Таблица **никем не читается** (проверено grep) — решение фазы: либо удалить её как дубль Flyway, либо пересобрать как `TEXT` (SQLite не поддерживает `ALTER TYPE`).
- Бэкап `remembrancer.db` перед миграцией.
- Dry-run и откат из бэкапа.
- **Миграция `chat_memory`** (D-CHAT-MEMORY-SCHEMA-LOCK): при обновлении версии Spring AI — обязательная проверка схемы до мёржа.
- **Миграция `vec_embeddings`** (D-VEC0-ALTER-DESTRUCTIVE): `DROP TABLE` → `CREATE VIRTUAL TABLE` → пакетный re-embed. **Только при явной смене модели эмбеддингов.**
- Команда `/migrate` (опционально).
- **Закладка для плагинов:** миграция создаёт таблицу `plugins` (id, версия, включён, хеш манифеста, настройки) и `WorkspaceInitializer` заводит каталог `workspace/plugins/`. Загрузчика плагинов в этой фазе нет — только место и схема, чтобы бекап и миграции знали о них заранее.
- **Фундамент переносимости (сделан 2026-12-02):** роли компонентов в `WorkspaceLayout`, манифест профиля с `schemaVersion` и `flywayVersion`, снимок `VACUUM INTO`, двухфазное восстановление (I-48…I-50, `D-PORTABLE-*`). Миграции обязаны сохранять контракт `schema_version` и не ломать чтение манифеста; `plugins` добавляется в манифест тем же механизмом.

**Критерий:** миграции работают с dry-run и бэкапом; при явной смене модели эмбеддингов выполняется `DROP`/`CREATE`/re-embed; миграция `chat_memory` проверяется интеграционным тестом.

---

## 16. Фаза 13: jpackage (упаковка)

**Цель:** нативный дистрибутив для трёх платформ.

**Содержание (D-A5, D-A2, D-WHISPER-JPACKAGE, D-SQLITE-VEC-EXTENSION, D-PLANTUML-ELK, D-SPIKE-EXTERNAL-DEPS):**
- `.deb` (Linux), `.dmg` (macOS), `.exe` (Windows).
- JRE включён; **не требует отдельно установленной JVM** (D-A2).
- Native-библиотеки в `app/native/`:
  - `sqlite-vec` (`vec0.so`/`.dylib`/`.dll`).
  - Whisper JNI (загрузка через `System.load()`).
  - ONNX Runtime.
- Модели: NLI, Whisper `ggml-base`, Voices.
- PlantUML (с ELK) и JFreeChart (jar, SVG через JFreeSVG).
- SQLite.
- **Smoke-тест Whisper** в упакованном образе (`13-05`): проверка загрузки native lib (`System.load()`) и работоспособности STT в собранном jpackage-образе. Ранее был в Phase 18 (`18-07`).
- **Закладка для плагинов:** в образ попадают контракты `plugin-api` и `plugin-api-ui`, а каталог `plugins/` создаётся рядом с workspace и не перезаписывается при обновлении приложения.
- **Упаковка и переносимость:** образ содержит только приложение и модели; `remembrancer.db`, `config/`, `prompts/` в него не попадают — они принадлежат профилю пользователя. `models/` живёт вне профиля (роль `MODELS`, в резервную копию не входит).

**Критерий:** приложение упаковано для трёх платформ; запуск без установки JVM; native-библиотеки загружаются; `sqlite-vec` работает в упакованном приложении; **Whisper native lib загружается и STT работает в упакованном образе**.

---

## 17. Фаза 14: UI-полировка и i18n

**Цель:** завершённый UX.

**Содержание:**
- Горячие клавиши (Tab-автодополнение команд, shortcuts).
- Автодополнение слэш-команд.
- **Закладка F3a:** `CommandDefinition` как метаданные команды (id, имена, описание, i18n-ключ). `/help` и автодополнение читают реестр; существующий dispatch не меняется. Этап F3b (делегирование в `SlashCommandHandler`) выполняется при появлении первой внешней команды.
- **Полировка i18n** (`messages_ru.properties`, `messages_en.properties`); переключение языка в настройках. Закладка i18n сделана в Phase 0 (`00-06`); здесь — доведение до полного покрытия (FR-I18N-02, FR-I18N-03).
- Настройки: голос, язык, провайдер LLM.
- Splash screen polish.
- **Закладка F4:** цепочка поставщиков строк — базовый `ResourceBundle` плюс внешние бандлы с префиксом `plugin.<id>.`; поведение `!key!` и локаль `MessageFormat` сохраняются.
- **Закладка:** `SettingsView` собирается из слотов `UiExtension` — будущая вкладка плагина не требует правки окна.

**Критерий:** все UI-строки в `ResourceBundle`; переключение языка без перезапуска; автодополнение работает.

---

## 18. Фаза 15: Внешние инструменты и result-marker

**Цель:** запуск CLI-инструментов; парсинг result-marker.

**Содержание:**
- `ExternalToolService` через `ProcessBuilder`; `@Tool runExternalAgent(name, task, cwd?, timeout?)`.
- cwd — параметр, дефолт `workspace/`; env — whitelist (`PATH`, `HOME`, `LANG`); stdout — 1 МБ с усечением (D-E9).
- Белый список в `application.yml`; `ExternalToolValidator`; запрет интерпретаторов (`sh`, `bash`, `python`, `node`) (NFR-S-03, I-28).
- Логи в `logs/external/`; аудит в `logs/external/audit.jsonl` (I-31).
- Result-marker: `<result path="..." type="image|text|log"/>`. **Проверка path** (D-LOCAL-PATH-VALIDATOR, D-SSRF-SPRING-AI):
  - **URL** → `MediaFetcher` (Spring AI, I-30);
  - **локальный файл** → `FileAccessValidator` (whitelist директорий и расширений, лимит 10 МБ, I-29).
- Очистка stdout от тегов.
- Команды `/tools`, `/run`, `/logs`.
- Условная проверка в pre-flight.
- **Закладка:** запись инструмента — не сырая строка whitelist, а `ToolDescriptor` (id, версия, источник `core|external|plugin`, права, признак «включён»). Внешний процесс остаётся единственным способом запуска недоверенного кода: он не получает доступа к Spring-контексту и данным приложения.
- **Закладка:** команды `/tools`, `/run`, `/logs` регистрируются в `CommandRegistry`, а не в цепочке `if` обработчика.

**Критерий:** запуск из чата; cwd и env из параметров; логи сохраняются; result-marker парсится с корректной проверкой path (URL vs локальный файл); таймауты работают; команды работают.

---

## 19. Фаза 16: Изображения

**Цель:** отображение изображений.

**Содержание:**
- `ImageMessage` — JavaFX `VBox` с `Label` и `ImageView`.
- `@Tool showImage(path, caption)`.
- `ImageService` + **`FileAccessValidator`** (D-LOCAL-PATH-VALIDATOR, I-29): whitelist директорий (`workspace/`, `~/Downloads/`, `/tmp/`), whitelist расширений (`png`, `jpg`, `jpeg`, `gif`, `webp`, `svg`), лимит 10 МБ.
- Интеграция с result-marker (Phase 15): `type="image"` → автопоказ.
- Клик — внешний просмотрщик.
- **Переносимость:** `ImageService` пишет только в `workspace/generated/` (роль `DERIVED` — в профиль не входит). Файлы из `scratch/` (`USER_ZONE`) читаются, но не копируются в бэкап.

**Критерий:** `showImage` показывает картинку; result-marker `type="image"` показывает автоматически; клик открывает; файлы вне whitelist и > 10 МБ блокируются.

---

## 20. Фаза 17: Диаграммы и графики

**Цель:** локальный рендеринг схем и графиков без Docker.

**Содержание (D-MERMAID-REPLACED, D-PLANTUML-ELK):**
- **PlantUML** (Java, SVG headless) с **ELK layout** (встроен в `plantuml.jar` с V1.2024.6; Graphviz не требуется). `@Tool generateDiagram(code)`.
- **JFreeChart** (Java, SVG через **JFreeSVG** / PNG / PDF). `@Tool generateChart(spec)` (D-MERMAID-REPLACED-ADDENDUM).
- `DiagramService` и `ChartService`.
- Файлы в `workspace/generated/diagrams/` и `workspace/generated/charts/`.
- Отображение через `ImageMessage` (Phase 16).
- **Failure modes:**
  - инфраструктурный сбой (движок не загрузился) → ERROR в UI;
  - per-diagram сбой (невалидный код от LLM) → показать код как код-блок с пометкой.
- **Docker не требуется**, GraalJS не используется.

**Критерий:** `generateDiagram("...")` и `generateChart(...)` показывают результат; файлы сохранены; sequence/activity работают без Graphviz; инфраструктурный сбой → ERROR; невалидный код → код-блок.

---

## 21. Фаза 18: Голос (STT/TTS) как плагины

**Цель:** голосовой ввод и озвучка **в dev-режиме**, реализованные через систему плагинов: пользователь подключает свои региональные модели и движки, встроенные Whisper/Voices — первый потребитель того же SPI.

**Содержание (D-WHISPER-JPACKAGE, D-VOICE-INDICATORS-ORDER, D-PLUGIN-*):**

*Границы и API:*
- Аудиоустройства — только в ядре (`AudioService`, `javax.sound.sampled`); движок — чистая функция «байты → байты» (D-PLUGIN-AUDIO-IN-CORE).
- `plugin.api` — **пакет**, не отдельный Gradle-модуль (NFR-P-08): `Plugin`, `PluginDescriptor`, `ApiVersion`, `Permission`, `PluginContext`, `ToolContribution` без вендорных типов, `CommandContribution`, `I18nContribution`.
- Speech SPI: `SpeechToTextEngine` и `TextToSpeechEngine` раздельно (`availableVoices()` есть только у TTS); `AudioClip` — read-only `ByteBuffer` с `sampleRate`/`channels`/`sampleFormat`; `CancellationToken` для отмены.

*Рантайм:*
- Discovery через `ServiceLoader` из `plugins/*.jar` с фильтрующим `PluginClassLoader` (видит только JDK + `plugin.api`).
- `plugins/data/<id>/` — состояние плагина; `plugins/native/<id>/` — извлечённые нативные библиотеки (роль `DERIVED`, в профиль не входят); `plugins/.pending/` — стейджинг установки.
- Роли `WorkspaceLayout`: `plugins/` и `plugins/data/` → `PLUGIN(true, MERGE, true)`; `plugins/native/`, `plugins/.pending/` → `DERIVED`.
- Enable/disable — без перезапуска и без выгрузки класслоадера; замена JAR и смена `ApiVersion` — только перезапуск (D-PLUGIN-RESTART-FOR-CODE).

*Движки:*
- STT: Whisper JNI (`GiviMAD/whisper-jni`, `ggml-base`) как `BUILTIN`.
- TTS: Voices (ONNX Runtime) как `BUILTIN`.
- Выбор движка: явный выбор пользователя → единственный поддерживающий язык → встроенный → понятный отказ с инструкцией.
- Региональные модели: файл в `models/stt/<engine>/` или `models/tts/<engine>/`, каталог создаётся по требованию, не при старте.

*UI и настройки:*
- «🎤» push-to-talk, «🔊» на репликах; индикаторы **«Слушаю…» → «Распознаю…» → «Думаю…» → «Говорю…»** (D-VOICE-INDICATORS-ORDER).
- `/plugins`, вкладка через `UiExtension.SETTINGS_TAB`, диалог согласия с перечнем разрешений, i18n-цепочка `plugin.<id>.`.
- Настройки: движок, модель, язык, голос, скорость; предупреждение AVX2 на Windows.
- Кэш синтеза в `generated/tts/` (роль `DERIVED`).
- Манифест профиля заполняет `plugins[]` и список ожидаемых моделей — `/profile` сообщает о нехватке после переноса.

**Не делается:** выгрузка класслоадера и hot code reload, магазин плагинов, подписи JAR, песочница, стриминговая синтезация. `/plugins install` недоступен через natural language (20-04).

- **Native-библиотеки Whisper размещаются в `app/native/`** (подготовка к Phase 13). **Smoke-тест загрузки в упакованном jpackage-образе — Phase 13 (`13-05`)**, не здесь.

**Критерий:** «🎤» → распознанный текст в поле ввода; «🔊» → воспроизведение; настройки доступны; на Windows — предупреждение при несовместимом CPU; сторонний JAR после согласия даёт свой движок; региональная модель работает без плагина; падающий `init()` не мешает старту; инструменты плагина не попадают в клиентов судьи. **Работа в dev-режиме** (`./gradlew run`).

---

## 22. Фаза 19: Decision-слой (остальные 7 точек)

**Цель:** интеграция оставшихся точек decision-слоя.

**Содержание (D-DECISION-SCOPE, D-TOOL-SELECTION-SPRING-AI):**
- Guardrails (`RulesGuardAdvisor` + `LlmJudgeGuardAdvisor`) и confidence gating уже в Phase 3; greeting-router в Phase 4 переходит на эмбеддинги.
- **Вернуть зависимость `spring-ai-starter-tool-search-advisor`** (удалена в phase-03-cleanup как неиспользуемая — здесь она впервые нужна для точки №4).
- **Оставшиеся 7 точек:**
  1. **gate tool calls** — Spring AI `ToolCallingAdvisor` + `ToolExecutionEligibilityChecker`.
  2. **model router** — основная LLM (`@Tool selectModel`).
  3. **tool selection** — Spring AI `ToolSearchToolCallingAdvisor`.
  4. **judge** — основная LLM.
  5. **queue prioritization** — правила.
  6. **reflection check** — правила.
  7. **RAG post-processor** — основная LLM + RRF/cosine.
- Fallback **не используется** (D-FAIL-FAST).
- **Закладка:** gate и tool selection работают по `ToolDescriptor` из `ToolRegistry`; список инструментов приходит в `ChatClient` через `ToolCallbackProvider` на каждый запрос, поэтому инструменты, включённые позже, видны без пересборки клиента.

**Критерий:** все 10 точек интегрированы; gate tool calls и tool selection — через Spring AI; model router, judge, RAG — через основную LLM; queue prioritization и reflection check — правила; при недоступности модели — ERROR без fallback.

---

## 23. Фаза 20: Natural language access

**Цель:** все команды доступны через естественный язык.

**Содержание (D-FULL-NL-MAPPING):**
- Полная таблица «команда → `@Tool`» для всех команд из `README §Команды`.
- **Группа 1 (reflection/brief/topic/session):** `runReflection`, `getBrief`, `switchTopic`, `endSession`, `startNewSession`, `listTopics`.
- **Группа 2 (profile/soul):** `getProfile`, `getSoul`, `listSoulProposals`, `applySoulProposal`, `rejectSoulProposal`, **`editSoul`** (открывает UI-редактор, D-SOUL-EDIT-COMMAND).
- **Группа 3 (tools/knowledge/migration):** `listTools`, `listPending`, `listArtifacts`, `listKnowledgeCategories`, `startMigration`, `applyMigration`, `runExternal`, `searchMemory`.
- Слэш-команды остаются как ускоритель.
- NL-команда «отредактируй душу» → открытие UI-редактора.
- **Закладка:** NL-намерение мапится в `CommandRegistry.id`, а не в отдельный `@Tool` с продублированной логикой — одна реализация на слэш-команду и естественный язык. Это автоматически распространяется на `/backup`, `/restore`, `/profile`, которые уже есть в `README §Команды`.

**Критерий:** «Запусти рефлексию» → `runReflection`; «Покажи бриф» → `getBrief`; «Отредактируй душу» → открытие `MarkdownEditorDialog`; все команды из FR-D-05 имеют аналог; слэш-команды работают.

---

## 24. Порядок и зависимости

| Фаза | Зависит от | Разблокирует |
|---|---|---|
| 0. Скелет + spike внешних зависимостей | — | всё (при успехе spike) |
| 1. Диалог | 0 | 2, 3 |
| 2. Суммаризация | 1 | 3, 4 |
| 3. Темы + guardrails + confidence | 1, 2 | 4, 5, 19 |
| 4. Управление саммари + vector | 2, 3 | 5, 6 |
| 5. Артефакты, знания, promotion + UI-редактор | 3, 4 | 6 |
| 6. Pre-flight + очередь + конкурентность | 1, 2, 5 | 7, 9, 11 |
| 7. Рефлексия L1, профиль, душа | 3, 4, 5, 6 | 8, 10 |
| 8. L3 | 7 | 10 |
| 9. Календарь | 6 | — |
| 10. L2 | 7, 8 | — |
| 11. Web Search + URL Fetch | 6 | 15 |
| 12. Миграции + vec0 | 4 | — |
| **13. jpackage** | **0, 3, 7, 11, 17, 18** | — |
| 14. UI-полировка + i18n | 6 | — |
| 15. Внешние инструменты + result-marker | 6, 11 | 16, 17, 19 |
| 16. Изображения | 15 | 17 |
| 17. Диаграммы и графики | 16 | **13** |
| **18. Голос** | — | **13** |
| 19. Decision-слой (остаток) | 3, 15 | — |
| 20. Natural language access | 2–19 | — |

**Порядок гибкий:** фазы 9, 11, 12, 14 можно менять местами в пределах зависимостей. Фазы 16–20 не блокируют основные сценарии.

**Spike в Phase 0 (D-SPIKE-EXTERNAL-DEPS)** — предусловие для фаз 3, 7, 13, 17, 18. При провале spike соответствующая фаза пересматривается до начала.

**Снятие цикла 13↔18:** smoke-тест Whisper в jpackage-образе перенесён из Phase 18 (`18-07`) в Phase 13 (`13-05`). Зависимость Phase 13 → Phase 18 остаётся односторонней; Phase 18 не «разблокирует» Phase 13 и не требует упакованного образа.

---

## 25. Definition of Done

**MVP = Phase 0–20.** Все фазы обязательны.

- Все FR из `REQUIREMENTS.md` реализованы.
- JavaFX-окно без браузера.
- **Java 25, Spring Boot 4.x, OpenJDK 25**, Kotlin DSL, Version Catalog.
- LLM: локальная (Ollama) по умолчанию; облачная — одной настройкой (D-A6).
- **NLI, Whisper, Voices — локальные.**
- **Эмбеддинги всегда локальные** (`nomic-embed-text`, 768) (D-EMBEDDINGS-LOCAL-ONLY, I-14).
- SQLite через Flyway (**все таблицы, включая `chat_memory`**, **и seed-строки `soul`/`user_profile`**); `initialize-schema=never`; версия Spring AI зафиксирована (D-CHAT-MEMORY-SCHEMA-LOCK).
- Writer-pool max=1, read-pool 4–8, WAL, `busy_timeout=5000`, `foreign_keys=ON`.
- **UI блокируется оверлеем только при `processing.step ∈ {archive, summarize, persist}`** (D-REFLECTION-NON-BLOCKING-UI, I-23); во время рефлексии UI доступен.
- `sqlite-vec` загружается; `vec0` не поддерживает ALTER; миграция — через DROP/CREATE/re-embed; **логический ключ `(scope, entity_id)` уникален** (D-VEC-UNIQUE-LOGICAL-KEY, I-13).
- Pre-flight: **LLM, модели, workspace, SQLite, `sqlite-vec` — критичные; NLI критична при `remembrancer.reflection.enabled=true`** (D-NLI-CRITICAL-IF-REFLECTION, I-24); внешние CLI — если whitelist не пуст.
- Очередь с retry (`attempts` с 1, `failed` после 4); не блокирует UI; **тип `dialog` не используется** (D-DIALOG-NO-QUEUE, I-22).
- **Диалог при сбое LLM — ERROR в UI, без очереди.**
- Рефлексия: L1, **L2**, L3, reflect-user, reflect-soul, reflect-knowledge.
- Fail-fast рефлексии: NLI/LLM недоступны → падение, `failed_reason` (D-NO-FALLBACK-REFLECTION, I-21).
- Утренний бриф с `contradictions`, `reviews[]`, `self_stale[]`, `failed_reason`.
- **`resolutions` обновляется через `UPDATE`** (D-RESOLUTIONS-UPDATE).
- Календарь и напоминания, догоняющие; **валидация `end ≥ start`, `repeat_until ≥ start`** (D-CALENDAR-VALIDATION, I-7).
- `vec_embeddings` для саммари, знаний, артефактов; RRF-поиск; приоритет knowledge > summary > artifact (I-19).
- Отмена, перегенерация, перепривязка саммари.
- Артефакты: создание, хранение, поиск, promotion, редактирование.
- Знания: init категории `self`, команды, git-check. **`verified_at` отсутствует.** `commit_hash` nullable (D-COMMIT-HASH-NULLABLE, I-8).
- **UI-редактор** для души, профиля, знаний, артефактов, **саммари (включая L3)** (RichTextFX + commonmark + WebView; D-UI-EDITOR, D-EDIT-SERVICE-SUMMARY).
- **Правка L3** — `revision++`, `content_hash`, `l3_history` (D-L3-REVISION-HISTORY, I-6, I-11).
- Профиль обновляется; предложения по душе не применяются автоматически (I-32).
- Внешние инструменты через whitelist; result-marker с проверкой path: **URL → `MediaFetcher`, локальный файл → `FileAccessValidator`** (D-LOCAL-PATH-VALIDATOR, D-SSRF-SPRING-AI, I-29, I-30).
- Изображения, PlantUML (ELK) + JFreeChart (SVG через JFreeSVG; без Docker), голос, decision-слой (Spring AI advisors + правила + LLM-судья), natural language access.
- **Мультиязычность:** ru + en.
- **Переносимость профиля:** один ZIP возвращает рабочую директорию целиком; пути в БД и манифесте относительные (I-48), снимок БД — `VACUUM INTO` (I-49), восстановление двухфазное (I-50).
- **Всё в SQLite**, кроме архивов, промптов, настроек, резервных копий, generated, логов.
- Приложение не требует Python, Node.js, uvx, Docker, браузера.
- Упаковка через `jpackage` для `.exe`, `.dmg`, `.deb`; native-библиотеки в `app/native/`; **smoke-тест Whisper в упакованном образе пройден (Phase 13, `13-05`)**.
- Документация актуальна. Все `D-*` и `I-*` разрешаются.

---

## 26. Что отложено на потом

- Семантическая кластеризация тем (вместо группировки по тегам).

---

## 27. Связанные документы

- `CONCEPT.md` — общее видение, принципы.
- `INVARIANTS.md` — инварианты проекта (I-*).
- `DECISIONS.md` — принятые решения (D-*).
- `REQUIREMENTS.md` — FR/NFR, AC.
- `DATA_MODEL.md` — схемы SQLite.
- `WORKFLOWS.md` — бизнес-процессы (WF-*).
- `ARCHITECTURE.md` — слои, задачи, модели.
- `INDEX.md` — сводная таблица шагов.
- `GLOSSARY.md` — термины.
- `README.md` — установка, команды.
- `ralph/PROMPT.md`, `ralph/STATE.md`, `ralph/BLOCKED.md`, `ralph/DECISIONS.md`.