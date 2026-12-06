# DECISIONS.md — Remembrancer

Реестр ключевых технических решений. Каждое решение имеет идентификатор `D-XXX`, используемый как краткая ссылка в других документах.

**Статус записей:**
- Актуальное — действует.
- Заменённое — помечено «заменяет D-YYY»; описание сохранено кратко.
- Отменённое — помечено «отменено в D-XXX».

**Правило ссылок.** Этот документ — источник истины для нормативных решений. Downstream-документы ссылаются на `D-*`, а не пересказывают решения. При конфликте с любым другим документом приоритет у `DECISIONS.md` (кроме терминов — приоритет у `GLOSSARY.md`).

---

## 1. Технический фундамент

### D-A1. Java 25 + Spring Boot 4.x
- Java 25 несовместим со Spring Boot 3.x — используем 4.x.
- Достаточно **OpenJDK 25**; GraalVM не используется (D-GRAALVM-OPTIONAL).

### D-A2. Формулировка jpackage
- «Не требует отдельно установленной JVM» (JRE включён), а не «без JVM».

### D-A3. Промпты в workspace/prompts/
- Вынесены из resources в `workspace/prompts/<task>.md`.
- Правятся без пересборки. Создаются при первом запуске из шаблонов.

### D-A4. Docker не требуется
- Ни для одной функции.

### D-A5. Упаковка в три платформы
- `.deb`, `.dmg`, `.exe` — в отдельной фазе (см. D-PHASE-RESTRUCTURE).

### D-A6. Смена LLM-провайдера — одной настройкой
- `remembrancer.llm.provider: ollama | openai | anthropic`.
- Без перекомпиляции, без смены стартера Spring AI.
- Облачные провайдеры используются только для генерации текста; эмбеддинги всегда локальные (D-EMBEDDINGS-LOCAL-ONLY).
- **Статус (2026-12-01): переключатель не реализован.** В зависимостях нет стартеров
  openai/anthropic, `ChatModel` создаётся из `spring.ai.ollama.*`, поэтому значение
  `provider` кода не меняло — приложение молча продолжало работать на локальной модели
  (скрытый fallback вопреки D-FAIL-FAST). Теперь pre-flight отклоняет любой провайдер,
  кроме `ollama`, с понятным сообщением; облачные варианты остаются в плане.

### D-A7. Инженерные стандарты — docs/ENGINEERING.md
- Введён единый документ инженерных стандартов `ENGINEERING.md` (SSOT): чистая архитектура и направления зависимостей слоёв, идиомы Spring Boot, использование Lombok, работа с путями/нативными библиотеками, тестирование, гейты качества (ArchUnit), Definition of Done, каталог анти-паттернов.
- Раскладка пакетов остаётся за `ARCHITECTURE §20`; §20 дополнен `config/`, `i18n/` и `properties/`, уточнены `llm/` (LLM-клиент + `ChatClientConfig`) и `storage/` (репозитории + DataSource/пулы + инфраструктура доступа к данным).
- Правила обязательны для ручной разработки и для генерации агентом. Существующий код приводится в соответствие при касании; крупные структурные рефакторинги — отдельными шагами.
- Автоформатирование ограничено `src/**/*.java`; массовое форматирование ресурсов запрещено (риск повреждения содержимого, напр. `V1__init.sql`).

### D-A8. Phase 0 Hardening — приведение в соответствие ENGINEERING.md
- Устранены P0/P1/P2/P3 замечания ревью Phase 0: отладочный `System.err` в `Launcher`; утечки `ExecutorService` в `SplashScreen`/`DiagnosticScreen` (заменены на общие `ThreadPoolTaskExecutor`-бины `preFlightExecutor`/`chatExecutor`); диагностика `PoolHealthCheck` больше не роняет старт; тест `RemembrancerApplicationTests` изолирован (`remembrancer.workspace=build/test-workspace`) и содержит ассерты.
- Идиомы: `@Slf4j`/`@RequiredArgsConstructor` везде; стереотипы `@Service`/`@Repository`; `@Validated` + JSR-303 на `RemembrancerProperties`; единый источник `workspace` (`application.yml`); оркестрация старта через `ApplicationRunner` (`StartupInitializer`) и `@EventListener(ApplicationReadyEvent)` вместо `@PostConstruct`/`@Order`/`@DependsOn`.
- Структура: `SqliteDataSource` → `SqliteVecDataSource implements DataSource` (композиция вендорного `org.sqlite.SQLiteDataSource`, без наследования); `core/ChatClientConfig` → `llm/ChatClientConfig`; введён порт `ProcessingRepository` + реализация `JdbcProcessingRepository`; `HttpClient` вынесен в `config/HttpClientConfig`; разбор `/api/tags` — `web/OllamaTagsClient` (Jackson) вместо inline-`HttpClient`.
- **Устранён цикл пакетов `config ↔ storage`**, обнаруженный ArchUnit: пассивная `@ConfigurationProperties`-модель перенесена из `config/` в новый пакет `properties/` (лист, от которого зависят `config/`, `storage/`, `services/` без циклов). `config/` теперь содержит только `@Configuration`-классы.
- Гейт: `src/test/.../ArchitectureTest.java` (ArchUnit 1.4.1, работает на Java 25) — `ui∤storage`, `services∤ui`, отсутствие циклов срезов, запрет `Executors.*` и `System.out/err`. Включён в `./gradlew build`.
- **Отложено:** SPI-разбиение `StartupChecker` (6 проверок) — Phase 6; порты для остальных репозиториев — по мере появления; форматтер — опционально.

---

## 2. Хранение и схема

### D-ALL-IN-SQLITE. Все данные в SQLite
- Все структурированные и курируемые данные — в `remembrancer.db`.
- Файлами остаются только архивы (ZIP), промпты, generated, логи.
- Добавлены таблицы: `soul`, `user_profile`, `topics`, `knowledge`, `artifacts`, `calendar_events`, `pending_briefs`, `reflection_runs`, `soul_proposals`.
- Экспорт/импорт markdown — опциональные команды, не автоматическая синхронизация.
- **Заменяет:** D-B4 (две версии схемы), D-B6 (имя файла артефакта), D-B7 (путь L3-overview), D-B9 (файловые миграции), D-C4 (frontmatter для саммари), D-E12 (порядок миграции SQLite → файлы).
- **Адаптирует:** D-B8 (шаблоны категории `self` в БД), D-C1 (enum без директорий), D-F5 (инициализация в БД), D-F6 (душа в БД), D-NO-VERIFIED-AT (поле в БД), D-B10 (resolutions в БД), D-E4 (proposals в БД).
- **Seed-строки `soul` и `user_profile`** создаются Flyway-миграцией Phase 0 (`id=1`). Pre-flight (D-F6) только проверяет их наличие и восстанавливает дефолт, если строка удалена внешним вмешательством.

### D-B1. chat_memory без tool-calls
- Только реплики. Tool-calls и thinking живут в памяти активной сессии.
- При крахе контекст неполный — приемлемо.

### D-B2. Очистка chat_memory
- При `/end` (после архивации) и при `/new`.

### D-B3. Маппинг chat_memory ↔ session_id
- `conversationId = session_id` (`session-<hex>`).

### D-B5. session_id для L3
- Nullable; L3 создаётся без сессии.

### D-B10. resolutions в reflection_runs
- `reflection_runs.resolutions`: `{resolution_id, summary_a, summary_b, action, resolved_at}`.
- `action`: `accept_new` | `keep_old` | `deferred`.
- **Семантика обновления** — см. D-RESOLUTIONS-UPDATE.

### D-B11. messages.json без schema_version
- Версия — в `metadata.json`.

### D-FLYWAY-CHAT-MEMORY. Flyway для chat_memory
- **Все таблицы, включая `chat_memory`, создаются Flyway.**
- Spring AI — `initialize-schema=never`.
- Flyway также создаёт **seed-строки** `soul` и `user_profile` (`id=1`) — см. D-F6.

### D-CHAT-MEMORY-SCHEMA-LOCK. Фиксация схемы chat_memory
- **Причина:** схема `chat_memory` зависит от версии Spring AI. При её обновлении возможна несовместимость.
- **Правило:** точная версия Spring AI фиксируется в `gradle/libs.versions.toml`.
- **Проверка:** интеграционный тест — Flyway создаёт `chat_memory`, `JdbcChatMemoryRepository` успешно пишет и читает. Тест входит в pre-flight-сборку.
- **При обновлении Spring AI:** обязательная проверка миграций `chat_memory` до мёржа.

### D-VEC-EMBEDDINGS-ONE-TABLE. Одна таблица vec_embeddings
- Единая виртуальная таблица `vec0` для всех эмбеддингов: `scope`, `entity_id`, `model`, `updated_at`.
- `scope`: `summary` | `knowledge` | `artifact`.
- Раскладка колонок — см. D-VEC-SCOPE-METADATA.

### D-VEC-SCOPE-METADATA. scope/entity_id — metadata columns, model/updated_at — auxiliary
- **Причина:** в `vec0` auxiliary-колонки (`+`) **недопустимы в `WHERE`** KNN-запроса, поэтому фильтрация по `scope` внутри `MATCH ... AND k = ?` с прежней схемой падала.
- **Правило:** `scope TEXT` и `entity_id TEXT` объявляются как metadata columns без `+`; `+model TEXT` и `+updated_at TEXT` остаются auxiliary (по ним не фильтруем).
- **Ограничения metadata columns:** не более 16, без `NOT NULL`/`UNIQUE`. Логический ключ по-прежнему обеспечивается `DELETE`+`INSERT` (D-VEC-UNIQUE-LOGICAL-KEY).
- **Миграция:** `V2__vec_embeddings_scope_metadata.sql` — `CREATE ... _new` → `INSERT ... SELECT` → `DROP` → `CREATE` → копирование обратно (нет `ALTER`, D-VEC0-ALTER-DESTRUCTIVE). Векторы копируются, не пересчитываются.
- **Проверка:** `Vec0QuerySyntaxIT` (фильтр по `scope` в KNN, `k`, запрет auxiliary в `WHERE`, отсутствие `UNIQUE`).

### D-READ-POOL-JDBCTEMPLATE. Два JdbcTemplate: writer и read
- **Причина:** read-pool (`maximumPoolSize=4..8`) существовал, но все репозитории инжектили unqualified `JdbcTemplate` (`@Primary` = writer, `maximumPoolSize=1`), поэтому конкурентные чтения сериализовались с записями (D-CONCURRENCY не выполнялся).
- **Правило:** `storage/JdbcTemplateConfig` объявляет оба бина явно — `@Bean @Primary JdbcTemplate jdbcTemplate(@Qualifier("writerDataSource"))` и `@Bean("readJdbcTemplate") JdbcTemplate readJdbcTemplate(@Qualifier("readDataSource"))`. Оба обязательны: `@ConditionalOnMissingBean(JdbcOperations.class)` отключает авто-конфигурацию при появлении второго бина.
- **Выбор пула:** запись и любое чтение внутри транзакции/`ConcurrencyGuard` → writer; самостоятельное (вне транзакции) чтение → `readJdbcTemplate`.
- **Транзакции:** `JdbcTransactionManager` остаётся привязанным к `@Primary` (writer) — read-only транзакции не планируются.
- **Проверка:** `Vec0QuerySyntaxIT.twoJdbcTemplatesBoundToDifferentPools` (имена пулов `WriterPool`/`ReadPool`).

### D-VEC-UNIQUE-LOGICAL-KEY. Логический ключ vec_embeddings
- **Причина:** `vec0` не поддерживает `UNIQUE` и `ALTER`. Без явного правила возможны дубликаты при повторной индексации.
- **Правило:** логический ключ `(scope, entity_id)` — уникален. Перед `INSERT` выполняется `DELETE FROM vec_embeddings WHERE scope=? AND entity_id=?`.
- Операция — в той же транзакции, что и запись сущности.

### D-EMBEDDINGS-LOCAL-ONLY. Эмбеддинги только локальные
- **Причина:** фиксированная размерность `float[768]` в `vec_embeddings`; смена размерности ломает `vec0` и требует DROP/CREATE/re-embed (D-VEC0-ALTER-DESTRUCTIVE). Облачные эмбеддинги (`text-embedding-3-small`, 1536) несовместимы без миграции.
- **Правило:** модель эмбеддингов — всегда `nomic-embed-text` (768 измерений), независимо от `remembrancer.llm.provider`.
- **Заменяет:** подразумевавшуюся ранее возможность облачных эмбеддингов.
- **Следствие:** реестр моделей (`ARCHITECTURE §18`) не содержит облачных эмбеддингов.

### D-SQLITE-VEC-EXTENSION. sqlite-vec setup
- Загрузка через `enableLoadExtension(true)` + `load_extension("vec0")`.
- Native-библиотеки в `app/native/`.

### D-VEC0-ALTER-DESTRUCTIVE. vec0 не поддерживает ALTER
- Изменение схемы — только через `DROP`/`CREATE`/re-embed.
- Выполняется только при явной смене модели эмбеддингов в конфигурации.

### D-CONCURRENCY. Конкурентность SQLite
- Writer-pool: `maximumPoolSize=1`. Read-pool: 4–8.
- `journal_mode=WAL`, `busy_timeout=5000`, `synchronous=NORMAL`.
- Все записи проходят через `ConcurrencyGuard`.
- Retry-операции не блокируют UI, но сериализуют запись через writer-pool.
- **UI-блокировка** — см. D-REFLECTION-NON-BLOCKING-UI.

### D-REFLECTION-NON-BLOCKING-UI. Рефлексия не блокирует UI
- **Причина:** рефлексия может идти 10–20 минут. Полная блокировка UI через `OverlayBlocker` неприемлема для дневного ручного `/reflect`.
- **Правило:** `OverlayBlocker` применяется только при `processing.step ∈ {archive, summarize, persist}`.
- Операции `reflect-L1`, `reflect-L2`, `reflect-L3`, `reflect-user`, `reflect-soul`, `reflect-knowledge` отображаются в **статус-баре** с прогрессом; UI остаётся доступным.
- Во время рефлексии разрешены чтение и правки; запись в `summaries`/`knowledge`/`soul`/`user_profile` временно сериализуется через writer-pool.
- **Уточняет:** D-CONCURRENCY в части UI-блокировки.

### D-SESSION-WITHOUT-MESSAGES. Сессия без реплик
- Закрывается с `ended_at`, `end_reason`, `message_count=0`; архив не создаётся.

### D-SESSION-ACTIVE-NULLABLE. Активная сессия — nullable end_reason
- **Причина:** активная сессия имеет `ended_at IS NULL`; `end_reason NOT NULL` несовместим с этим состоянием.
- **Правило:** `sessions.end_reason` — nullable. `CHECK ((ended_at IS NULL) = (end_reason IS NULL))`.
- Активная сессия: `ended_at IS NULL` и `end_reason IS NULL`.
- Значения при завершении: `user_command` | `timeout` | `crash` | `shutdown`.
- **Инвариант:** см. `INVARIANTS.md §2`.

### D-COMMIT-HASH-NULLABLE. commit_hash может быть NULL
- **Причина:** проект может не находиться в git-репозитории.
- **Правило:** `knowledge.commit_hash` — nullable. Вне git — NULL.
- **Следствие:** `self_stale[]` пуст, не считается сбоем рефлексии. `KnowledgeInitializer` вне git создаёт знания без `commit_hash`.

### D-CALENDAR-VALIDATION. Валидация календарных событий
- **Причина:** бессмысленные комбинации (`repeat_until < start`) не должны попадать в БД.
- **Правило:** при создании/редактировании события — валидация: `repeat_until ≥ start`, если `repeat_until` задан. Нарушение → ERROR в UI, запись не создаётся.
- **Также:** при `end < start` (если задан) — ERROR.

---

## 3. Retrieval и LLM

### D-D1. getProfile как @Tool
- Добавлен в `RetrievalService`.

### D-D4. @Tool-наборы по задачам
- `dialog` — полный; `summarize`, `greeting-router`, `reflection-*`, `user-reflection`, `soul-reflection` — без `@Tool`.

### D-D5. searchMemory scope и ranking
- `searchMemory(query)`, `searchTopicMemory(topic, query)`.
- RRF — только для саммари (FTS5 + vector). Знания/артефакты — cosine.
- Merge: knowledge > summary > artifact.

### D-C6. Термин router
- Единственный «router» — `greeting-router`.

### D-DIALOG-NO-QUEUE. Диалог не ставится в очередь
- **Причина:** реплики диалога — интерактивная операция; отложенный повтор не имеет смысла без пользователя. Ранее в `ARCHITECTURE §23` упоминалось «операция в очередь» для сбоя LLM — противоречило `WF-1`.
- **Правило:** при сбое LLM во время диалога — ERROR в UI. Реплика пользователя сохраняется в `messages`, ответ не ставится в `pending_operations`.
- Тип `dialog` в `pending_operations` не вводится.
- **Заменяет:** формулировку `ARCHITECTURE §23` «LLM недоступна во время сессии → операция в очередь».

---

## 4. Workflows

### D-E1. Приветствие vs бриф
- Есть необработанный бриф (`deferred=0`) → показываем бриф.
- Иначе — приветствие.

### D-E3. superseded_by для on_clarification
- Хранить только актуальный вариант. Вытесненные удаляются при разрешении конфликта.

### D-E4. История души
- Не хранится. Только `version` и `applied_at` в `soul_proposals`.

### D-E5. Отложенные брифы
- Доступ через `/brief`; новая рефлексия добавляет новый бриф, не перезаписывает.

### D-E6/E14. Догоняющие напоминания
- При старте пересчитываются; пропущенные за 24 часа — одним сообщением.

### D-E7. L3 supersession
- Новый L3 — `UPDATE summaries` (одна запись на тему, `level='L3'`).
- Формат `l3_history` — см. D-L3-REVISION-HISTORY (не `old_id → new_id`).

### D-L3-REVISION-HISTORY. Ревизии L3 и формат l3_history
- **Причина:** при `UPDATE` `summary_id` не меняется, значит `old_id → new_id` бессмысленно. Нужна модель версионирования.
- **Правило:**
  - `summaries.revision INTEGER NOT NULL DEFAULT 1` — инкрементируется при каждом UPDATE L3 (и при правке через UI-редактор).
  - `summaries.content_hash TEXT` — хэш содержимого (SHA-256), для проверки изменений.
  - `reflection_runs.l3_history` хранит массив `{topic_id, revision, updated_at, content_hash}`.
- **Идемпотентность:** если `content_hash` не изменился — ревизия не инкрементируется, в `l3_history` запись не добавляется.
- **Заменяет:** формат `old_id → new_id` из предыдущей версии D-E7 и `D-L3-HISTORY-LOCATION` в части содержимого.

### D-L3-HISTORY-LOCATION. Расположение l3_history
- Массив внутри `reflection_runs`, не отдельная сущность.
- **Содержимое** — по D-L3-REVISION-HISTORY.

### D-E8. Attempts и backoff
- `attempts` с 1; backoff 1 мин → 5 → 15 → 1 час; `failed` после 4.

### D-E9. External: cwd, env, лимит
- cwd — параметр, дефолт `workspace/`. env — whitelist (`PATH`, `HOME`, `LANG`). stdout — 1 МБ с усечением.

### D-E11. WF-8 точка продолжения
- Идемпотентность: архив есть → пропустить архивацию; саммари есть → пропустить суммаризацию.

### D-C5. Термин «напоминание»
- Reminder — уведомление о событии календаря за N минут/часов/дней до начала.

### D-RESOLUTIONS-UPDATE. resolutions обновляется через UPDATE
- **Причина:** `reflection_runs` создаётся в WF-3, но решения по конфликтам приходят в WF-5. Отдельная таблица для `resolutions` не вводится (в MVP).
- **Правило:** WF-3 создаёт `reflection_runs` с `resolutions='[]'`. WF-5 добавляет решение через `ReflectionRunRepository.addResolution(run_id, resolution)`, что выполняет `UPDATE reflection_runs SET resolutions = ...`.
- **Расширяет:** D-B10.

---

## 5. Терминология и категории

### D-C1. Категории знаний
- Enum: `self`, `tool`, `repo`, `general`. Поле в таблице `knowledge`.

### D-C2. session-g7h8i9
- Заменён на `session-a1b2c3` / `session-d4e5f6`.

### D-C3. Термины в GLOSSARY
- Включены: `System One`, `Guardrails (input guardrails)`, `ConfidenceService`, `JudgeService`, `Whisper`, `Voices`, `STT`, `TTS`, `Push-to-talk`, `Result-marker`, `ImageMessage`, `SSRF`, `Promotion артефакта`, `Web Search`, `URL Fetch`, `Ralph loop`, `opencode`, `pi`, `Greeting-router`, `Reminder`.
- Не включать: `Jev`, `Laya`, `GraalJS`, `Mermaid`, `Batik`, `pandoc`.
- **Дополнение:** термины `FileAccessValidator`, `INVARIANTS`, `l3_history`, `revision` включены в GLOSSARY (см. текущую версию).

---

## 6. Приоритеты и фазы

### D-F1. REQUIREMENTS §5 перерабатывается
- Всё, что входит в DoD — Must или Should.

### D-F4. rebuildIndex разделён
- Phase 4: агрегаты UI + FTS5. Phase 5: плюс оглавление знаний.

### D-F5. Инициализация vs обновление категории self
- Первый старт: полная инициализация из шаблонов.
- Последующие: только проверка существования.
- Обновление — только через `/knowledge refresh self` или `reflect-knowledge`.

### D-F6. Душа init в pre-flight
- **Основной источник seed-строки** `soul` (`id=1`) — Flyway-миграция Phase 0 (см. D-ALL-IN-SQLITE, D-FLYWAY-CHAT-MEMORY). Аналогично для `user_profile`.
- Pre-flight **проверяет** наличие строки `soul` и **создаёт** её, только если строка отсутствует (например, удалена внешним вмешательством). Это — fallback-восстановление, не штатный путь.

### D-F7. Web Search — чисто Java
- `WebSearchService` + `@Tool webSearch`. MCP не используется.

### D-F8. L2 обязательна
- L1, L2, L3 в DoD.
- **L2 выделена в отдельную Phase 10** (не слита с Phase 7): cross-topic логика (группировка по тегам, эмбеддинг-фильтр, счётчики `cross_topic_pairs_checked`, `cross_topic_contradictions`) имеет собственный критерий завершения и не блокирует Phase 7 (L1, профиль, душа, knowledge-check).

### D-G1. Команды души
- `/soul apply <id>`, `/soul reject <id>`.
- **`/soul edit` не вводится** — см. D-SOUL-EDIT-COMMAND.

### D-SOUL-EDIT-COMMAND. Редактирование души — через `/edit soul`
- **Причина:** единая точка входа для всех сущностей (`/edit <entity> <id>`) лучше, чем отдельная команда для души.
- **Правило:** ручная правка души — `/edit soul` или кнопка «Редактировать» в `SoulView`. Открывается `MarkdownEditorDialog`, сохранение — через `EditService`.
- **Заменяет:** упоминание `/soul edit` в WF-15 и `D-G1`.

### D-G2. Рефлексия о пользователе
- `/reflect` — полный цикл; `/reflect user` — только reflect-user.

### D-G3. /logs
- Открывает `workspace/logs/external/` в системном менеджере.

### D-G4. Привязка команд к фазам
- `/pending`, `/retry`, `/cancel` — Phase 6.
- `/help` — Phase 0.
- `/brief` — Phase 7.

### D-G5. /reindex
- Phase 4: агрегаты UI + FTS5. Phase 5: плюс оглавление знаний.

---

## 7. Ralph loop артефакты

### D-H1. ralph/* — структура
- `ralph/PROMPT.md`, `STATE.md`, `BLOCKED.md`, `DECISIONS.md` (лог отклонений от плана).

### D-H2. Число шагов
- Только в `INDEX.md`. В PROMPT не хардкодить.

### D-H4. Обязательность шагов
- Колонка «Обязательность» в `INDEX.md`. Опциональные — если не блокируют; отложенные — не выполнять.

### D-H5. STATE.md формат
- `STATUS: pending | in_progress | done | blocked`.

### D-H6. Один шаг за итерацию
- Один успешный шаг = одна итерация. Переход — внутри той же итерации.

---

## 8. Fail-fast и обработка сбоев

### D-FAIL-FAST. Принцип проекта
- Функциональные сбои → ERROR + сообщение в UI. Fallback не используется.
- WARN — только для ресурсов (RAM, диск).

### D-NO-FALLBACK-REFLECTION. Рефлексия падает явно
- NLI или LLM недоступны → вся рефлексия падает.
- Бриф содержит `failed_reason`. Пользователь исправляет и запускает `/reflect` вручную.

### D-NLI-NOT-CRITICAL. NLI — условная проверка
- **Статус: заменено в D-NLI-CRITICAL-IF-REFLECTION.**
- Ранее: NLI не критична в pre-flight, проверяется только если сконфигурирована.
- Причина замены: рефлексия входит в MVP (D-F8), без NLI она падает. «Условность» создавала риск запуска без NLI с гарантированным падением ночью.

### D-NLI-CRITICAL-IF-REFLECTION. NLI критична при включённой рефлексии
- **Правило:**
  - Если `remembrancer.reflection.enabled=true` (default) — NLI критична в pre-flight, проверяется обязательно.
  - Если `remembrancer.reflection.enabled=false` — NLI не проверяется.
- **Критичные проверки pre-flight:** LLM, модели, workspace, SQLite, `sqlite-vec`, **NLI (при reflection.enabled=true)**.
- **Заменяет:** D-NLI-NOT-CRITICAL.

### D-NO-TMP. Убрать .jsonl.tmp
- Реплики — только в `messages` (SQLite), транзакционно.
- Crash: `sessions.ended_at IS NULL` → `end_reason=crash`, архивация, суммаризация.

### D-NO-VERIFIED-AT. Убрать verified_at
- Остаётся только `review_after` (поле в таблице `knowledge`).

### D-ERROR-NOT-WARN. Функциональные сбои → ERROR
- Ошибки чтения, `rebuildIndex`, инициализации БД, записи — ERROR + UI.
- WARN — только для ресурсов и устаревших знаний.

### D-HTTP-KNOWLEDGE-FAILURE-MODES. Три режима HTTP
- 404 → `needs_review=1`. 5xx/сеть → ERROR в лог, пометку не ставить.

---

## 9. Замены рискованных зависимостей

### D-MERMAID-REPLACED. Mermaid → PlantUML + JFreeChart
- Удалены: Mermaid, GraalJS, `mermaid.min.js`, Batik, DOM-полифил.
- PlantUML — диаграммы; JFreeChart — графики.
- Два режима сбоя: инфраструктурный → ERROR в UI; per-diagram → код-блок с пометкой.

### D-PLANTUML-ELK. ELK вместо Graphviz
- ELK встроен в `plantuml.jar` с V1.2024.6.
- Поддерживаемые типы: sequence, activity, gantt, mindmap.
- Class/component — с пометкой о возможных артефактах.
- **Spike:** проверить факт встроенности ELK в выбранной версии до Phase 17.

### D-GLINER-RETIRED. GLiNER2.5-Decide удалён из проекта
- **Отменяет:** `D-LAYA-REPLACED`, `D-GLINER-ONNX-SETUP`, `D-GLINER-FP16-EXTERNAL-DATA`, `D-GLINER-PROMPT-CONTRACT`, `D-GLINER-PARALLEL-GUARDRAILS` (все перечисленные решения утратили силу).
- **Причина.** Локальная классификационная ONNX-модель стоила 872 МБ артефакта (граф + внешние веса), ~2.7 ГБ RSS, требовала `onnxruntime` и DJL-токенизатор, обучалась на английском операционном тексте — при русскоязычном продукте (`remembrancer.locale=ru`), имела лимит 512 токенов с усечением с конца (молчаливая деградация) и обслуживала всего 3 из 10 decision-точек. Цена не оправдана.
- **Замена по точкам** (см. `D-DECISION-SCOPE`): greeting-router → эмбеддинги (Phase 4, `nomic-embed-text` уже в стеке, `topics.embedding` уже спроектирован); input guardrails → детерминированные правила + LLM-судья (`D-GUARDRAILS-IN-CHAIN`); confidence gating → LLM-судья.
- **Удалено:** пакет `decision/`, `config/Decision*`, `DecisionService`, `GuardrailService`, ресурсы `models/decision/`, Gradle-задача `downloadDecisionModel`, зависимость `ai.djl.huggingface:tokenizers`. `onnxruntime` **оставлен** — нужен NLI (Phase 7).
- **Инварианты I-44/I-45/I-46** (контракт промпта и логитов GLiNER) отменены.

### D-GUARDRAILS-IN-CHAIN. Input guardrails — Spring AI advisors внутри цепочки
- Два советника `ChatClient`: `RulesGuardAdvisor` (порядок `HIGHEST_PRECEDENCE + 100`; пустой ввод, `remembrancer.guardrails.max-length`, `remembrancer.guardrails.denylist`) и `LlmJudgeGuardAdvisor` (`HIGHEST_PRECEDENCE + 150`; LLM-судья `judgeInputChatClient`, отключается `remembrancer.judge.input-guard-enabled=false`).
- Оба **снаружи** `MessageChatMemoryAdvisor` (`HIGHEST_PRECEDENCE + 200`): отклонённая реплика не попадает в историю диалога и не уходит в модель.
- Реализованы **напрямую** как `CallAdvisor` + `StreamAdvisor`, а не через `BaseAdvisor`: `BaseAdvisor` не умеет прерывать цепочку, а исключение в стриме оборачивает в `IllegalStateException`.
- Отказ — `GuardrailDeniedException` (enum `Reason`: `RULE`, `JUDGE`) **без вызова** `chain.nextCall()`/`chain.nextStream()`. Синтетический ответ (как в `SafeGuardAdvisor`) не используется: он был бы сохранён как реплика ассистента.
- `ChatStreamCoordinator.onStreamError` распознаёт `GuardrailDeniedException`, показывает `guard.deny` и **не** персистит ответ.
- **Почему не параллельно с генерацией:** параллелизм существовал только чтобы скрыть 385 мс инференса GLiNER; с правилами и судьёй он давал бы гонки и сжигал бы токены на заведомо отклонённых запросах.
- **Confidence gating** — пост-обработка (`ConfidenceService.isLowConfidence(вопрос, ответ)` на `chatExecutor` против `remembrancer.confidence.threshold`): при низкой оценке показывается `confidence.low`, ответ **сохраняется**; сбой судьи логируется, ответ не теряется.
- Судья — отдельные бины `judgeInputChatClient` / `judgeAnswerChatClient` (`qwen2.5:7b-instruct`, температура 0.0), без advisors и без памяти, чтобы вызов судьи не проходил через собственные guardrails. Разделение на два клиента — `D-JUDGE-PER-TASK-CONTEXT`.

### D-DECISION-SCOPE. Распределение decision-точек
- **Spring AI advisors + правила:** input guardrails (`D-GUARDRAILS-IN-CHAIN`).
- **LLM-судья:** confidence gating (`D-GUARDRAILS-IN-CHAIN`).
- **Эмбеддинги (Phase 4):** greeting-router.
- **Spring AI встроенные:** gate tool calls, tool selection.
- **Основная LLM:** judge, RAG post-processor, model router.
- **Правила:** queue prioritization, reflection check.

### D-TOOL-SELECTION-SPRING-AI. Tool selection через Spring AI
- `ToolSearchToolCallingAdvisor`. Экономия токенов 34–64%.

### D-SSRF-SPRING-AI. SSRF → Spring AI MediaFetcher
- Самописный `SsrfFilter` удалён. Используется `MediaFetcher` с `SsrfSafeDnsResolver`.
- **Область применения:** только HTTP/URL. Для локальных путей — см. D-LOCAL-PATH-VALIDATOR.

### D-LOCAL-PATH-VALIDATOR. FileAccessValidator для локальных путей
- **Причина:** `MediaFetcher` (D-SSRF-SPRING-AI) предназначен для HTTP/SSRF, а не для проверки локальных файлов. В предыдущей версии он ошибочно применялся к path из result-marker.
- **Правило:**
  - `ResultMarkerParser`: если path — URL → `MediaFetcher`; если локальный файл → `FileAccessValidator`.
  - `FileAccessValidator` — общий компонент для `@Tool showImage` и result-marker.
  - Проверки: whitelist директорий (`workspace/`, `~/Downloads/`, `/tmp/`), whitelist расширений (`png`, `jpg`, `jpeg`, `gif`, `webp`, `svg`), лимит 10 МБ.
- **Заменяет:** применение `MediaFetcher` к локальным путям в `ARCHITECTURE §15`, `WF-16`, `GLOSSARY` (Result-marker).

### D-GRAALVM-OPTIONAL. GraalVM не используется
- Достаточно OpenJDK 25.

### D-MERMAID-REPLACED-ADDENDUM. Стек после замен
- **Добавлено:** PlantUML, JFreeChart (+ JFreeSVG для SVG).
- **Удалено:** GraalJS, `mermaid.min.js`, Batik, DOM-полифил, `laya-java`, Jev API, TAMEV, IntentGuard.
- **В Spring AI:** `ToolSearchToolCallingAdvisor`, `ToolCallingAdvisor`, `ToolExecutionEligibilityChecker`, `MediaFetcher`.

---

## 10. Результаты спайков

### D-UI-EDITOR. Редактор через UI
- `MarkdownEditorDialog` (RichTextFX + commonmark + WebView).
- Сохранение через `EditService` в одной транзакции.
- Пересчёт эмбеддинга для знаний/артефактов.
- **Область применения:** душа, профиль, знания, артефакты, **саммари (включая L3)** — см. D-EDIT-SERVICE-SUMMARY.
- Экспорт/импорт markdown — опционально.

### D-EDIT-SERVICE-SUMMARY. EditService покрывает саммари
- **Причина:** `FR-M-04` требует правку саммари через UI-редактор, но `EditService` ранее покрывал только душу, профиль, знания и артефакты. Противоречие.
- **Правило:** `EditService.save(Summary, id, content)`:
  - L1/L2: `UPDATE summaries.content` без изменения статуса.
  - L3: `UPDATE summaries.content`, `revision++`, `content_hash=sha256(content)`, запись в `l3_history`.
  - Пересчёт эмбеддинга — в той же транзакции.
- **Тестирование L3-ветки** отнесено к шагу `08-04` (правка L3 через UI-редактор): до появления L3 (`08-02`) ветку невозможно проверить end-to-end. В `05-09` реализуется полный контракт `EditService`, включая L3-ветку.
- **Расширяет:** D-UI-EDITOR.
- **Согласуется:** D-L3-REVISION-HISTORY.

### D-WHISPER-JPACKAGE. Whisper JNI в jpackage
- Native-библиотеки извлекаются из JAR при сборке, упаковываются в `app/native/`.
- Загрузка через `System.load()` (или `-Djna.library.path`).
- `whisper-jni` как `runtimeOnly`, не shaded.
- **Smoke-тест упакованного образа** (проверка загрузки Whisper native lib в jpackage-сборке) выполняется в **Phase 13 (`13-05`)**, не в Phase 18. Phase 18 завершается работающим Whisper в dev-режиме; Phase 13 упаковывает и верифицирует упакованный образ.
- **Следствие:** зависимость Phase 13 → Phase 18 — односторонняя; Phase 18 не «разблокирует» Phase 13.
- **Spike:** подтвердить работу на Java 25 (совместимость не гарантирована a priori).

### D-PHASE-RESTRUCTURE. Реструктуризация фаз
- Phase 10 разделена на: L2, Web Search + URL Fetch, Миграции, jpackage, UI-полировка.
- Крупные шаги разбиты (03-02, 05-04, 05-07, 07-03, 07-06, 07-08, 10-03, 10-04, 14-01, 16-01).
- Input guardrails перенесены в Phase 3 (из Phase 15).
- Порядок 04-04 и 04-06 изменён (vector index → search).
- Удалены: `02-01-frontmatter.md`, `01-06-retrieval-tools.md`.
- Итог: Phase 0–20, 108 шагов.

### D-VOICE-INDICATORS-ORDER. Порядок индикаторов голоса
- Слушаю → Распознаю → Думаю → Говорю.

### D-FULL-NL-MAPPING. Полный маппинг NL-команд
- Полная таблица «команда → @Tool» для всех команд из README.
- Phase 20 разбит на 4 группы.
- **Уточнение:** `FR-D-12` ссылается на Phase 20 (не Phase 16).

### D-SPIKE-EXTERNAL-DEPS. Spike внешних зависимостей в Phase 0
- **Причина:** несколько критичных для архитектуры зависимостей имеют неподтверждённую работоспособность в заявленном стеке. Ошибка обнаружения в поздних фазах дорого стоит.
- **Правило:** до начала Phase 1 выполнить короткие spike-проверки:
  - NLI (ONNX): **tokenizer (собственная реализация BertWordPiece)**, latency на CPU, RAM.
  - `sqlite-vec` в jpackage-сборке.
  - NLI ONNX: конвертация, tokenizer.
  - PlantUML ELK — факт встроенности.
  - JFreeChart SVG — через JFreeSVG.
  - Whisper JNI на Java 25.
  - `chat_memory` с фиксированной версией Spring AI.
- **При провале spike:** пересмотр соответствующей фазы **до** её начала.
- **Формализация:** шаг `00-08-spike-external-deps.md` в `INDEX.md`. Шаги `00-05`…`00-07` (concurrency, splash+LLM, чат-форма) выполняются до `00-08` и от spike не зависят.

---

## 10a. Аудит 05 (fixup, 2026-11-10)

### D-JUDGE-PER-TASK-CONTEXT. Судья — два клиента, контекст от задачи
- **Причина:** один клиент обслуживал входной guardrail (короткий запрос) и оценку уверенности (весь ответ ассистента) с общим `num_ctx`. При 16384 оба вызова жгли память; при уменьшении до 4096 длинный ответ молча обрезался и вердикт считался по неполному тексту.
- **Правило:** `judgeInputChatClient` (`remembrancer.judge.context-tokens`, 4096) и `judgeAnswerChatClient` (`remembrancer.judge.answer-context-tokens`, 8192). Модель и температура общие — секция `judge`; резерв контекста — параметр задачи, поэтому оба свойства живут в `judge`, а не в `confidence` (секция `confidence` задаёт продуктовый порог, а не параметры модели).
- **Запрет:** per-call `.options(...)` для локального переопределения. В Spring AI 2.0.1 `DefaultChatClient.options(...)` **перезаписывает** `defaultOptions` целиком, теряя `model` и `temperature` задачи (`DefaultChatClient:1011-1013`; `combineWith` применяется только в пути `prompt(Prompt)`).
- **Проверка:** `JudgeServiceTest`, `ChatClientConfigTest`.

### D-TOPIC-IDEMPOTENT-ASSIGN. Тема с совпадающим id переиспользуется
- **Причина:** `topic_id` — kebab-case имени, поэтому второе «Работа» давало constraint violation, а после добавления суффиксов — неотличимый дубль в дереве тем (`rabota`, `rabota-2` с одинаковым `display_name`).
- **Правило:** `TopicUiService.createAndAssign` — find-or-create внутри одной транзакции под writer-lock; при совпадении id привязывается существующая тема. Возвращается `TopicSummary` фактически привязанной темы, UI показывает её `displayName`, а не введённый текст.
- **Проверка:** `TopicUiServiceTest` (переиспользование, `insert` не вызывается).

### D-SHUTDOWN-TWO-PHASE-EVENTS. Завершение приложения — два события
- **Причина:** `ApplicationShutdownEvent` нёс `Runnable onComplete`, то есть факт-событие было командой с продолжением: координатор жизненного цикла знал про `Stage` и порядок выхода.
- **Правило:** `ApplicationShutdownEvent` — запрос; `ShutdownCompletedEvent` — факт (публикуется ровно один раз, гонка «нормальный путь vs watchdog» гасится `AtomicBoolean`). `MainWindow` слушает факт и делает `stage.hide()` + `Platform.exit()` в FX-потоке. Watchdog хранится в `AtomicReference` (пишется на FX, читается из планировщика).
- **Проверка:** `SessionLifecycleCoordinatorTest`.

---

## 10b. Архитектура как инвариант (fixup, 2026-11-10)

### D-LAYERS-AS-CODE. Матрица слоёв проверяется тестом, а не прозой
- **Причина:** `ENGINEERING §1` описывал восемь слоёв, `ArchitectureTest` проверял пять пар из шести правил, а фактические отклонения (`ui → llm`, `llm → storage`, `config → services`) не ловились вовсе. Прошлые аудиты опирались на утверждение «ui работает только с services» — оно было неверным.
- **Правило:** `ArchitectureTest.layersFollowDependencyMatrix` — одно правило `layeredArchitecture()` вместо шести точечных `noClasses()`. Шесть старых правил удалены: они стали подмножеством нового, а два источника истины — тот же дефект, что `A4` с `application.yml`.
- **Технические детали:** `consideringOnlyDependenciesInAnyPackage(BASE)` (иначе `consideringAllDependencies()` считает зависимостью обращение к `Object`); `ensureAllClassesAreContainedInArchitectureIgnoring(BASE)` — три класса композиционного корня лежат прямо в `kavalex.remembrancer`; канарейка `SyntheticUpperLayerUser` доказывает, что правило ловит нарушение, а не проходит слепо.
- **Процесс:** новое отклонение от целевой матрицы допустимо только как осознанное — строкой в `ENGINEERING §1` (§ «действующая матрица») и `D-*` здесь.
- **Проверка:** `ArchitectureTest` (8 тестов).

### D-UI-USES-LLM-API. `ui` использует публичный API `llm` напрямую
- **Причина:** `ui` нужен стриминг и имя модели. Порт в `services` невозможен: реализация порта в `llm` дала бы `llm → services`, а `services → llm` уже существует (`ConfidenceService → JudgeService`) — пакетный цикл и падение `noCyclesBetweenPackages`. Порт в `ui` запрещён (любой слой → `ui` запрещён). Shared-kernel пакет ради четырёх типов — «общая свалка», которая позже притянет остальное.
- **Правило:** `ui → llm` разрешён, при условии что публичный API `llm` свободен от вендорных типов. Условие закреплено тестом `uiDoesNotDependOnSpringAiOrReactor`: `ui` не видит ни `org.springframework.ai.*`, ни `reactor.*`.
- **Что это даёт:** `ChatStreamCoordinator` работает с `AssistantStreamer`, `AssistantStream`, `AssistantStreamListener` — обычными интерфейсами, а не с `ChatClient`/`Flux`/`Disposable`.
- **Проверка:** `ArchitectureTest.uiDoesNotDependOnSpringAiOrReactor`.

---

## 10c. Устойчивость UI и промптов (fixup, 2026-11-10)

### D-ABORT-KEEPS-PARTIAL. Частичный ответ сохраняется при любом исходе отмены
- **Причина:** при закрытии сессии `abortAndPersistPartial()` мог пройти между запуском
  стрима и присваиванием `activeStream`. Тогда abort видел `activeStream == null`,
  ссылка не появлялась, а `startStream` отменял поток — накопленный за эти миллисекунды
  текст не попадал ни в БД, ни в UI (FR-RP-03 нарушался в узком окне).
- **Правило:** отмена не выполняется внутри монитора. Ветка «abort пришёл раньше
  присваивания» сначала `cancel()`, затем читает `stream.accumulated()` и сохраняет
  непустой текст. Дубль исключён `claimPersist()` (CAS).
- **Проверка:** `ChatStreamCoordinatorTest.startStream_whenAbortedBeforeAssignment_*`.

### D-SHUTDOWN-IDEMPOTENT. Завершение приложения идемпотентно на входе
- **Причина:** второй `ApplicationShutdownEvent` (двойной `close request`, программный
  вызов) создавал второй watchdog; первый `ScheduledFuture` терялся при
  `shutdownWatchdog.set(...)` и не отменялся, а `endActiveSession` вызывался повторно.
- **Правило:** `AtomicBoolean shutdownStarted` + `compareAndSet` на входе. Флаг
  `shutdownCompleted` отвечает за другое — за однократность публикации
  `ShutdownCompletedEvent`.
- **Watchdog не отменяет суммаризацию, а бросает её:** незавершённая транзакция
  откатывается при закрытии соединения writer-пула. Теряется только итоговое саммари —
  реплики и частичный ответ уже сохранены; сессия закрывается как `crash` при
  следующем старте (FR-RP-05). Осознанный выбор в пользу «приложение закрылось».
- **Проверка:** `SessionLifecycleCoordinatorTest.onShutdown_secondEvent_isIgnored`.

### D-PROMPT-SINGLE-SOURCE. Один владелец каталога промптов
- **Причина:** `PromptLoader` держал зависимость на `PromptInitializer` мёртвым полем —
  только чтобы контейнер создал шаблоны раньше. Порядок это гарантировало, но
  зависимость была фиктивной: удаление «неиспользуемого» поля сломало бы инициализацию.
- **Правило:** путь к промпту спрашивается у владельца каталога —
  `PromptInitializer.promptPath(task)`. Метод же восстанавливает шаблон из classpath,
  если файл удалили в ходе сессии. Канонические тексты живут в
  `src/main/resources/prompts-templates/*.md`; Java-текст в аргументе `fallback` —
  последний рубеж (повреждённая сборка, каталог только для чтения).
- **Следствие:** `copyTemplates` сам создаёт каталог (`Files.createDirectories`) и не
  зависит от того, что `WorkspaceInitializer` успел его подготовить.
- **Проверка:** `PromptLoaderTest`.

---

## 10d. Фундамент плагинов (подготовка, 2026-12-02)

Раздел **не реализует** систему плагинов: он фиксирует архитектурные швы, чтобы
плагины стали развитием, а не переделкой. Ни один шаг `INDEX.md` от этих решений не
меняется, кроме ужесточений, перечисленных в `INDEX.md` для фаз 12–20.

### D-PLUGIN-POJO. Плагин — POJO, а не Spring-бин

- **Причина:** плагин из чужого JAR в общем `ApplicationContext` может переопределить
  любой бин ядра (включая writer-pool и репозитории), а `BeanDefinitionRegistryPostProcessor`
  ломает предсказуемость старта. Дочерний `ApplicationContext` тянет за собой всю
  инфраструктуру и не даёт контроля над зависимостями.
- **Правило:** плагин — обычный класс, обнаруживаемый `java.util.ServiceLoader`
  (запись в `META-INF/services/`), загружаемый отдельным `URLClassLoader`. Плагин
  возвращает **POJO-вклады** (`ToolContribution`, `CommandContribution`,
  `I18nContribution`, `UiExtension`). Spring-сторона — обычные `@Component`-реестры,
  которые эти вклады принимают.
- **Направление зависимостей:** `plugin → plugin-api → core`. Обратная зависимость и
  импорт внутренних пакетов (`services`, `storage`, `ui`, `llm`) из плагина запрещены —
  проверяется правилом ArchUnit на канарейке.
- **Следствие:** сбой плагина не может сломать контекст; ядро остаётся работоспособным
  при нуле плагинов.

### D-PLUGIN-API-LAYERS. Два уровня API

- **Причина:** если UI-контракты лежат в том же модуле, что и «чистые» контракты,
  плагин, которому нужен только инструмент, вынужден тащить зависимость на JavaFX.
- **Правило:** `plugin-api` — чистый Java без Spring и JavaFX: `Plugin`,
  `PluginDescriptor`, `ApiVersion`, `Permission`, `ToolContribution`,
  `CommandContribution`, `I18nContribution`. `plugin-api-ui` зависит от `plugin-api`
  и содержит только `UiExtension` и `UiSlot` (`MENU`, `SETTINGS_TAB`, `STATUS_ITEM`).
  `core` не зависит ни от реализации плагинов, ни от `plugin-api-ui`.
- **Следствие:** инструмент и команда плагина живут без JavaFX; UI-вклад подключается
  отдельно.

### D-PLUGIN-TOOLCALLBACK. Инструменты — через `ToolCallbackProvider`

- **Причина:** `ChatClientConfig` строит `dialogChatClient` с
  `.defaultTools(Object[])`; такой список фиксируется при сборке клиента, и
  добавленный позже инструмент не виден до пересоздания бина. При этом Spring AI
  вызывает `ToolCallbackProvider.getToolCallbacks()` **на каждый запрос**
  (`DefaultChatClientUtils`), то есть точка расширения уже есть.
- **Правило:** конфигурация передаёт в `defaultTools` один
  `ToolCallbackProvider`-адаптер над `ToolRegistry`. Адаптер на каждый вызов собирает
  **новый** `MethodToolCallbackProvider` из текущего набора включённых
  `ToolDescriptor`: `MethodToolCallbackProvider` фиксирует `toolObjects` в
  конструкторе, поэтому переиспользовать один экземпляр нельзя.
- **Следствие:** включение и выключение инструмента плагина действует со следующего
  запроса, без перезапуска и без пересборки `ChatClient`.

### D-PLUGIN-ACTIVATION. Активация в конце `StartupInitializer`

- **Причина:** тот же урок, что и в аудите фазы 06: до `ApplicationRunner` нет
  миграций Flyway, а `SmartLifecycle` стартует раньше. `@PostConstruct` даёт
  неопределённый порядок и мёртвое окно.
- **Правило:** плагины активируются в конце `StartupInitializer.run()` — после
  миграций, сидирования, `recoverInterruptedOperations()` и
  `recoverCrashedSession()`, но **до** `BackgroundJobsStarter.start()`.
  `@PreDestroy` вызывает `plugin.stop()` и закрывает classloader'ы.
- **Ошибка плагина:** ERROR и отключение плагина, приложение продолжает работу.
  `D-FAIL-FAST` остаётся правилом ядра, но не распространяется на сторонний код.

### D-PLUGIN-SECURITY. Плагин — отдельная категория доверия

- **Причина:** `NFR-S-03` и `I-28` запрещают произвольные команды и интерпретаторы.
  Формально подписанный плагин — это тоже произвольный код; без явной формулировки
  будущая система плагинов противоречила бы инварианту.
- **Правило:** подписанный плагин с явно выданными разрешениями (`Permission`) и
  согласием пользователя — **отдельная категория**. Он не снимает whitelist и не
  ослабляет защиту ядра. Недоверенный код по-прежнему выполняется только отдельным
  процессом по контракту result-marker фазы 15. Секреты плагинов (например, SMTP)
  не попадают в ZIP-бэкап.
- **Следствие:** `I-28` и `NFR-S-03` дополнены, а не переписаны.

### D-PLUGIN-COMMAND-REGISTRY. Команды и NL — один реестр

- **Причина:** сейчас команды захардкожены в `ChatCommandHandler`, а фаза 20 добавляет
  NL-аналоги. Если NL-путь получит свои `@Tool`-методы, логика разъедется, а плагин
  не сможет добавить команду, видимую и в `/help`, и в автодополнении.
- **Правило:** `CommandDefinition` (id, имена, описание, i18n-ключ) — единый источник
  метаданных для `/help`, автодополнения и NL-маппинга. Внедрение поэтапное:
  сначала метаданные (F3a), затем делегирование в `SlashCommandHandler` (F3b) с
  сохранением поведения существующих обработчиков.
- **Следствие:** «добавить команду» = зарегистрировать контрибуцию, а не править
  цепочку `if`.

### D-PLUGIN-I18N-CHAIN. Цепочка поставщиков строк

- **Причина:** `I18n` держит один `ResourceBundle`; строки плагина в него не попадут,
  а подмена базового бандла сломала бы ядро.
- **Правило:** базовый `ResourceBundle` остаётся первым звеном; строки плагинов
  подключаются отдельными бандлами с обязательным префиксом `plugin.<id>.`. Поведение
  `!key!` для отсутствующего ключа и локаль `MessageFormat` сохраняются
  (аудит 2026-11-20).
- **Следствие:** конфликт ключей между ядром и плагином исключён префиксом.

### D-PLUGIN-BACKUP-MANIFEST. Плагины видны бэкапу заранее

- **Причина:** сценарий «ZIP → новый компьютер» должен восстанавливать не только
  память, но и состав расширений. Если плагинов нет в манифесте, пользователь
  получит «копию системы» без половины функциональности.
- **Правило:** манифест бэкапа содержит `id` и версии плагинов; в манифесте
  допускаются только workspace-относительные пути. `schema_version` остаётся
  единственной версией core-схемы — версия плагина ею не является. Секреты плагинов
  в ZIP не включаются.
- **Статус:** описано, но **не реализовано**; резерв зафиксирован в
  `DATA_MODEL §2`, `§3.19`, `§10`.

---

## 10e. Переносимость профиля (2026-12-02)

Рабочая директория стала единицей переноса: один ZIP возвращает на новом компьютере то же
состояние. Реализовано в `WorkspaceLayout`, `WorkspaceManifest`, `BackupService`,
`RestoreService`, `RestoreApplier`, `UserSettingsService`, `PortabilityCommandHandler`.

### D-PORTABLE-WORKSPACE-UNIT. Единица переноса — рабочая директория, а не markdown-экспорт

- **Причина:** `/export` (`FR-EDIT-06`) обменивается отдельными сущностями и не сохраняет
  связи, архивы, настройки и очередь; «копия системы как на старом компьютере» из него не
  собирается. Второй механизм переноса не нужен, если профиль — это один каталог.
- **Правило:** всё состояние лежит в рабочей директории; перенос и резервное копирование
  работают с ней целиком.
- **Следствие:** `/export`/`/import` остаются обменом контентом и к переносу не относятся.

### D-PORTABLE-ROLES. Роли компонентов задаются декларативно

- **Причина:** набор каталогов был зашит в `WorkspaceInitializer` и ничего не говорил о том,
  что бэкапить, что сливать и что создавать; правка одного списка незаметно меняла три
  поведения.
- **Правило:** `WorkspaceLayout` — единственный источник: запись `(путь, роль, каталог)`,
  роль задаёт `includedInBackup()`, `restoreMode()` и `createdAtStartup()`.
  Неизвестный путь трактуется как `SECRET`.
- **Следствие:** новый каталог нельзя добавить, не решив все три вопроса сразу.

### D-PORTABLE-RELATIVE-PATHS. Пути в БД и манифесте только относительные

- **Причина:** абсолютный путь делает профиль непереносимым и открывает zip-slip при
  распаковке.
- **Правило:** `WorkspaceLayout.isPortablePath()` отвергает абсолютные пути, буквы дисков и
  `..`; `resolvePortable()` не выпускает результат за корень. Инвариант — I-48.
- **Следствие:** `sessions.archive_path` и компоненты манифеста валидируются одной функцией.

### D-PORTABLE-VACUUM-SNAPSHOT. Снимок БД — `VACUUM INTO`, не копия файла

- **Причина:** в режиме WAL копия `remembrancer.db` на живой базе ловит недописанные
  страницы; такой снимок может не открыться.
- **Правило:** `VACUUM INTO` на writer-соединении внутри `ConcurrencyGuard.withWriteLock`;
  целевой файл обязан не существовать. Инвариант — I-49.
- **Следствие:** снимок согласован, а writer-pool (`maximumPoolSize=1`) исключает гонку.

### D-PORTABLE-TWO-PHASE-RESTORE. Восстановление в две фазы

- **Причина:** заменить `remembrancer.db` под открытыми соединениями нельзя, а откладывать
  подготовку до следующего старта — значит потерять всё, что пользователь сделает после
  выбора архива.
- **Правило:** фаза A на работающем приложении (`RestoreService.prepare()`): проверка
  манифеста, контрольных сумм и открываемости БД с `vec0`, распаковка в `.restore/staged`,
  `plan.json`; сразу после успеха — штатное завершение. Команда запрещена при активной
  сессии и непустой очереди. Фаза B — при следующем старте в
  `WorkspaceInitializer.initialize()` до открытия соединений: текущая БД с `-wal`/`-shm`
  уезжает в `backups/workspace-backup-<timestamp>/`, затем применяются компоненты по ролям.
  Инвариант — I-50.
- **Следствие:** окно потери данных отсутствует, а неудачное применение видно в pre-flight
  (проверка `restore`).

### D-PORTABLE-MANIFEST-VERSIONS. В манифесте две версии схемы

- **Причина:** `schema_version` хранит только мажорную часть, поэтому «профиль новее
  приложения» по ней не отличить от «тот же мажор, другая минорная миграция».
- **Правило:** манифест содержит `schemaVersion` и `flywayVersion`; сравнение идёт по
  `flywayVersion`, при его отсутствии — по `schemaVersion`.
- **Следствие:** профиль из будущего отклоняется до распаковки.

### D-PORTABLE-USER-SETTINGS. Настройки пользователя — файл в рабочей директории

- **Причина:** конфигурация жила только в jar и переменных окружения, поэтому после переноса
  «копия системы» теряла настройки. `spring.config.import` не подходит: плейсхолдер
  разрешается до свойств текущего документа, а в тестах `REMEMBRANCER_WORKSPACE` не задан —
  все `@SpringBootTest` подхватили бы реальный файл `~/.remembrancer/config/remembrancer.yml`.
- **Правило:** `workspace/config/remembrancer.yml` читает и пишет `UserSettingsService`.
  Приоритет: переменная окружения → файл → значение по умолчанию. Ключ
  `remembrancer.workspace` в файле запрещён.
- **Следствие:** настройки переезжают с профилем, тесты изолированы, env остаётся высшим
  приоритетом.

---

## 10f. Плагины речи: STT/TTS как расширения (2026-12-03)

Фаза 18 перестала быть «встроенный Whisper + встроенный Voices» и стала первым реальным
потребителем системы плагинов: распознавание и синтез — движки за контрактом, а
региональные модели — данные. Раздел уточняет §10d, не отменяя его.

### D-PLUGIN-API-AS-PACKAGES. API плагинов — пакеты, а не Gradle-модули

- **Причина:** `NFR-P-08` фиксирует один Gradle-модуль; разделение на `plugin-api` и
  `plugin-api-ui` как модули ему противоречит и ломает сборку одним артефактом.
- **Правило:** контракты живут пакетами `kavalex.remembrancer.plugin.api` и
  `kavalex.remembrancer.plugin.api.ui` внутри единственного модуля. Плагин компилируется
  против артефакта приложения. Если понадобится тонкий артефакт для авторов плагинов,
  он публикуется из того же модуля (`maven-publish` с фильтром пакетов), а не выделением
  подпроекта.
- **Следствие:** `ARCHITECTURE §27` говорит «слои», а не «модули»; ArchUnit получает
  слои `PluginApi` и `PluginApiUi` в матрице зависимостей.

### D-PLUGIN-AUDIO-IN-CORE. Аудиоустройства — только в ядре

- **Причина:** если движок открывает микрофон и динамики сам, ядро теряет контроль над
  временем жизни устройства, а плагин получает доступ к вводу пользователя без спроса.
- **Правило:** движок речи — чистая функция «байты → байты» (`AudioClip` в PCM). Запись
  с микрофона, воспроизведение, ресемплинг, таймауты и отмена — `AudioService` в ядре
  (`javax.sound.sampled`, фаза 18-06). Контракт не содержит ни `TargetDataLine`, ни
  `SourceDataLine`, ни файловых путей.
- **Следствие:** I-51; движок тестируется на массиве байтов без звуковой карты.

### D-PLUGIN-NO-VENDOR-IN-API. В API нет вендорных типов

- **Причина:** если `ToolContribution` отдаёт Spring AI `@Tool`-метод, плагин обязан
  зависеть от версии Spring AI, а ядро не может сменить версию без пересборки плагинов.
  Протаскивание Spring-типов в публичный контракт — та же утечка, что и `@Tool`: любой
  вендор меняет контракт по своему графику.
- **Правило:** плагин описывает инструмент данными (`ToolContribution` с `name`,
  `description`, `inputSchema`, `invoke(Map)`) и не видит ни Spring, ни Spring AI.
  Адаптер в ядре превращает описание в `ToolCallback`; `@Tool`-аннотации принадлежат
  только ядру. Загрузчик плагина отдаёт классам плагина **только** JDK и `plugin.api` —
  ни Spring, ни Spring AI, ни JavaFX не видны.
- **Следствие:** I-52; тест-канарейка проверяет, что контрактные пакеты не импортируют
  `org.springframework*` и `javafx.*`.

### D-PLUGIN-DIALOG-TOOLS-ONLY. Инструменты плагинов — только в диалоговом клиенте

- **Причина:** `ChatClientConfig` собирает четыре клиента (диалог, вход и выход судьи,
  фоновые задачи). Инструмент, доступный судье, — это поверхность prompt injection:
  плагин смог бы влиять на оценку guardrails и на самопроверку.
- **Правило:** `PluginToolCallbackProvider` подключается только к диалоговому
  `ChatClient`. Судья и фоновые задачи видят фиксированный набор инструментов ядра.
- **Следствие:** расширение набора инструментов для судьи — отдельное решение, а не
  побочный эффект установки плагина.

### D-PLUGIN-BUILTIN-SOURCE. Встроенные движки регистрируются тем же SPI

- **Причина:** если Whisper и Voices подключены «напрямую», а плагины — через реестр,
  в коде появляются две ветки разрешения движка, и поведение «встроенный vs сторонний»
  расходится (настройки, ошибки, отмена, индикаторы).
- **Правило:** встроенные движки реализуют те же интерфейсы `SpeechToText`/`TextToSpeech`
  и регистрируются в `SpeechEngineRegistry` с `source = BUILTIN`. Разрешение движка —
  одно: выбранный в настройках, иначе встроенный по умолчанию, иначе ошибка с понятным
  текстом.
- **Следствие:** удаление или отключение плагина не ломает голосовой ввод, пока жив
  встроенный движок; тесты движков не зависят от наличия плагинов.

### D-PLUGIN-MODELS-AS-DATA. Региональные модели — данные, а не код

- **Причина:** пользователю нужны свои языковые модели, но установка модели не должна
  требовать сборки JAR и не должна попадать в профиль (гигабайты в ZIP).
- **Правило:** две категории расширения. Модель — файл в `models/stt/<engine>/` или
  `models/tts/<engine>/`, создаётся по требованию, роль `MODELS` (в бэкап не входит, при
  восстановлении не трогается, при старте не создаётся). Движок — JAR плагина, роль
  `PLUGIN` (входит в бэкап, при восстановлении `MERGE`, каталоги создаются при старте).
  Язык и модель выбираются в настройках `remembrancer.voice.*`; движок объявляет
  поддерживаемые языки и, для TTS, список голосов.
- **Следствие:** «своя региональная модель» решается настройкой, а не сборкой плагина;
  `/profile` показывает список ожидаемых моделей из манифеста.

### D-PLUGIN-RESTART-FOR-CODE. Перезапуск нужен для кода, не для включения

- **Причина:** `enable`/`disable` не требует нового загрузчика — классы уже загружены,
  меняется только состав реестра. Замена JAR требует нового `URLClassLoader`, а
  native-библиотеки (`System.load`) не выгружаются вообще, поэтому «горячая» замена кода
  невозможна без отдельного процесса.
- **Правило:** включение и выключение плагина применяется без перезапуска. Установка и
  обновление JAR — только со перезапуском: файл кладётся в `plugins/.pending/`, в
  `plugins` пишется `pending_update`, в UI показывается «требуется перезапуск», при
  старте `StartupInitializer` применяет обновление до активации плагинов. `plugins/.pending/`
  не переиспользует `.restore/`: тот применяется в `WorkspaceInitializer` до открытия
  соединений и имеет другой сценарий.
- **Следствие:** I-53, I-54; `{pluginId, generation}` в адресации вкладов и разрешение
  вкладов в момент вызова — единственное, что нужно заложить сейчас; выгрузка
  загрузчика остаётся аддитивным улучшением.

### D-PLUGIN-NO-NL-INSTALL. Установка плагинов недоступна через естественный язык

- **Причина:** установка исполняемого кода по фразе из чата — это путь для prompt
  injection: текст из веб-страницы или письма может подтолкнуть агента к `/plugins install`.
- **Правило:** `/plugins install|update|remove` вводятся только вручную и требуют явного
  подтверждения в диалоге согласия. NL-слой фазы 20 отображает на реестр команд, но эти
  команды помечены как недоступные для NL.
- **Следствие:** FR-PLG-06; реестр команд несёт флаг доступности из NL.

---

## 11. Редакционные правки (без новых D-*)

Следующие правки внесены по итогам ревизии документации. Они не меняют нормативных решений и не требуют новых `D-*`:

1. `REQUIREMENTS §1` — «MVP = Phase 0–16» → «Phase 0–20».
2. `FR-D-12` — «ROADMAP Phase 16» → «Phase 20».
3. `INDEX 05-07` — убрана ссылка на несуществующий `D-I-INT-4`.
4. `DATA_MODEL §5` — из списка промптов убраны `greeting-router` и `knowledge-check` (не LLM-задачи).
5. Унифицировано понятие «версия схемы БД»: таблица `schema_version`; имя `db_schema_version` не используется.
6. `FR-M-04` — добавлено «через `EditService`» (см. D-EDIT-SERVICE-SUMMARY).
7. `GLOSSARY §Soul` — в `status` добавлено `edited`.
8. В `ARCHITECTURE §1` добавлен `INVARIANTS.md` в карту документов.
9. Аудит фазы 03 (fixup, 2026-10-26, вне нумерации `NN-MM`): переносы по матрице `ENGINEERING §1` (`DecisionService` и value-объекты `core/`→`decision/`; `TopicRouter`→`services/`, т.к. зависит от `storage`), фасад `services.GuardrailService` (чтобы `ui` не видел `decision`), дефолты порогов greeting-router — единственное место в `RemembrancerProperties` (удалён дубль в yml), логирование Decision-слоя — `DEBUG`, усиление правил ArchUnit, удаление мёртвой заглушки 03-05. Новых `D-*` не требует: всё выводится из `ENGINEERING §1`, `§3.3`, `§8`, `§24`. Детали — `ralph/DECISIONS.md`, запись `fixup/03`.

---

## Отклонения от плана

### AOT Cache в build.gradle.kts (2026-10-07)
- **Что:** добавлены задачи `extractAppJar`, `createAotCache`, `buildAotCache` в `build.gradle.kts`.
- **Причина:** ускорение холодного старта приложения на JDK 24+ через Project Leyden AOT cache.
- **Не в плане:** `ARCHITECTURE §20` не описывает AOT Cache. Не блокирует, не меняет поведение приложения по умолчанию.
- **Использование:** `./gradlew buildAotCache` — опционально; production-сборка `bootJar` работает как обычно.

---

## 12. Связанные документы

- `CONCEPT.md` — общее видение, принципы.
- `INVARIANTS.md` — инварианты проекта, проверяемые при разработке и в CI.
- `REQUIREMENTS.md` — требования.
- `DATA_MODEL.md` — схема SQLite.
- `ARCHITECTURE.md` — слои, задачи, модели.
- `WORKFLOWS.md` — бизнес-процессы.
- `ROADMAP.md` — порядок реализации.
- `INDEX.md` — сводная таблица шагов.
- `GLOSSARY.md` — термины.
- `README.md` — установка, команды.