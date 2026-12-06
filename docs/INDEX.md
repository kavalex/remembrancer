# INDEX.md — Remembrancer

Сводная таблица шагов проекта. Быстрая навигация по фазам. Используется для планирования, отслеживания прогресса и запуска Ralph loop.

**MVP = Phase 0–20.** Все фазы обязательны. Число шагов берётся из этой таблицы динамически.

**Правило ссылок.** `INDEX.md` — владелец разбивки фаз на шаги. Детали шагов — в `phases/phase-NN/step-MM-<slug>.md`. Содержание фаз — в `docs/ROADMAP.md`. Требования — в `docs/REQUIREMENTS.md`. Инварианты — в `docs/INVARIANTS.md`.

---

## Прогресс

| Фаза | Шагов | Статус |
|---|---|---|
| 0. Скелет + spike внешних зависимостей | 8 | ✅ завершена (8/8) |
| 1. Диалог и raw-persist | 5 | ✅ завершена (5/5) |
| 2. Суммаризация | 6 | ✅ завершена (6/6) |
| 3. Темы, guardrails и confidence (rules + LLM judge) | 8 | ✅ завершена (переработана, D-GLINER-RETIRED) |
| 4. Управление саммари + vector | 7 | ✅ завершена (7/7, с шагом 04-00) |
| 5. Артефакты, знания, promotion, UI-редактор | 9 | ✅ завершена (9/9) |
| 6. Pre-flight, очередь, конкурентность | 6 | ✅ завершена (6/6) |
| 7. Рефлексия, профиль, душа | 10 | ⬜ не начата |
| 8. L3-обзоры | 4 | ⬜ не начата |
| 9. Календарь и напоминания | 6 | ⬜ не начата |
| 10. L2 | 1 | ⬜ не начата |
| 11. Web Search и URL Fetch | 2 | ⬜ не начата |
| 12. Миграции и vec0 | 2 | ⬜ не начата |
| 13. jpackage | 5 | ⬜ не начата |
| 14. UI-полировка и i18n | 3 | ⬜ не начата |
| 15. Внешние инструменты + result-marker | 6 | ⬜ не начата |
| 16. Изображения | 3 | ⬜ не начата |
| 17. Диаграммы и графики | 4 | ⬜ не начата |
| 18. Голос (STT/TTS) как плагины | 10 | ⬜ не начата |
| 19. Decision-слой (остаток) | 4 | ⬜ не начата |
| 20. Natural language access | 4 | ⬜ не начата |
| **Итого** | **112** | |

**Обозначения:** ⬜ не начата · 🟡 в работе · ✅ завершена · ⏸️ отложена
**Обязательность:** обязательный · опциональный · отложенный

---

## Фаза 0: Скелет и spike внешних зависимостей

**Цель:** работающее JavaFX-приложение с pre-flight check, SQLite + `sqlite-vec`, Flyway (все таблицы, включая `chat_memory`, и seed-строки `soul`/`user_profile`), writer-pool и одним вызовом LLM. Плюс — короткие проверки критичных внешних зависимостей (D-SPIKE-EXTERNAL-DEPS).

| Шаг | Файл | Что делает | Сложность | Обязательность |
|---|---|---|---|---|
| ✅ 00-01 | `step-01-gradle.md` | Gradle: Kotlin DSL, Version Catalog, Java 25 | низкая | обязательный |
| ✅ 00-02 | `step-02-javafx-spring.md` | JavaFX + Spring Boot 4.x интеграция | средняя | обязательный |
| ✅ 00-03 | `step-03-sqlite-vec.md` | SQLite + `sqlite-vec` (enableLoadExtension + load_extension); native libs (D-SQLITE-VEC-EXTENSION) | средняя | обязательный |
| ✅ 00-04 | `step-04-flyway.md` | Flyway: **все таблицы, включая `chat_memory`** (D-FLYWAY-CHAT-MEMORY, D-CHAT-MEMORY-SCHEMA-LOCK); **seed-строки `soul` (`id=1`) и `user_profile` (`id=1`)** (D-ALL-IN-SQLITE); Spring AI `initialize-schema=never`; **версия Spring AI зафиксирована в Version Catalog** | средняя | обязательный |
| ✅ 00-05 | `step-05-concurrency.md` | Writer-pool (max=1) + read-pool (4–8); PRAGMA: WAL, busy_timeout, synchronous, **`foreign_keys=ON`**; `ConcurrencyGuard` (D-CONCURRENCY, I-20) | средняя | обязательный |
| ✅ 00-06 | `step-06-splash-llm.md` | Splash screen с pre-flight; подключение к LLM через Spring AI; **i18n-закладка**: все UI-строки через `ResourceBundle` (ru + en) — полировка в Phase 14 (FR-I18N-01) | средняя | обязательный |
| ✅ 00-07 | `step-07-chat-form.md` | Чат-форма с вызовом LLM | низкая | обязательный |
| ✅ 00-08 | `step-08-spike-external-deps.md` | **Spike внешних зависимостей** (D-SPIKE-EXTERNAL-DEPS): `sqlite-vec` в jpackage, NLI ONNX, PlantUML ELK, JFreeChart SVG (JFreeSVG), Whisper JNI на Java 25, `chat_memory` с фиксированной версией Spring AI. **Выполняется до начала Phase 1** (шаги `00-05`…`00-07` от spike не зависят) | средняя | обязательный |

**Критерий завершения:** приложение запускается как JavaFX-окно; splash показывает прогресс; SQLite + `sqlite-vec` работают; Flyway создаёт все таблицы **включая seed-строки `soul`/`user_profile`**; writer-pool/read-pool настроены; ввод → ответ модели; все UI-строки через `ResourceBundle` (ru + en). **Все spike-проверки пройдены** или проблемы выявлены **до** начала Phase 1.

**При провале spike:** пересмотр соответствующей фазы (3, 7, 13, 17, 18) **до** её начала.

**Что НЕ делается:** стриминг, история, темы, саммари, архивы, очередь, артефакты, знания, профиль, душа, decision-слой, NLI, UI-редактор.

---

## Фаза 1: Диалог и raw-persist

**Цель:** полноценный чат с историей, стримингом, сохранением сырого диалога.

| Шаг | Файл | Что делает | Сложность | Обязательность |
|---|---|---|---|---|
| ✅ 01-01 | `step-01-chat-history.md` | История в `chat_memory` (только реплики, I-15) и `messages`. `conversationId = session_id`. Очистка при `/end` и `/new` | средняя | обязательный |
| ✅ 01-02 | `step-02-streaming.md` | Стриминг ответов через `Platform.runLater` | средняя | обязательный |
| ✅ 01-03 | `step-03-raw-persist.md` | Запись реплик в `messages` транзакционно — **без `.jsonl.tmp`** (D-NO-TMP). **Сбой LLM → ERROR, без очереди** (D-DIALOG-NO-QUEUE, I-22) | низкая | обязательный |
| ✅ 01-04 | `step-04-end-session.md` | Завершение сессии: чтение `messages` → ZIP; crash-сценарий по `sessions.ended_at IS NULL`; сессия без реплик (D-SESSION-WITHOUT-MESSAGES). **Активная сессия — nullable `end_reason`** (D-SESSION-ACTIVE-NULLABLE, I-1, I-2) | средняя | обязательный |
| ✅ 01-05 | `step-05-status-bar.md` | Статус-бар с состоянием LLM | низкая | обязательный |

**Критерий завершения:** диалог ведётся; история в `chat_memory`; ответы стримятся; реплики в `messages`; ZIP создаётся; crash-сценарий обрабатывается; **сбой LLM не создаёт запись в `pending_operations`**.

**Что НЕ делается:** суммаризация, темы, рефлексия, retrieval-инструменты (распределены по последующим фазам).

---

## Фаза 2: Суммаризация

**Цель:** после завершения сессии создаётся саммари в SQLite; показывается приветствие; retrieval саммари.

| Шаг | Файл | Что делает | Сложность | Обязательность |
|---|---|---|---|---|
| ✅ 02-01 | `step-01-summarize-task.md` | Задача summarize со structured output (JSON Schema) | средняя | обязательный |
| ✅ 02-02 | `step-02-summary-storage.md` | Запись в `summaries` (**`revision=1`**, **`content_hash`**, D-L3-REVISION-HISTORY, I-6); FTS5-триггеры (`summaries_fts`, I-18) | средняя | обязательный |
| ✅ 02-03 | `step-03-embedding-service.md` | `EmbeddingService` + `nomic-embed-text` (**всегда локальная**, D-EMBEDDINGS-LOCAL-ONLY, I-14); запись в `vec_embeddings` (`scope='summary'`) в одной транзакции с **`upsert` через `DELETE` + `INSERT`** (D-VEC-UNIQUE-LOGICAL-KEY, I-13, I-16) | средняя | обязательный |
| ✅ 02-04 | `step-04-greeting.md` | Приветственное сообщение после сессии | низкая | обязательный |
| ✅ 02-05 | `step-05-summary-view.md` | Просмотр саммари в UI (чтение из SQLite): DTO `SummaryRef`/`SummaryDetail`, `findRecent/findById/findBySessionId`, панель `SummaryView` (read-only, L1, DESC `created`), интеграция в `MainWindow` | высокая | обязательный |
| ✅ 02-06 | `step-06-retrieval-summaries.md` | `@Tool`: `listSummaries`, `readSummary` для `dialogChatClient` через маркер `DialogToolProvider` (`llm/`) + `core/RetrievalService` (имплементирует маркер, llm ∤ core) | средняя | обязательный |

**Критерий завершения:** саммари создаётся в `summaries` с `revision=1`; индексируется в `summaries_fts` и `vec_embeddings`; приветствие показывается; клик на саммари читает содержимое; retrieval-инструменты зарегистрированы.

**Что НЕ делается:** определение темы, RRF-поиск, рефлексия, L3.

---

## Фаза 3: Темы, guardrails и confidence (rules + LLM judge)

**Цель:** диалоги привязываются к темам; input guardrails работают внутри цепочки `ChatClient`; confidence gating готов; авто-определение темы — Phase 4 (эмбеддинги, D-GLINER-RETIRED). Без fallback (D-FAIL-FAST).

> **Переработка (D-GLINER-RETIRED).** Шаги 03-01, 03-02, 03-03 и 03-05 (GLiNER2.5-Decide) **отменены** и заменены ручной фазой [`phase-03-refocus`](../phases/phase-03-refocus/README.md); шаг 03-06 переписан на Spring AI advisors + LLM-судью (D-GUARDRAILS-IN-CHAIN). Ниже — исходный план фазы с пометками о фактическом состоянии.

| Шаг | Файл | Что делает | Сложность | Обязательность |
|---|---|---|---|---|
| ⊘ 03-01 | `step-01-onnx-runtime.md` | **Отменён** (D-GLINER-RETIRED): ONNX-модель `GLiNER2.5-Decide-ONNX` удалена. `onnxruntime` остаётся для NLI (Phase 7) | — | — |
| ⊘ 03-02 | `step-02-tokenizer.md` | **Отменён**: DJL tokenizer удалён вместе с моделью | — | — |
| ⊘ 03-03 | `step-03-decision-service.md` | **Отменён**: `DecisionService`/`GlinerPrompt`/`LogitConverters` удалены | — | — |
| ✅ 03-04 | `step-04-topic-model.md` | **`TopicRepository`** подключается к **существующей таблице `topics`** (создана Flyway Phase 0); список тем по умолчанию | низкая | обязательный |
| ⊘ 03-05 | `step-05-greeting-router.md` | **Переписан**: `TopicRouter` возвращает текущую тему либо список активных; авто-выбор по эмбеддингам — Phase 4 | — | — |
| ✅ 03-06 | `step-06-guardrails-confidence.md` | **Переписан** (`phase-03-refocus`): input guardrails — `RulesGuardAdvisor` + `LlmJudgeGuardAdvisor` внутри цепочки `ChatClient` (D-GUARDRAILS-IN-CHAIN); confidence gating — `ConfidenceService` + LLM-судья, пост-обработка | средняя | обязательный |
| ✅ 03-07 | `step-07-topic-ui.md` | Дерево тем в UI и заголовок чата | высокая | обязательный |
| ✅ 03-08 | `step-08-commands.md` | Команды `/topic`, `/topics`, `/new` | средняя | обязательный |

**Критерий завершения:** тема в заголовке и в дереве; `/topic` переключает; отказ guardrail не вызывает модель и не сохраняет ответ (`guard.deny`); confidence gating добавляет пометку, ответ не удаляется; модель-судья недоступна → ERROR (D-FAIL-FAST); команды работают; `topic_id = NULL` допустим.

**Что НЕ делается:** рефлексия, L3, календарь.

---

## Фаза 4: Управление саммари + векторный поиск

**Цель:** управление саммари; RRF-поиск; сначала vector index, потом search.

> **Задел: эмбеддинг-роутер тем.** Точка решения №1 (greeting-router) освободилась после
> удаления GLiNER (`D-GLINER-RETIRED`). Её закрытие спланировано отдельно —
> [`../phases/phase-04-embedding-router/README.md`](../phases/phase-04-embedding-router/README.md):
> cosine по `topics.embedding`, короткий список, авто-выбор. Шаги этой итерации не входят
> в нумерацию `04-01..04-06` ниже и выполняются вручную.

| Шаг | Файл | Что делает | Сложность | Обязательность |
|---|---|---|---|---|
| ✅ 04-00 | `step-00-read-pool.md` | Read-pool: второй `JdbcTemplate` (`readJdbcTemplate`), репозитории читают через него; схема `vec_embeddings` — `scope`/`entity_id` становятся metadata columns (D-READ-POOL-JDBCTEMPLATE, D-VEC-SCOPE-METADATA) | средняя | обязательный |
| ✅ 04-01 | `step-01-summary-actions.md` | Кнопки «Удалить» и «Перепривязать» (с очисткой `vec_embeddings` и ссылок). **Кнопки «В редактор» здесь нет** — редактор появится в Phase 5 (`05-09`, FR-M-04) | средняя | обязательный |
| ✅ 04-02 | `step-02-regenerate.md` | Перегенерация саммари (по умолчанию `superseded_by`) | средняя | обязательный |
| ✅ 04-03 | `step-03-session-list.md` | Экран списка сессий из таблицы `sessions` + экран обработки архива (создание/перегенерация/удаление саммари) | высокая | обязательный |
| ✅ 04-04 | `step-04-vector-index-summaries.md` | Векторный индекс: `vec_embeddings` (`scope='summary'` — metadata column, `+model`, `+updated_at`, **размерность 768**); индексация через **`upsert`** (D-VEC-UNIQUE-LOGICAL-KEY, I-13) | средняя | обязательный |
| ✅ 04-05 | `step-05-search.md` | `/search` — RRF (FTS5 + vector); **приоритет knowledge > summary > artifact** (I-19); **`@Tool searchMemory`, `@Tool searchTopicMemory`** регистрируются в `dialogChatClient` | средняя | обязательный |
| ✅ 04-06 | `step-06-reindex.md` | `/reindex`: агрегаты UI + FTS5 + `vec_embeddings` (для саммари) | низкая | обязательный |

**Критерий завершения:** операции с саммари работают; `vec_embeddings` очищаются при удалении; клик на теме — список саммари (`04-04` audit-fixup); повторная суммаризация того же содержимого не создаёт дубль (`I-27`); `/search` использует RRF; `/reindex` пересобирает; после двойной индексации — одна запись на `(scope, entity_id)`.

> **Доработки после валидации.** Недочёты реализации вынесены в ручную итерацию [`../phases/phase-04-audit-fixup/README.md`](../phases/phase-04-audit-fixup/README.md) (6 шагов: порядок запуска бэкфилла, кнопки саммари, идемпотентность `createSummary`, клик по теме, мёртвый код и константы, синхронизация документации).

**Что НЕ делается:** артефакты, знания, рефлексия, L3, календарь, **UI-редактор** (см. Phase 5).

---

## Фаза 5: Артефакты, знания, promotion, UI-редактор

**Цель:** артефакты, курируемая база знаний, promotion, UI-редактор для души/профиля/знаний/артефактов/**саммари (включая L3)**.

| Шаг | Файл | Что делает | Сложность | Обязательность |
|---|---|---|---|---|
| ✅ 05-01 | `step-01-artifact-model.md` | **`ArtifactRepository`** подключается к таблице `artifacts` (создана Flyway Phase 0); `@Tool`: `saveArtifact`, `listArtifacts`, `readArtifact` | средняя | обязательный |
| ✅ 05-02 | `step-02-artifact-vector-ui.md` | Индексация артефактов (`scope='artifact'`, I-17); UI просмотра артефактов | средняя | обязательный |
| ✅ 05-03 | `step-03-knowledge-model.md` | **`KnowledgeRepository`** подключается к таблице `knowledge` (создана Flyway Phase 0); enum `category`: `self|tool|repo|general`; поля `review_after`, `commit_hash` (**nullable**, D-COMMIT-HASH-NULLABLE, I-8), `source`. **Без `verified_at`** (D-NO-VERIFIED-AT) | средняя | обязательный |
| ✅ 05-04 | `step-04-knowledge-initializer.md` | `KnowledgeInitializer` — первичная инициализация (D-F5, I-33). Категория `self` из шаблонов, `commit_hash = git rev-parse HEAD` (или NULL вне git, D-COMMIT-HASH-NULLABLE). Выполняется в pre-flight при первом запуске | средняя | обязательный |
| ✅ 05-05 | `step-05-knowledge-tools.md` | `@Tool`: `listKnowledge`, `readKnowledge`, **`getProfile`** (D-D1 — читает seed-строку `user_profile`, созданную Flyway Phase 0) | средняя | обязательный |
| ✅ 05-06 | `step-06-knowledge-commands.md` | Команды: `/knowledge add|self|tools|stale|open|verify|postpone|refresh [id|self|all]` | высокая | обязательный |
| ✅ 05-07 | `step-07-knowledge-promotion.md` | **`/knowledge from`**, `@Tool promoteToKnowledge` | средняя | обязательный |
| ✅ 05-08 | `step-08-knowledge-vector.md` | Индексация знаний в `vec_embeddings` (`scope='knowledge'`, I-17); `rebuildIndex` | средняя | обязательный |
| ✅ 05-09 | `step-09-ui-editor.md` | `MarkdownEditorDialog` (RichTextFX + commonmark + WebView); `EditService`; `/edit`; экспорт/импорт markdown (опционально). **`EditService` покрывает душу, профиль, знания, артефакты, саммари — включая L3** (D-UI-EDITOR, D-EDIT-SERVICE-SUMMARY). **`/edit soul` для души** (D-SOUL-EDIT-COMMAND). **FR-M-04** (кнопка «В редактор» для саммари) — реализуется здесь. **L3-ветка реализуется здесь, но end-to-end тестируется в `08-04`** — до появления L3 (`08-02`) её нельзя проверить. **Душа и профиль доступны благодаря seed-строкам Flyway Phase 0** | высокая | обязательный |

**Критерий завершения:** артефакты и знания работают; promotion; `KnowledgeInitializer` создаёт категорию `self`; retrieval через `@Tool` (`listKnowledge`, `readKnowledge`, `getProfile`); `/knowledge *` работают; UI-редактор сохраняет правки с пересчётом эмбеддингов, включая саммари, **душу и профиль** (через seed-строки); **FR-M-04 реализован**.

> **Правка плана до реализации.** Четыре межшаговых дефекта спецификаций (пустой `content` при `create`, падение `embed()` на каркасе знания, отсутствие пути чтения для `/knowledge refresh all`, расположение `KnowledgeCategory` в `storage/`) устранены до старта фазы — см. [`../phases/phase-05-plan-fixup/README.md`](../phases/phase-05-plan-fixup/README.md) и `ralph/DECISIONS.md` (§ `fixup/05`). Файлы шагов `05-03`, `05-04`, `05-06`, `05-08`, `05-09` обновлены; нумерация и состав шагов не изменились.

**Что НЕ делается:** git-check `self` (в Phase 7), L3-генерация (Phase 8), тестирование L3-ветки `EditService` (в Phase 8), рефлексия, календарь.

---

## Фаза 6: Pre-flight, очередь, конкурентность

**Цель:** устойчивость к недоступности ресурсов; блокировка UI **только при критичных операциях**.

| Шаг | Файл | Что делает | Сложность | Обязательность |
|---|---|---|---|---|
| ✅ 06-01 | `step-01-startup-checker.md` | Pre-flight: **NLI — критичная, если `remembrancer.reflection.enabled=true`** (D-NLI-CRITICAL-IF-REFLECTION, замена D-NLI-NOT-CRITICAL, I-24); `sqlite-vec` — критичная; **seed-строки `soul`/`user_profile` — проверить наличие; восстановить при внешнем удалении (fallback D-F6), штатно не создавать**; crash-сессии. **Версия схемы — таблица `schema_version`** (не `db_schema_version`) | средняя | обязательный |
| ✅ 06-02 | `step-02-diagnostic-screen.md` | Экран диагностики с инструкциями (`CheckItem.instruction`, fallback на бандл) | средняя | обязательный |
| ✅ 06-03 | `step-03-pending-service.md` | `PendingOperationsService`: `attempts = 1` (I-25), backoff 1/5/15/60 мин (I-26). **Тип `dialog` не используется** (D-DIALOG-NO-QUEUE, I-22) | средняя | обязательный |
| ✅ 06-04 | `step-04-auto-retry.md` | Auto-retry; `ResourceMonitor`; retry по событию | высокая | обязательный |
| ✅ 06-05 | `step-05-pending-ui.md` | UI очереди; команды `/pending`, `/retry`, `/retry all`, `/cancel`; уведомления в чате | средняя | обязательный |
| ✅ 06-06 | `step-06-overlay-blocker.md` | `OverlayBlocker` — блокировка UI **только при `processing.step ∈ {archive, summarize, persist}`** (D-CONCURRENCY, D-REFLECTION-NON-BLOCKING-UI, I-23). Шаги `reflect-*` **не блокируют UI** | средняя | обязательный |

**Критерий завершения:** pre-flight работает (NLI блокирует запуск при включённой рефлексии); **seed-строки `soul`/`user_profile` присутствуют и восстанавливаются при внешнем удалении**; `attempts` с 1; `failed` после 4; команды очереди работают; **UI блокируется только на `archive/summarize/persist`**; `dialog` не попадает в очередь.

**Что НЕ делается:** рефлексия, L3, календарь.

---

## Фаза 7: Рефлексия, профиль, душа

**Цель:** конфликты между саммари (**L1**); профиль; предложения по душе; UI-редактор души/профиля. **L2 — в Phase 10.**

| Шаг | Файл | Что делает | Сложность | Обязательность |
|---|---|---|---|---|
| ⬜ 07-01 | `step-01-nli-runtime.md` | ONNX Runtime; NLI-модель `cointegrated/rubert-base-cased-nli-threeway` | высокая | обязательный |
| ⬜ 07-02 | `step-02-nli-classifier.md` | `NliService` — классификация пар (entailment/contradiction/neutral) | средняя | обязательный |
| ⬜ 07-03 | `step-03-reflection-l1.md` | Reflection L1 (**внутри темы**): эмбеддинг-фильтр + NLI → `contradicts` в `summaries`. **L2 (cross-topic) — Phase 10** (D-F8) | высокая | обязательный |
| ⬜ 07-04 | `step-04-scheduler.md` | Ночной запуск (Spring Scheduler); `/reflect`; `/reflect user` (D-G2). **Рефлексия не блокирует UI** (D-REFLECTION-NON-BLOCKING-UI, I-23) | средняя | обязательный |
| ⬜ 07-05 | `step-05-brief-storage.md` | Бриф в `pending_briefs`: `contradictions`, `reviews[]`, `self_stale[]`, `failed_reason`. **`resolutions='[]'`** (заполняется позже через `UPDATE`, D-RESOLUTIONS-UPDATE) | средняя | обязательный |
| ⬜ 07-06 | `step-06-brief-ui.md` | Экран брифа; разрешение конфликтов (**удаление вытесненных**, D-E3); **`resolutions` через `UPDATE`** (D-RESOLUTIONS-UPDATE, D-B10) | высокая | обязательный |
| ⬜ 07-07 | `step-07-user-profile.md` | `UserProfileService`; `reflect-user` (чанкование по дням); **UPDATE seed-строки `user_profile` (`id=1`)** | средняя | обязательный |
| ⬜ 07-08 | `step-08-soul-service.md` | `SoulService`; **UPDATE seed-строки `soul` (`id=1`)**; `version++`; история не хранится (D-E4). **`/edit soul`, не `/soul edit`** (D-SOUL-EDIT-COMMAND) | средняя | обязательный |
| ⬜ 07-09 | `step-09-reflect-soul.md` | `reflect-soul`: INSERT в `soul_proposals`; `/soul apply`, `/soul reject` (D-G1). **`/soul edit` не вводится** | средняя | обязательный |
| ⬜ 07-10 | `step-10-ui-editor-soul.md` | UI-редактор для души и профиля (`MarkdownEditorDialog` + `EditService`, WF-23) | средняя | обязательный |

**Критерий завершения:** L1 находит противоречия; бриф содержит все разделы; конфликт удаляет вытесненное; `resolutions` заполняется через `UPDATE`; профиль обновляется; душа меняется по подтверждению или через UI-редактор; при сбое NLI/LLM — вся рефлексия падает (D-NO-FALLBACK-REFLECTION, I-21); **UI не блокируется во время рефлексии**.

**Что НЕ делается:** **L2 (Phase 10)**, L3, календарь, внешние инструменты.

---

## Фаза 8: L3-обзоры

**Цель:** у каждой активной темы есть обзорное саммари.

| Шаг | Файл | Что делает | Сложность | Обязательность |
|---|---|---|---|---|
| ⬜ 08-01 | `step-01-l3-prompt.md` | Промпт и структура L3 (Суть, Состояние, Решения, Вопросы, Шаги) | низкая | обязательный |
| ⬜ 08-02 | `step-02-l3-generation.md` | Генерация L3 в ReflectionJob, **UPDATE** в `summaries` (`level=L3`). **Одна L3 на тему — частичный уникальный индекс** (I-11) | средняя | обязательный |
| ⬜ 08-03 | `step-03-l3-history.md` | **`l3_history` — массив `{topic_id, revision, updated_at, content_hash}` внутри `reflection_runs`** (D-L3-REVISION-HISTORY, D-L3-HISTORY-LOCATION, I-6). При изменении содержимого — `revision++`, `content_hash`; опциональный экспорт в markdown | средняя | обязательный |
| ⬜ 08-04 | `step-04-l3-ui.md` | Отображение L3 в UI; агрегаты (`l3_id`, `l3_exists`); **`@Tool getL3`** регистрируется в `dialogChatClient` (D-D1); **правка L3 через UI-редактор с `revision++`** (D-EDIT-SERVICE-SUMMARY). **Здесь же — end-to-end тест L3-ветки `EditService`, реализованной в `05-09`** | средняя | обязательный |

**Критерий завершения:** L3 — UPDATE в `summaries`; `l3_history` фиксирует `{topic_id, revision, updated_at, content_hash}`; L3 первым в дереве; агрегаты обновлены; ровно одна L3 на тему; **`@Tool getL3` работает**; **L3-ветка `EditService` протестирована через UI-редактор**.

---

## Фаза 9: Календарь и напоминания

**Цель:** календарь через чат; напоминания; догоняющие напоминания.

| Шаг | Файл | Что делает | Сложность | Обязательность |
|---|---|---|---|---|
| ⬜ 09-01 | `step-01-calendar-model.md` | **`CalendarRepository`** подключается к таблице `calendar_events` (создана Flyway Phase 0) (`reminder_minutes` дефолт 15, `repeat_until`). **Валидация `end ≥ start`, `repeat_until ≥ start`** (D-CALENDAR-VALIDATION, I-7) | средняя | обязательный |
| ⬜ 09-02 | `step-02-calendar-tools.md` | `@Tool`: `createEvent`, `listEvents`, `findEvent`, `deleteEvent` | средняя | обязательный |
| ⬜ 09-03 | `step-03-reminder-scheduler.md` | Spring Scheduler раз в минуту; напоминания в чате | средняя | обязательный |
| ⬜ 09-04 | `step-04-reminder-queue.md` | Очередь напоминаний; **догоняющие** (окно 24 часа, D-E6/E14) | средняя | обязательный |
| ⬜ 09-05 | `step-05-ics-export.md` | Экспорт в `.ics` через ical4j | низкая | опциональный |
| ⬜ 09-06 | `step-06-calendarfx-view.md` | Окно CalendarFX | высокая | опциональный |

**Критерий завершения:** события создаются с валидацией; напоминания приходят; догоняющие показываются одним сообщением; `repeat_until` работает; невалидные события отклоняются; `.ics`-экспорт и CalendarFX — опционально.

---

## Фаза 10: L2

**Цель:** рефлексия между темами (cross-topic).

**Обоснование выделения в отдельную фазу** (D-F8): L2 имеет собственный критерий завершения (группировка по тегам, эмбеддинг-фильтр, счётчики `cross_topic_pairs_checked`, `cross_topic_contradictions`) и **не блокирует Phase 7** (L1, профиль, душа, knowledge-check).

| Шаг | Файл | Что делает | Сложность | Обязательность |
|---|---|---|---|---|
| ⬜ 10-01 | `step-01-l2-cross-topic.md` | L2: группировка по тегам, эмбеддинг + NLI; `cross_topic_pairs_checked`, `cross_topic_contradictions` в `reflection_runs` | средняя | обязательный |

**Критерий завершения:** L2 работает; `contradicts` между темами фиксируются; счётчики в `reflection_runs`.

---

## Фаза 11: Web Search и URL Fetch

**Цель:** нативные Java-инструменты для веба (без MCP).

| Шаг | Файл | Что делает | Сложность | Обязательность |
|---|---|---|---|---|
| ⬜ 11-01 | `step-01-web-search.md` | `WebSearchService` (DuckDuckGo HTML-эндпоинт, топ-5); `@Tool webSearch(query)`; rate limit 5/мин | средняя | обязательный |
| ⬜ 11-02 | `step-02-url-fetch.md` | `UrlFetchService` (`HttpClient` + `jsoup`, лимит 50 000); `@Tool fetchUrl(url)`; **`MediaFetcher` + `SsrfSafeDnsResolver` — только для URL** (D-SSRF-SPRING-AI, I-30) | средняя | обязательный |

**Критерий завершения:** Web Search и `fetchUrl` работают; `MediaFetcher` блокирует SSRF; rate limit соблюдается; MCP не используется.

---

## Фаза 12: Миграции и vec0

**Цель:** версионирование схемы и миграции.

| Шаг | Файл | Что делает | Сложность | Обязательность |
|---|---|---|---|---|
| ⬜ 12-01 | `step-01-schema-migrations.md` | Flyway-миграции; **единственная версия схемы — таблица `schema_version`** (D-ALL-IN-SQLITE, не `db_schema_version`); бэкап `remembrancer.db`; dry-run; откат. **Миграция `chat_memory` проверяется интеграционным тестом** (D-CHAT-MEMORY-SCHEMA-LOCK). Закладка для плагинов: таблица `plugins(...)` и каталог `workspace/plugins/` без загрузчика. **Фундамент переносимости уже готов:** роли `WorkspaceLayout`, манифест, `VACUUM INTO`-снимок и двухфазное восстановление реализованы (I-48…I-50) — шаг должен сохранить контракт `schema_version` и не ломать манифест | высокая | обязательный |
| ⬜ 12-02 | `step-02-vec0-migration.md` | Миграция `vec_embeddings` (D-VEC0-ALTER-DESTRUCTIVE): `DROP` → `CREATE` → re-embed; **только при явной смене модели эмбеддингов**; опциональная команда `/migrate` | средняя | обязательный |

**Критерий завершения:** миграции работают с dry-run и бэкапом; при явной смене модели эмбеддингов выполняется `DROP`/`CREATE`/re-embed; миграция `chat_memory` проверяется тестом.

---

## Фаза 13: jpackage

**Цель:** нативный дистрибутив для трёх платформ. **Включает smoke-тест Whisper в упакованном образе** (перенесено из Phase 18).

| Шаг | Файл | Что делает | Сложность | Обязательность |
|---|---|---|---|---|
| ⬜ 13-01 | `step-01-jpackage-linux.md` | `.deb` (Linux); JRE включён; не требует установки JVM (D-A2) | средняя | обязательный |
| ⬜ 13-02 | `step-02-jpackage-macos.md` | `.dmg` (macOS) | средняя | обязательный |
| ⬜ 13-03 | `step-03-jpackage-windows.md` | `.exe` (Windows) | средняя | обязательный |
| ⬜ 13-04 | `step-04-native-libs.md` | Native-библиотеки в `app/native/`: `sqlite-vec`, Whisper (`System.load()`), ONNX Runtime; модели (NLI, Whisper, Voices); PlantUML+ELK, JFreeChart (**SVG через JFreeSVG**, D-MERMAID-REPLACED-ADDENDUM). Закладка для плагинов: в образ включены контракты `plugin-api`/`plugin-api-ui` и внешняя папка `plugins/` рядом с workspace. **При упаковке учесть переносимость:** `remembrancer.db`, `config/` и `prompts/` не должны попадать в образ приложения; `models/` остаётся вне профиля | высокая | обязательный |
| ⬜ **13-05** | `step-05-jpackage-whisper.md` | **Smoke-тест Whisper в упакованном образе**: проверка загрузки Whisper native lib (`System.load()`) и работоспособности STT в собранном jpackage-образе. Ранее был в Phase 18 (`18-07`); перенесён сюда, т.к. упаковка — часть Phase 13 (D-WHISPER-JPACKAGE) | средняя | обязательный |

**Критерий завершения:** приложение упаковано для трёх платформ; запуск без JVM; native-библиотеки загружаются; `sqlite-vec` работает в упакованном приложении; **Whisper native lib загружается и STT работает в упакованном образе**.

---

## Фаза 14: UI-полировка и i18n

**Цель:** завершённый UX; полировка i18n, заложенной в Phase 0.

| Шаг | Файл | Что делает | Сложность | Обязательность |
|---|---|---|---|---|
| ⬜ 14-01 | `step-01-shortcuts-autocomplete.md` | Горячие клавиши; Tab-автодополнение команд. **Этап F3a**: реестр `CommandDefinition` для `/help` и автодополнения (без изменения dispatch) | средняя | обязательный |
| ⬜ 14-02 | `step-02-i18n-polish.md` | **Полировка** `messages_ru.properties` / `messages_en.properties`; переключение языка. Закладка i18n — Phase 0 (`00-06`, FR-I18N-01); здесь — доведение до полного покрытия (FR-I18N-02, FR-I18N-03). **Закладка F4**: цепочка бандлов с префиксом `plugin.<id>.`; существующий `ResourceBundle` остаётся базовым | средняя | обязательный |
| ⬜ 14-03 | `step-03-settings.md` | Настройки: голос, язык, провайдер LLM. **Закладка**: слоты `UiExtension` для будущих вкладок плагинов | средняя | обязательный |

**Критерий завершения:** все UI-строки в `ResourceBundle`; переключение языка без перезапуска; автодополнение работает.

---

## Фаза 15: Внешние инструменты и result-marker

**Цель:** запуск внешних CLI + парсинг result-marker.

| Шаг | Файл | Что делает | Сложность | Обязательность |
|---|---|---|---|---|
| ⬜ 15-01 | `step-01-external-service.md` | `ExternalToolService` + whitelist (I-28); cwd/env/stdout-лимит 1 МБ (D-E9). **Закладка**: запись инструмента описывается `ToolDescriptor` (id, версия, источник, права, включён), а не сырой строкой whitelist | средняя | обязательный |
| ⬜ 15-02 | `step-02-external-tools.md` | `@Tool runExternalAgent(name, task, cwd?, timeout?)`. **Закладка**: инструмент регистрируется в `ToolRegistry` и доступен будущим плагинам по тому же контракту | средняя | обязательный |
| ⬜ 15-03 | `step-03-external-logging.md` | Логи в `logs/external/`; аудит `audit.jsonl` (I-31) | низкая | обязательный |
| ⬜ 15-04 | `step-04-external-safety.md` | Таймауты; валидация; **запрет интерпретаторов** (`sh`, `bash`, `python`, `node`, NFR-S-03) | средняя | обязательный |
| ⬜ 15-05 | `step-05-external-ui.md` | Команды `/tools`, `/run`, `/logs`. **Закладка**: команды регистрируются через `CommandRegistry` (F3b), не хардкодятся | средняя | обязательный |
| ⬜ 15-06 | `step-06-result-marker.md` | Result-marker `<result path="..." type="..."/>`. **Проверка path:** URL → `MediaFetcher` (I-30); **локальный файл → `FileAccessValidator`** (D-LOCAL-PATH-VALIDATOR, I-29) | средняя | обязательный |

**Критерий завершения:** инструменты запускаются; cwd/env/stdout-лимит работают; result-marker парсится с корректной проверкой path (URL vs локальный файл); логи и аудит сохраняются.

---

## Фаза 16: Изображения

**Цель:** отображение изображений в чате.

| Шаг | Файл | Что делает | Сложность | Обязательность |
|---|---|---|---|---|
| ⬜ 16-01 | `step-01-image-message.md` | `ImageMessage` — JavaFX-компонент (`VBox` с `Label` и `ImageView`) | средняя | обязательный |
| ⬜ 16-02 | `step-02-show-image.md` | `@Tool showImage(path, caption)`; `ImageService` + **`FileAccessValidator`** (D-LOCAL-PATH-VALIDATOR, I-29): whitelist директорий/расширений, лимит 10 МБ; клик → внешний просмотрщик | средняя | обязательный |
| ⬜ 16-03 | `step-03-image-from-result.md` | Интеграция с result-marker `type="image"` (Phase 15) | средняя | обязательный |

**Критерий завершения:** `showImage` отображает картинку; result-marker `type="image"` показывает автоматически; клик открывает; файлы вне whitelist и > 10 МБ блокируются.

---

## Фаза 17: Диаграммы и графики

**Цель:** локальный рендеринг диаграмм (PlantUML + ELK) и графиков (JFreeChart) без Docker.

| Шаг | Файл | Что делает | Сложность | Обязательность |
|---|---|---|---|---|
| ⬜ 17-01 | `step-01-plantuml.md` | PlantUML + **ELK layout** (встроен в `plantuml.jar` с V1.2024.6, D-PLANTUML-ELK); `DiagramService` → SVG headless | средняя | обязательный |
| ⬜ 17-02 | `step-02-jfreechart.md` | JFreeChart; `ChartService` → **SVG через JFreeSVG** / PNG (D-MERMAID-REPLACED-ADDENDUM) | средняя | обязательный |
| ⬜ 17-03 | `step-03-tools.md` | `@Tool generateDiagram(code)`, `@Tool generateChart(spec)`; файлы в `generated/diagrams/`, `generated/charts/` | средняя | обязательный |
| ⬜ 17-04 | `step-04-failure-modes.md` | Отображение через `ImageMessage`; **два failure modes**: инфраструктурный → ERROR; per-diagram → код как код-блок | средняя | обязательный |

**Критерий завершения:** `generateDiagram("...")` и `generateChart(...)` показывают результат; sequence/activity работают без Graphviz; при инфраструктурном сбое — ERROR; при невалидном коде — код-блок.

---

## Фаза 18: Голос (STT/TTS) как плагины

**Цель:** голосовой ввод и озвучка **в dev-режиме**, реализованные через систему плагинов: пользователь подключает свои региональные модели и движки. Встроенные Whisper и Voices — первый потребитель того же SPI (`source = BUILTIN`). **Smoke-тест в jpackage-образе — Phase 13 (`13-05`).**

| Шаг | Файл | Что делает | Сложность | Обязательность |
|---|---|---|---|---|
| ⬜ 18-01 | `step-01-plugin-api.md` | Контракты `plugin.api` (пакет, не модуль — NFR-P-08): `Plugin`, `PluginDescriptor`, `ApiVersion`, `Permission`, `PluginContext`, `ToolContribution` (без вендорных типов), `CommandContribution`, `I18nContribution`. Слои `PluginApi`/`Voice` в матрице ArchUnit + канарейка запрета внутренних импортов | высокая | обязательный |
| ⬜ 18-02 | `step-02-plugin-runtime.md` | Рантайм: discovery `plugins/*.jar`, фильтрующий `PluginClassLoader` (только JDK + `plugin.api`), enable/disable без выгрузки, `plugins/data/<id>/`, `plugins/native/<id>/`, `plugins/.pending/`, изоляция сбоя (ERROR → плагин отключён, ядро живёт) | высокая | обязательный |
| ⬜ 18-03 | `step-03-speech-spi.md` | Speech SPI: `SpeechToTextEngine`, `TextToSpeechEngine`, `AudioClip` (read-only `ByteBuffer`), `Transcript`, `VoiceSpec`, `CancellationToken`; `SpeechEngineRegistry.resolve(kind, language)`; `remembrancer.voice.*`; роль `PLUGIN(true, MERGE, true)` в `WorkspaceLayout` + обновление `WorkspaceLayoutTest` | высокая | обязательный |
| ⬜ 18-04 | `step-04-whisper-builtin.md` | Whisper JNI (`GiviMAD/whisper-jni`, `ggml-base`) как `BUILTIN` (FR-VO-02); `System.load()` native lib (D-WHISPER-JPACKAGE); библиотеки в `app/native/` | высокая | обязательный |
| ⬜ 18-05 | `step-05-voices-builtin.md` | Voices (ONNX Runtime) как `BUILTIN` (FR-VO-03) | средняя | обязательный |
| ⬜ 18-06 | `step-06-audio-service.md` | `AudioService` (`javax.sound.sampled`): захват 16 кГц моно, воспроизведение, ресемплинг, таймаут, отмена | высокая | обязательный |
| ⬜ 18-07 | `step-07-voice-ui.md` | Кнопка «🎤»; индикаторы **Слушаю → Распознаю → Думаю → Говорю** (D-VOICE-INDICATORS-ORDER); «🔊» на репликах; кэш синтеза `generated/tts/` | средняя | обязательный |
| ⬜ 18-08 | `step-08-plugins-ui.md` | `/plugins`, вкладка через `UiExtension.SETTINGS_TAB`, диалог согласия с разрешениями, i18n-цепочка `plugin.<id>.`; заполнение `plugins[]` и списка моделей в манифесте профиля | средняя | обязательный |
| ⬜ 18-09 | `step-09-settings.md` | Настройки: движок, модель (в т.ч. региональная из `models/stt\|tts/<engine>/`), язык, голос, скорость; предупреждение AVX2 на Windows | средняя | обязательный |
| ⬜ 18-10 | `step-10-plugin-update.md` | Установка/обновление: проверка `manifest_sha256` и `ApiVersion`, стейджинг в `plugins/.pending/` до перезапуска, `hot_reloadable` по разрешениям, статус «требуется перезапуск» с причиной. `/plugins install` недоступен через natural language | средняя | обязательный |

**Критерий завершения:** push-to-talk распознаёт в текст; «🔊» озвучивает; настройки доступны; на Windows показывается предупреждение; сторонний JAR в `plugins/` после согласия даёт свой движок; региональная модель подхватывается без плагина; плагин с падающим `init()` не мешает старту. **Работа в dev-режиме** (`./gradlew run`). Smoke-тест в упакованном образе — Phase 13 (`13-05`).

---

## Фаза 19: Decision-слой (остальные 7 точек)

**Цель:** интеграция оставшихся точек decision-слоя. Guardrails и confidence — в Phase 3; greeting-router на эмбеддингах — Phase 4.

| Шаг | Файл | Что делает | Сложность | Обязательность |
|---|---|---|---|---|
| ⬜ 19-01 | `step-01-spring-ai-advisors.md` | Spring AI: `ToolSearchToolCallingAdvisor` (tool selection), `ToolCallingAdvisor` + `ToolExecutionEligibilityChecker` (gate tool calls). **Закладка**: selection и gate работают по `ToolDescriptor`, инструменты плагинов проходят те же правила | средняя | обязательный |
| ⬜ 19-02 | `step-02-main-llm-decisions.md` | Основная LLM: model router (`@Tool selectModel`), judge, RAG post-processor (+ RRF/cosine). **Закладка**: список инструментов для LLM приходит из `ToolRegistry` через `ToolCallbackProvider`, а не собирается при старте | средняя | обязательный |
| ⬜ 19-03 | `step-03-rules.md` | Правила: queue prioritization, reflection check (без ML) | низкая | обязательный |
| ⬜ 19-04 | `step-04-integration.md` | Интеграция всех 10 точек; регрессия. Fallback не используется (D-FAIL-FAST) | средняя | обязательный |

**Критерий завершения:** все 10 точек интегрированы; gate tool calls и tool selection через Spring AI; model router, judge, RAG через LLM; queue prioritization и reflection check — правила; при недоступности модели — ERROR.

---

## Фаза 20: Natural language access

**Цель:** все команды доступны через естественный язык (D-FULL-NL-MAPPING).

| Шаг | Файл | Что делает | Сложность | Обязательность |
|---|---|---|---|---|
| ⬜ 20-01 | `step-01-nl-group1.md` | Группа 1 (reflection/brief/topic/session): `runReflection`, `getBrief`, `switchTopic`, `endSession`, `startNewSession`, `listTopics` | средняя | обязательный |
| ⬜ 20-02 | `step-02-nl-group2.md` | Группа 2 (profile/soul): `getProfile`, `getSoul`, `listSoulProposals`, `applySoulProposal`, `rejectSoulProposal`, `editSoul` (открывает UI-редактор, D-SOUL-EDIT-COMMAND) | средняя | обязательный |
| ⬜ 20-03 | `step-03-nl-group3.md` | Группа 3 (tools/knowledge/migration): `listTools`, `listPending`, `listArtifacts`, `listKnowledgeCategories`, `startMigration`, `applyMigration`, `runExternal`, `searchMemory` | средняя | обязательный |
| ⬜ 20-04 | `step-04-integrate-dialog.md` | Подключение к `dialogChatClient`; регрессия слэш-команд. **Закладка**: NL-намерения мапятся в `CommandRegistry.id`, одна логика на слэш и NL | средняя | обязательный |

**Критерий завершения:** все команды из FR-D-05 имеют NL-аналог; «отредактируй душу» → открытие `MarkdownEditorDialog`; слэш-команды продолжают работать.

---

## Сводная статистика

### По сложности

| Сложность | Количество шагов |
|---|---|
| низкая | ~16 |
| средняя | ~75 |
| высокая | ~21 |
| **Итого** | **112** |

### По обязательности

| Категория | Количество |
|---|---|
| обязательные | 110 |
| опциональные | 2 |
| отложенные | 0 |

### Оценка времени

При темпе **2–3 вечера в неделю**:

| Сложность | Вечеров на шаг | Всего |
|---|---|---|
| низкая | 1 | 16 |
| средняя | 1.5 | 112.5 |
| высокая | 2.5 | 52.5 |
| **Итого** | | **~181 вечер** |

Это **15–19 месяцев** в комфортном темпе. При **5 вечерах в неделю** — **8–9 месяцев**.

---

## Порядок и зависимости

| Фаза | Зависит от | Разблокирует |
|---|---|---|
| 0. Скелет + spike внешних зависимостей | — | всё (при успехе spike) |
| 1. Диалог | 0 | 2, 3 |
| 2. Суммаризация | 1 | 3, 4 |
| 3. Темы + guardrails + confidence | 1, 2 | 4, 5, 19 |
| 4. Управление саммари + vector | 2, 3 | 5, 6 |
| 5. Артефакты, знания, UI-редактор | 3, 4 | 6 |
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
| **18. Голос (STT/TTS) как плагины** | **12, 13, 14-01, 15-02** | **13** |
| 19. Decision-слой (остаток) | 3, 15 | — |
| 20. Natural language access | 2–19 | — |

**Порядок гибкий:** фазы 9, 11, 12, 14 можно менять местами в пределах зависимостей. Фазы 16–20 не блокируют основные сценарии. Шаги внутри фазы — строго последовательны.

**Spike в Phase 0 (шаг 00-08, D-SPIKE-EXTERNAL-DEPS)** — предусловие для фаз 3, 7, 13, 17, 18. При провале spike соответствующая фаза пересматривается до начала.

**Снятие цикла 13↔18** (D-WHISPER-JPACKAGE): smoke-тест Whisper в jpackage-образе перенесён из Phase 18 (`18-07`) в Phase 13 (`13-05`). Зависимость Phase 13 → Phase 18 — односторонняя; Phase 18 не «разблокирует» Phase 13.

**Фаза 18 зависит от ранних закладок (D-PLUGIN-API-AS-PACKAGES).** Закладки в `12-01` (таблица `plugins`), `14-01` (`CommandRegistry`), `15-02` (`ToolRegistry`) к началу фазы 18 должны быть реализованы: шагам 18-08 и 18-10 некуда регистрировать команды и инструменты. Фаза остаётся в конце плана, потому что голос не блокирует основные сценарии.

---

## Как использовать с Ralph loop

1. **На старте** — установить `ralph/STATE.md` на текущий шаг (сейчас `00-02`, т.к. `00-01` выполнен).
2. **На каждой итерации** — агент читает `ralph/PROMPT.md`, `ralph/STATE.md`, файл текущего шага `phases/phase-NN/step-MM-*.md`, выполняет, коммитит, обновляет `STATE.md`.
3. **Переход между шагами** — автоматический, внутри той же итерации.
4. **Обязательные / опциональные / отложенные шаги:**
   - обязательные — выполнить;
   - опциональные — выполнить, если не блокирует; при пропуске — в `ralph/DECISIONS.md`;
   - отложенные — пометить ⏸️, не выполнять.
5. **После каждой фазы** — вручную проверить критерий завершения.
6. **При блокировке** — `ralph/BLOCKED.md` + `<promise>BLOCKED</promise>`.
7. **При завершении всех шагов** — `<promise>DONE</promise>`.
8. **Шаг 00-08 (spike):** при провале любого из spike-пунктов — `ralph/BLOCKED.md` с описанием; обновление `ROADMAP.md` / `DECISIONS.md` до продолжения.

---

## Что делать после завершения всех фаз

Единственное направление, отложенное на будущее:

- **Семантическая кластеризация тем** — вместо группировки по тегам (указано в `ROADMAP §26`).

Все остальные ранее отложенные направления (векторный индекс, мультиязычность, обновление знаний, images, диаграммы/графики, voice, decision-слой, result-marker, promotion, Web Search, natural language access, UI-редактор) **включены в Phase 0–20**.

---

## Связанные документы

Все документы — в `docs/`:

- `CONCEPT.md` — общее видение, принципы.
- `INVARIANTS.md` — инварианты проекта (I-*).
- `DECISIONS.md` — принятые решения (D-*).
- `REQUIREMENTS.md` — FR/NFR, AC.
- `ARCHITECTURE.md` — слои, задачи, модели.
- `DATA_MODEL.md` — схемы SQLite.
- `WORKFLOWS.md` — бизнес-процессы (WF-*).
- `ROADMAP.md` — фазы (Phase 0–20).
- `GLOSSARY.md` — термины.
- `README.md` — установка, команды.
- `ralph/PROMPT.md`, `ralph/STATE.md`, `ralph/BLOCKED.md`, `ralph/DECISIONS.md`.