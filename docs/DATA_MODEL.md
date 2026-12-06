# DATA_MODEL.md — Remembrancer

## 1. Область применения

Форматы хранения данных: структура workspace, схема SQLite, форматы архивов, служебных файлов. **Источник истины** для репозиториев и парсеров.

**Хранение:** всё структурированное и курируемое — в SQLite (`remembrancer.db`). Файлами остаются только архивы (ZIP), промпты, сгенерированные медиа и логи (D-ALL-IN-SQLITE).

**Правило ссылок.** Downstream-документы (`ARCHITECTURE`, `WORKFLOWS`, `REQUIREMENTS`) ссылаются на `DATA_MODEL` по номеру раздела (`§3.2`) и имени поля (`table.field`), а не пересказывают схемы. При конфликте приоритет у этого документа.

**Инварианты схемы** — в `INVARIANTS.md §2` (E1-инварианты). Здесь фиксируются сами `CHECK`-констрейнты.

---

## 2. Структура workspace

```
workspace/
├── remembrancer.db                    # SQLite: все структурированные и курируемые данные
│
├── archives/                       # холодный бэкап диалогов (ZIP)
│   └── YYYY-MM-DD/
│       └── session-<id>.zip
│
├── prompts/                        # пользовательские промпты (<task>.md)
│
├── knowledge/                      # редактируемые шаблоны знаний
│
├── config/
│   └── remembrancer.yml            # пользовательские настройки профиля
│
├── backups/                        # резервные копии профиля и БД
│   ├── remembrancer-profile-<timestamp>.zip
│   └── workspace-backup-<timestamp>/
│
├── plugins/                        # JAR плагинов (роль PLUGIN, MERGE)
│   ├── data/                       # состояние плагинов (PLUGIN, MERGE)
│   ├── native/                     # извлечённые нативные библиотеки (DERIVED)
│   └── .pending/                   # стейджинг установки (DERIVED)
│
├── models/
│   ├── nli/                        # модель NLI
│   ├── stt/<engine>/               # региональные модели распознавания
│   └── tts/<engine>/               # региональные голоса
│
├── generated/                      # diagrams/, charts/, images/ (может очищаться)
│
├── scratch/                        # зона пользователя, приложение не пишет
│
└── logs/
    ├── app.log
    └── external/
        ├── YYYY-MM-DD-<tool>-<HHMMSS>.log
        └── audit.jsonl
```

**Принципы:**
- `remembrancer.db` — источник истины для всего структурированного и курируемого.
- `archives/` — иммутабельно, генерируется из `messages` при завершении сессии. Промежуточный `.jsonl.tmp` не используется (D-NO-TMP).
- `prompts/` — правятся без пересборки (D-A3).
- `config/remembrancer.yml` — пользовательские настройки профиля (YAML, атомарная запись через `.tmp`). Файл внутри рабочей директории, поэтому переезжает вместе с ней; `remembrancer.workspace` в нём запрещён.
- `backups/` — снимки профиля (`remembrancer-profile-*.zip`) и автоматические копии БД перед заменой при восстановлении (`workspace-backup-<timestamp>/`). Роль `DERIVED`: в резервную копию не входит, при восстановлении не трогается.
- `plugins/`, `plugins/data/` — JAR плагинов и их состояние. Роль `PLUGIN(true, MERGE, true)`: входят в профиль, при восстановлении **дополняются**, а не заменяются (плагины, поставленные после создания архива, остаются). Создаются при старте.
- `plugins/native/` — нативные библиотеки, извлечённые плагинами с `Permission.NATIVE_LIB`. Отдельный каталог, потому что роли задаются самым длинным префиксом без glob-шаблонов: `plugins/native/` → `DERIVED`, в профиль не входит, при восстановлении не трогается, создаётся при старте.
- `plugins/.pending/` — стейджинг установки и обновления (`<id>.jar`). `DERIVED`: не бэкапится, применяется при следующем старте в `StartupInitializer.run()` перед активацией плагинов (I-54).
- `generated/` — выход PlantUML (SVG), JFreeChart (SVG/PNG), изображений, кэш синтеза речи `generated/tts/`.
- `scratch/` — только пользователь; приложение не пишет.
- `logs/` — app.log + логи внешних инструментов.
- `models/nli/` — скачанная модель NLI. `models/stt/<engine>/`, `models/tts/<engine>/` — региональные модели и голоса, которые пользователь кладёт сам. Весь `models/` — роль `MODELS`: в профиль не входит, при восстановлении не трогается, **при старте не создаётся**; каталог появляется по требованию (скачивание NLI или явное указание модели движка).

**Не используются:** `.state/`, `topics/`, `calendar.json`, `file_schema_version`, `.state/migrations/`.

---

## 3. Схема SQLite

Файл: `workspace/remembrancer.db`. Драйвер: `org.sqlite.JDBC`. Расширение: `sqlite-vec` (загружается через `enableLoadExtension(true)` и `load_extension("vec0")`).

**Инициализация:** Flyway-миграции в `src/main/resources/db/migration/`. **Все таблицы, включая `chat_memory`, создаются Flyway** (D-FLYWAY-CHAT-MEMORY). Spring AI настраивается на `initialize-schema=never`.

**Конкурентность** (D-CONCURRENCY):
- Writer-pool: `maximumPoolSize=1`.
- Read-pool: `maximumPoolSize=4–8`.
- PRAGMA: `journal_mode=WAL`, `busy_timeout=5000`, `synchronous=NORMAL`, `foreign_keys=ON`.

### 3.1 messages

Реплики сессий.

| Колонка | Тип | Описание |
|---|---|---|
| id | INTEGER PRIMARY KEY AUTOINCREMENT | |
| session_id | TEXT NOT NULL | ID сессии |
| role | TEXT NOT NULL | `user` \| `assistant` |
| content | TEXT NOT NULL | Текст реплики |
| ts | TEXT NOT NULL | ISO-8601 UTC |

Индексы: `idx_messages_session_ts (session_id, ts)`, `idx_messages_role (role)`.

**CHECK:**
```sql
CHECK (role IN ('user','assistant'))
```

**Правило:** только `user.content` и `assistant.content`. Tool-calls, tool-responses, thinking не сохраняются (D-B1, I-15).

### 3.2 sessions

| Колонка | Тип | Описание |
|---|---|---|
| session_id | TEXT PRIMARY KEY | `session-<hex>` |
| started_at | TEXT NOT NULL | ISO-8601 |
| ended_at | TEXT | ISO-8601 или NULL (активная сессия) |
| topic_id | TEXT | FK `topics.topic_id` или NULL |
| model | TEXT NOT NULL | Модель диалога |
| message_count | INTEGER NOT NULL DEFAULT 0 | Число реплик |
| **end_reason** | **TEXT** | `user_command` \| `timeout` \| `crash` \| `shutdown` или **NULL** (активная) |
| archive_path | TEXT | Путь к ZIP |
| processed | INTEGER NOT NULL DEFAULT 0 | 0 \| 1 |

Индексы: `idx_sessions_started (started_at DESC)`, `idx_sessions_topic (topic_id)`.

**CHECK** (D-SESSION-ACTIVE-NULLABLE, I-1, I-2):
```sql
CHECK ((ended_at IS NULL) = (end_reason IS NULL))
CHECK (end_reason IS NULL OR end_reason IN ('user_command','timeout','crash','shutdown'))
CHECK (processed IN (0, 1))
```

**Правила:**
- **Активная сессия:** `ended_at IS NULL` и `end_reason IS NULL`.
- **Завершённая:** оба заполнены.
- Сессия без реплик (D-SESSION-WITHOUT-MESSAGES): закрывается с `ended_at`, `end_reason`, `message_count=0`; архив не создаётся.

### 3.3 summaries

Саммари L1/L2/L3.

| Колонка | Тип | Описание |
|---|---|---|
| summary_id | TEXT PRIMARY KEY | 8 hex |
| session_id | TEXT NULL | NULL для L3 |
| topic_id | TEXT | FK `topics.topic_id` или NULL |
| level | TEXT NOT NULL | `L1` \| `L2` \| `L3` |
| status | TEXT NOT NULL | `saved` \| `on_clarification` |
| **revision** | **INTEGER NOT NULL DEFAULT 1** | Номер ревизии (для L3) |
| **content_hash** | **TEXT** | SHA-256 содержимого (для L3) |
| created | TEXT NOT NULL | ISO-8601 |
| model | TEXT NOT NULL | Модель суммаризации |
| content | TEXT NOT NULL | Markdown |
| contradicts | TEXT | JSON-массив ID |
| supersedes | TEXT | JSON-массив ID |
| superseded_by | TEXT | ID или NULL |
| source_archives | TEXT | JSON-массив ID сессий |
| source_summaries | TEXT | JSON-массив ID |
| tags | TEXT | JSON-массив строк |

Индексы:
- `idx_summaries_topic (topic_id, level, created DESC)`
- `idx_summaries_status (status)`
- **`idx_summaries_one_l3_per_topic`** — частичный уникальный:
```sql
CREATE UNIQUE INDEX idx_summaries_one_l3_per_topic
  ON summaries(topic_id) WHERE level = 'L3' AND topic_id IS NOT NULL;
```

**CHECK** (D-L3-REVISION-HISTORY, I-6, I-12):
```sql
CHECK (level IN ('L1','L2','L3'))
CHECK (status IN ('saved','on_clarification'))
CHECK (revision >= 1)
CHECK (level != 'L3' OR session_id IS NULL)
```

**Правила:**
- **L3 — одна запись на тему**, обновляется через `UPDATE` (D-E7). При изменении содержимого — `revision++`, обновление `content_hash`, запись в `l3_history` (D-L3-REVISION-HISTORY).
- **L1/L2:** `revision = 1` всегда (не инкрементируется).
- **content_hash** вычисляется как SHA-256 от `content`; для L1/L2 может быть NULL.
- **Правка через UI-редактор** (`EditService`, D-EDIT-SERVICE-SUMMARY): для L1/L2 — без смены статуса; для L3 — полный цикл ревизии.
- Все новые саммари — `on_clarification`.

### 3.4 summaries_fts

FTS5-индекс по `summaries.content`.

```sql
CREATE VIRTUAL TABLE summaries_fts USING fts5(
  summary_id UNINDEXED,
  content,
  content='summaries',
  content_rowid='rowid'
);
```

Триггеры `summaries_ai`, `summaries_ad`, `summaries_au`.

**Инвариант:** количество строк в `summaries_fts` совпадает с `summaries` (I-18).

### 3.5 topics

Темы.

| Колонка | Тип | Описание |
|---|---|---|
| topic_id | TEXT PRIMARY KEY | kebab-case |
| display_name | TEXT NOT NULL | Отображаемое имя |
| description | TEXT | Описание для greeting-router |
| created | TEXT NOT NULL | ISO-8601 |
| status | TEXT NOT NULL | `active` \| `archived` |
| embedding | BLOB | Кэш эмбеддинга для greeting-router (или NULL) |

**CHECK:**
```sql
CHECK (status IN ('active','archived'))
```

### 3.6 knowledge

Курируемая база знаний.

| Колонка | Тип | Описание |
|---|---|---|
| knowledge_id | TEXT PRIMARY KEY | `kn-<hex>` |
| category | TEXT NOT NULL | `self` \| `tool` \| `repo` \| `general` |
| scope | TEXT NOT NULL | `global` \| `<topic_id>` |
| display_name | TEXT NOT NULL | |
| slug | TEXT NOT NULL | kebab-case, ≤ 50 символов |
| content | TEXT NOT NULL | Markdown |
| version | TEXT | Опционально |
| sources | TEXT | JSON-массив URL |
| updated | TEXT NOT NULL | ISO-8601 |
| review_after | TEXT | ISO-8601 или NULL (`null` — никогда) |
| **commit_hash** | **TEXT** | Только `self`, полный 40-символьный или **NULL** (вне git) |
| tags | TEXT | JSON-массив строк |
| needs_review | INTEGER NOT NULL DEFAULT 0 | 0 \| 1 |
| source | TEXT | `artifact:<id>` при promotion |

Индексы: `idx_knowledge_category (category)`, `idx_knowledge_scope (scope)`, `idx_knowledge_review_after (review_after)`.

**CHECK** (D-COMMIT-HASH-NULLABLE, I-8):
```sql
CHECK (category IN ('self','tool','repo','general'))
CHECK (needs_review IN (0, 1))
CHECK (commit_hash IS NULL OR category = 'self')
```

**Правила:**
- Поля `verified_at` нет (D-NO-VERIFIED-AT). Единственное поле проверки — `review_after`.
- `commit_hash` — только для `category='self'`; вне git — NULL (D-COMMIT-HASH-NULLABLE). NULL не считается сбоем; `self_stale[]` пуст.
- Редактирование через `EditService` (`review_after` не меняется); пересчёт эмбеддинга — в той же транзакции.

**Дефолты `review_after`:**
- `/knowledge add`: `now + 3 месяца`.
- `/knowledge verify <id>`: `now + 3 месяца`.
- `/knowledge postpone <id> <duration>`: `now + duration` (`1y`, `6m`, `3m`, `1m`, `1w`).

### 3.7 artifacts

Артефакты исследований.

| Колонка | Тип | Описание |
|---|---|---|
| artifact_id | TEXT PRIMARY KEY | `ar-<hex>` |
| topic_id | TEXT | FK `topics.topic_id` или NULL |
| type | TEXT NOT NULL | `note` \| `excerpt` \| `search_result` \| `draft` |
| title | TEXT NOT NULL | |
| content | TEXT NOT NULL | Markdown |
| source | TEXT | `user` \| `web_search` \| `dialog` |
| tags | TEXT | JSON-массив строк |
| created | TEXT NOT NULL | ISO-8601 |
| updated | TEXT NOT NULL | ISO-8601 |

Индекс: `idx_artifacts_topic (topic_id, created DESC)`.

**CHECK:**
```sql
CHECK (type IN ('note','excerpt','search_result','draft'))
CHECK (source IS NULL OR source IN ('user','web_search','dialog'))
```

### 3.8 soul

Душа секретаря. Одна строка.

| Колонка | Тип | Описание |
|---|---|---|
| id | INTEGER PRIMARY KEY | 1 |
| content | TEXT NOT NULL | Markdown: `## Характер`, `## Ценности`, `## Стиль` |
| version | INTEGER NOT NULL | Счётчик версий |
| updated | TEXT NOT NULL | ISO-8601 |

**CHECK** (I-3):
```sql
CHECK (id = 1)
CHECK (version >= 1)
```

**Правило:** меняется только с согласия пользователя (через `soul_proposals` или UI-редактор `/edit soul`). История версий не хранится (D-E4). Команда `/soul edit` не вводится (D-SOUL-EDIT-COMMAND).

### 3.9 user_profile

Профиль пользователя. Одна строка.

| Колонка | Тип | Описание |
|---|---|---|
| id | INTEGER PRIMARY KEY | 1 |
| content | TEXT NOT NULL | Markdown: `## Интересы`, `## Стиль общения`, `## Эмоциональный фон`, `## Открытые предпочтения` |
| updated | TEXT NOT NULL | ISO-8601 |

**CHECK** (I-3):
```sql
CHECK (id = 1)
```

### 3.10 soul_proposals

Предложения по душе.

| Колонка | Тип | Описание |
|---|---|---|
| proposal_id | TEXT PRIMARY KEY | `sp-<hex>` |
| run_id | TEXT | FK `reflection_runs.run_id` |
| section | TEXT NOT NULL | `character` \| `values` \| `style` |
| reason | TEXT NOT NULL | |
| current | TEXT NOT NULL | Текущий текст секции |
| proposed | TEXT NOT NULL | Предлагаемый текст |
| status | TEXT NOT NULL | `pending` \| `accepted` \| `rejected` \| `edited` |
| created_at | TEXT NOT NULL | ISO-8601 |
| applied_at | TEXT | ISO-8601 или NULL |

**CHECK:**
```sql
CHECK (section IN ('character','values','style'))
CHECK (status IN ('pending','accepted','rejected','edited'))
```

### 3.11 calendar_events

События календаря.

| Колонка | Тип | Описание |
|---|---|---|
| event_id | TEXT PRIMARY KEY | `ev-<hex>` |
| title | TEXT NOT NULL | |
| description | TEXT | |
| start | TEXT NOT NULL | ISO-8601 |
| end | TEXT | ISO-8601 или NULL |
| all_day | INTEGER NOT NULL | 0 \| 1 |
| reminder_minutes | INTEGER | Дефолт 15 |
| last_reminder_at | TEXT | ISO-8601 или NULL |
| repeat | TEXT | `daily` \| `weekly` \| `monthly` \| `yearly` или NULL |
| repeat_until | TEXT | ISO-8601 или NULL |
| topic_id | TEXT | FK `topics.topic_id` или NULL |
| created | TEXT NOT NULL | ISO-8601 |

Индекс: `idx_calendar_start (start)`.

**CHECK** (D-CALENDAR-VALIDATION, I-7):
```sql
CHECK (all_day IN (0, 1))
CHECK (repeat IS NULL OR repeat IN ('daily','weekly','monthly','yearly'))
CHECK (end IS NULL OR end >= start)
CHECK (repeat_until IS NULL OR repeat_until >= start)
```

**Правило:** нарушение `end >= start` или `repeat_until >= start` → ERROR в UI, запись не создаётся.

### 3.12 pending_briefs

Брифы.

| Колонка | Тип | Описание |
|---|---|---|
| brief_id | TEXT PRIMARY KEY | `br-<hex>` |
| created_at | TEXT NOT NULL | ISO-8601 |
| run_id | TEXT | FK `reflection_runs.run_id` |
| summaries_checked | INTEGER NOT NULL | |
| contradictions_found | INTEGER NOT NULL | |
| l3_generated | INTEGER NOT NULL | |
| soul_proposals_count | INTEGER NOT NULL | |
| deferred | INTEGER NOT NULL DEFAULT 0 | 0 \| 1 |
| deferred_at | TEXT | ISO-8601 или NULL |
| failed_reason | TEXT | Или NULL |
| contradictions | TEXT | JSON-массив (`summary_a`, `summary_b`, `topic_id`, `description`) |
| reviews | TEXT | JSON-массив (`knowledge_id`, `display_name`, `category`, `review_after`) |
| self_stale | TEXT | JSON-массив (`knowledge_id`, `commit_hash`, `current_hash`) |

**CHECK:**
```sql
CHECK (deferred IN (0, 1))
```

**Принцип:** `deferred=1` — новая рефлексия не перезаписывает бриф; новый добавляется в таблицу. `self_stale` попадает в каждый бриф, пока не обновлено.

### 3.13 reflection_runs

История рефлексий.

| Колонка | Тип | Описание |
|---|---|---|
| run_id | TEXT PRIMARY KEY | `run-<hex>` |
| started_at | TEXT NOT NULL | ISO-8601 |
| ended_at | TEXT | ISO-8601 или NULL |
| depth | TEXT | `L1` \| `L2` \| `L3` |
| topics_processed | TEXT | JSON-массив |
| summaries_checked | INTEGER | |
| contradictions_found | INTEGER | |
| cross_topic_pairs_checked | INTEGER | |
| cross_topic_contradictions | INTEGER | |
| l3_generated | INTEGER | |
| **l3_history** | **TEXT** | **JSON-массив `{topic_id, revision, updated_at, content_hash}`** (D-L3-REVISION-HISTORY, D-L3-HISTORY-LOCATION) |
| user_profile_updated | INTEGER | 0 \| 1 |
| soul_proposals_created | INTEGER | |
| knowledge_reviews_due | INTEGER | |
| knowledge_self_stale | INTEGER | |
| resolutions | TEXT | JSON-массив `{resolution_id, summary_a, summary_b, action, resolved_at}` |
| failed_reason | TEXT | Или NULL |
| status | TEXT | `completed` \| `partial` \| `failed` |

**CHECK:**
```sql
CHECK (depth IS NULL OR depth IN ('L1','L2','L3'))
CHECK (status IS NULL OR status IN ('completed','partial','failed'))
CHECK (user_profile_updated IS NULL OR user_profile_updated IN (0, 1))
```

**`action` в resolutions:** `accept_new` \| `keep_old` \| `deferred`.

**Правило обновления `resolutions`:** создаётся в WF-3 как `[]`; WF-5 добавляет решение через `UPDATE reflection_runs SET resolutions = ...` (D-RESOLUTIONS-UPDATE).

### 3.14 pending_operations

Очередь отложенных операций.

| Колонка | Тип | Описание |
|---|---|---|
| id | TEXT PRIMARY KEY | `op-<hex>` |
| type | TEXT NOT NULL | см. payload |
| session_id | TEXT | NULL если неприменимо |
| payload | TEXT | JSON-объект или NULL |
| created_at | TEXT NOT NULL | ISO-8601 |
| attempts | INTEGER NOT NULL DEFAULT 1 | С 1 |
| last_attempt | TEXT | ISO-8601 или NULL |
| last_error | TEXT | Текст ошибки |
| next_retry | TEXT | ISO-8601 или NULL |
| status | TEXT NOT NULL | `pending` \| `running` \| `failed` \| `cancelled` |

Индекс: `idx_pending_status_next (status, next_retry)`.

**CHECK** (D-E8, I-4):
```sql
CHECK (type IN ('summarize','reflect','l3','restore','reminder','regenerate'))
CHECK (attempts >= 1 AND attempts <= 4)
CHECK (status IN ('pending','running','failed','cancelled'))
```

**Payload по типу:**

| Тип | payload |
|---|---|
| `summarize` | `{session_id, topic_id?}` |
| `reflect` | `{run_id, stages[]}` |
| `l3` | `{topic_id, source_summaries[]}` |
| `restore` | `{session_id, from_step}` |
| `reminder` | `{event_id, title, start, minutes_until_start}` |
| `regenerate` | `{session_id, topic_id?}` |

**Правило (D-DIALOG-NO-QUEUE):** тип `dialog` **не используется**. Сбой LLM во время диалога не приводит к записи в `pending_operations`.

**Backoff:** 1 мин → 5 → 15 → 1 час; `failed` после 4 попыток (D-E8).

### 3.15 processing

Маркер активной обработки. Максимум одна строка.

| Колонка | Тип | Описание |
|---|---|---|
| id | INTEGER PRIMARY KEY | 1 |
| active | INTEGER NOT NULL | 0 \| 1 |
| session_id | TEXT | ID обрабатываемой сессии |
| step | TEXT NOT NULL | см. ниже |
| started_at | TEXT NOT NULL | ISO-8601 |
| pid | INTEGER | PID процесса |

**step:** `archive` \| `analyze` \| `summarize` \| `persist` \| `cleanup` \| `reflect-L1` \| `reflect-L2` \| `reflect-L3` \| `reflect-user` \| `reflect-soul` \| `reflect-knowledge`.

**CHECK** (I-3, I-9):
```sql
CHECK (id = 1)
CHECK (active IN (0, 1))
CHECK (step IN ('archive','analyze','summarize','persist','cleanup',
                'reflect-L1','reflect-L2','reflect-L3',
                'reflect-user','reflect-soul','reflect-knowledge'))
```

**Правило UI-блокировки** (D-REFLECTION-NON-BLOCKING-UI, I-23):
- `OverlayBlocker` активен **только** при `step ∈ {archive, summarize, persist}`.
- `step ∈ {reflect-L1, reflect-L2, reflect-L3, reflect-user, reflect-soul, reflect-knowledge}` — UI остаётся доступным; прогресс — в статус-баре.
- Retry-операции (`pending_operations`) не блокируют UI, но сериализуют запись через writer-pool.

### 3.16 chat_memory

Spring AI `JdbcChatMemoryRepository`. Схема создаётся Flyway (`initialize-schema=never`).

**Содержит:** только реплики (роли `user` и `assistant`). Tool-calls, tool-responses, thinking не сохраняются (D-B1, I-15).
**conversationId = session_id** (D-B3).
**Очистка:** при `/end` и `/new` (D-B2).

**Lock схемы** (D-CHAT-MEMORY-SCHEMA-LOCK): точная версия Spring AI фиксируется в `gradle/libs.versions.toml`. Интеграционный тест — Flyway создаёт `chat_memory`, `JdbcChatMemoryRepository` пишет и читает.

### 3.17 schema_version

| Колонка | Тип | Описание |
|---|---|---|
| version | INTEGER PRIMARY KEY | Номер версии |
| applied_at | TEXT NOT NULL | ISO-8601 |

**Правило:** **единственная версия схемы БД** (D-ALL-IN-SQLITE). Имя `db_schema_version` как таблица/поле **не используется**. `file_schema_version` не существует.

### 3.18 vec_embeddings

Единая виртуальная таблица (`vec0` из `sqlite-vec`) с metadata columns (D-VEC-EMBEDDINGS-ONE-TABLE, D-VEC-SCOPE-METADATA).

**Терминология `vec0`.** Колонки без префикса — *metadata columns*: по ним можно фильтровать **внутри** KNN-запроса (`=`/`!=`/`<`/`<=`/`>`/`>=`); ограничения — не более 16, без `NOT NULL` и `UNIQUE`. Колонки с префиксом `+` — *auxiliary columns*: только хранение, **в `WHERE` KNN-запроса недопустимы**. Поэтому `scope`/`entity_id` — metadata, а `model`/`updated_at` — auxiliary.

```sql
CREATE VIRTUAL TABLE vec_embeddings USING vec0(
  vector float[768] distance_metric=cosine,
  scope TEXT,
  entity_id TEXT,
  +model TEXT,
  +updated_at TEXT
);
```

- `scope`: `summary` | `knowledge` | `artifact`.
- `entity_id`: `summary_id` / `knowledge_id` / `artifact_id`.
- Модель: `nomic-embed-text` (**всегда локальная**, D-EMBEDDINGS-LOCAL-ONLY).
- Размерность: **768** (I-14).

**KNN-запрос** (`k` — рядом с `MATCH`, metadata — обычным предикатом):

```sql
SELECT entity_id, distance
FROM vec_embeddings
WHERE vector MATCH ? AND k = ? AND scope = ?
ORDER BY distance;
```

`vec_distance_cosine` возвращает **расстояние** `1 - cosine_similarity`, поэтому `score = 1 - distance` (приложение, `VectorSearchService`).

**Схема менялась** (Phase 4, `V2__vec_embeddings_scope_metadata.sql`): ранее `scope`/`entity_id` были auxiliary (`+`) и не могли фильтроваться в KNN. `vec0` не поддерживает `ALTER` (D-VEC0-ALTER-DESTRUCTIVE), поэтому миграция пересоздаёт таблицу с копированием векторов — без re-embed, окно нарушения I-16 отсутствует.

**Логический ключ** (D-VEC-UNIQUE-LOGICAL-KEY, I-13): `(scope, entity_id)` — уникален. `vec0` не поддерживает `UNIQUE`. Правило обеспечивается `EmbeddingRepository.upsert()`:
```sql
DELETE FROM vec_embeddings WHERE scope = ? AND entity_id = ?;
INSERT INTO vec_embeddings (vector, scope, entity_id, model, updated_at) VALUES (...);
```
Операция — в одной транзакции с записью сущности.

**Ограничение (D-VEC0-ALTER-DESTRUCTIVE):** `vec0` не поддерживает `ALTER`. Любое изменение схемы (размерность, метрика, набор metadata columns) — только через `DROP TABLE` / `CREATE VIRTUAL TABLE` / re-embed. Выполняется только при **явной смене модели эмбеддингов** в конфигурации.

**Правило:** все эмбеддинги в SQLite. Файловый кэш не используется.

### 3.19 plugins

Реестр установленных плагинов. Создаётся миграцией `V3__plugins.sql` (шаг 18-03); до фазы 18 таблицы нет.

| Колонка | Тип | Описание |
|---|---|---|
| id | TEXT PRIMARY KEY | Идентификатор плагина |
| version | TEXT NOT NULL | Версия плагина |
| api_version | TEXT NOT NULL | Версия `plugin-api`, под которую собран плагин |
| enabled | INTEGER NOT NULL | `0` / `1`; включён ли плагин |
| consent_at | TEXT | Момент согласия пользователя с разрешениями; `NULL` — согласия нет, плагин не включается |
| manifest_sha256 | TEXT NOT NULL | SHA-256 манифеста плагина |
| last_error | TEXT | Текст последнего сбоя `init()`/вызова; `NULL` — сбоев не было |
| settings_json | TEXT NOT NULL | Настройки плагина (JSON) |
| generation | INTEGER NOT NULL | Поколение загрузки; вклады адресуются парой `{id, generation}` (I-53) |
| hot_reloadable | INTEGER NOT NULL | `0` / `1`; `0` при `Permission.NATIVE_LIB` — нативные библиотеки не выгружаются (I-54) |
| pending_update | INTEGER NOT NULL | `0` / `1`; JAR лежит в `plugins/.pending/` и применится при следующем старте |

**Ограничения:** `CHECK (enabled IN (0, 1))`, `CHECK (hot_reloadable IN (0, 1))`, `CHECK (pending_update IN (0, 1))`.

**FK:** нет. Таблица **не ссылается на core-таблицы** и не является для них источником данных; ядро не зависит от наличия плагинов. Отсутствие JAR для записи с `enabled = 1` (например, после восстановления чужого профиля) переводит её в `enabled = 0` с записью в `last_error` — ядро стартует штатно.

**`settings_json` в профиль не экспортируется** (секреты плагинов, `D-PLUGIN-SECURITY`).

---

## 4. Архив сессии

**Путь:** `workspace/archives/YYYY-MM-DD/session-<id>.zip`.

**Генерируется из таблицы `messages`** по `session_id` при завершении сессии. `<date>` — по `started_at`. **Промежуточный `.jsonl.tmp` не используется** (D-NO-TMP).

**Состав ZIP:**

```
session-a1b2c3.zip
├── messages.json
└── metadata.json
```

### 4.1 messages.json

| Поле | Тип | Обязательно |
|---|---|---|
| session_id | string | да |
| messages | array | да |
| messages[].ts | ISO-8601 | да |
| messages[].role | string | да |
| messages[].content | string | да |

**Без `schema_version`** — версия из `metadata.json` (D-B11).

### 4.2 metadata.json

| Поле | Тип | Обязательно |
|---|---|---|
| schema_version | int | да |
| session_id | string | да |
| started_at | ISO-8601 | да |
| ended_at | ISO-8601 | да |
| topic_id | string \| null | да |
| model | string | да |
| message_count | int | да |
| end_reason | string | да |

---

## 5. Промпты

**Путь:** `workspace/prompts/<task>.md`.

При первом запуске создаются дефолтные промпты. Правятся пользователем без пересборки приложения (D-A3).

**Список LLM-задач:** `dialog`, `summarize`, `guard`, `confidence`, `reflection-l1`, `reflection-l2`, `l3-generation`, `user-reflection`, `soul-reflection`, `artifact-save`, `diagram`, `chart`.

**Не являются LLM-задачами** (промпты не создаются):
- `greeting-router` — без LLM: список активных тем (Phase 4 добавит авто-выбор по эмбеддингам).
- `knowledge-check` — детерминированная проверка без LLM.

---

## 6. Логи и аудит

### 6.1 app.log

**Путь:** `workspace/logs/app.log`. Ротация 10 МБ или по дате.

### 6.2 Логи внешних инструментов

**Путь:** `workspace/logs/external/YYYY-MM-DD-<tool>-<HHMMSS>.log`

Текстовый файл: заголовок (`Tool`, `Task`, `Cwd`, `Started`, `Timeout`, `ExitCode`) + stdout/stderr (усечено до 1 МБ).

### 6.3 Аудит

**Путь:** `workspace/logs/external/audit.jsonl` (JSON Lines)

| Поле | Тип |
|---|---|
| ts | ISO-8601 |
| tool | string |
| task | string |
| cwd | string |
| exit_code | int \| null |
| timeout_hit | bool |
| duration_ms | int |

---

## 7. Generated

**Пути:**
- `workspace/generated/diagrams/` — SVG (PlantUML).
- `workspace/generated/charts/` — SVG/PNG (JFreeChart).
- `workspace/generated/images/` — временные изображения.

Может очищаться приложением. Не участвует в идентификации сущностей.

---

## 8. Конфигурация

Настройки по умолчанию — в `application.yml` (внутри сборки). Пользовательские — в `workspace/config/remembrancer.yml`: файл лежит внутри рабочей директории, поэтому переезжает вместе с профилем.

| Namespace | Назначение |
|---|---|
| `remembrancer.workspace` | Корневая директория |
| `remembrancer.background` | Периоды фоновых задач: `session-timeout`, `resource-check`, `retry` (по умолчанию 60s/30s/30s) |
| `remembrancer.llm` | Провайдер LLM и параметры (эмбеддинги всегда локальные, D-EMBEDDINGS-LOCAL-ONLY) |
| `remembrancer.session` | Таймаут сессии |
| `remembrancer.reflection` | Расписание, ограничения, knowledge-check, `enabled` (влияет на критичность NLI, D-NLI-CRITICAL-IF-REFLECTION) |
| `remembrancer.knowledge` | Review intervals, self-check |
| `remembrancer.guardrails` | `max-length`, `denylist` входного фильтра |
| `remembrancer.judge` | Модель/температура LLM-судьи, `input-guard-enabled` |
| `remembrancer.confidence` | Порог пометки низкой уверенности |
| `remembrancer.calendar` | Напоминания, окно догоняющих |
| `remembrancer.pending` | Backoff, max attempts |
| `remembrancer.preflight` | Проверки при старте |
| `remembrancer.external-tools` | Whitelist, env, лимиты, result-marker |
| `remembrancer.websearch` | DuckDuckGo, rate limits |
| `remembrancer.url-fetch` | Лимиты, безопасный fetch через `MediaFetcher` |
| `remembrancer.diagram` | PlantUML: enabled, output |
| `remembrancer.charts` | JFreeChart: enabled, output |
| `remembrancer.images` | Whitelist директорий/расширений, лимит |
| `remembrancer.voice` | STT / TTS / push-to-talk |
| `remembrancer.tasks` | Модели и параметры по задачам |
| `spring.datasource.hikari` | Writer-pool: `maximumPoolSize=1`; read-pool: 4–8 |
| `spring.flyway` | `locations: classpath:db/migration` |
| `spring.ai.chat.memory.repository.jdbc.initialize-schema` | `never` |

**Правило pre-flight** (D-NLI-CRITICAL-IF-REFLECTION): при `remembrancer.reflection.enabled=true` (default) NLI — критичная проверка. При `false` — не проверяется.

**Приоритет значений** (D-PORTABLE-USER-SETTINGS): переменная окружения (`REMEMBRANCER_*`) → `workspace/config/remembrancer.yml` → значение по умолчанию из `application.yml`. `remembrancer.workspace` в пользовательском файле запрещён: он определяет, где этот файл лежит. Читает и пишет файл `UserSettingsService`; `spring.config.import` не используется, иначе тесты подхватывали бы реальный файл пользователя.

Полные примеры — в `ARCHITECTURE.md`.

---

## 8a. Профиль: резервные копии и перенос

**Единица переноса — вся рабочая директория.** `backups/remembrancer-profile-<timestamp>.zip` содержит один согласованный снимок профиля: БД, пользовательские файлы, настройки, архивы и `workspace-manifest.json` в корне архива.

| Компонент | Роль | В копию | При восстановлении |
|---|---|---|---|
| `remembrancer.db` | `CORE` | да | замена |
| `prompts/`, `knowledge/` | `USER_INPUT` | да | слияние без перезаписи |
| `config/remembrancer.yml` | `CONFIG` | да | замена |
| `archives/` | `ARCHIVE` | да (можно отключить `--no-archives`) | слияние без перезаписи |
| `generated/`, `logs/`, `backups/` | `DERIVED` | нет | не восстанавливается |
| `models/` | `MODELS` | нет | не восстанавливается |
| `scratch/` | `USER_ZONE` | нет | не восстанавливается |
| всё прочее | `SECRET` | нет | не восстанавливается |

Раскладка ролей — единственный источник истины (`WorkspaceLayout`): по ней же решается, что создаётся при старте.

**Манифест** `workspace-manifest.json`:

| Поле | Смысл |
|---|---|
| `format` | `remembrancer-profile/1` |
| `createdAt` | момент снимка (UTC) |
| `appVersion` | версия сборки |
| `schemaVersion` | `schema_version` — версия core-схемы |
| `flywayVersion` | последняя успешная миграция (`flyway_schema_history`) |
| `components[]` | `path`, `role`, `sha256`, `size` — workspace-относительные пути |
| `plugins[]` | `id`, `version`, `apiVersion`, `hotReloadable` — установленные плагины на момент снимка |
| `models[]` | `kind`, `engine`, `file` — ожидаемые модели речи (`stt`/`tts`), workspace-относительные пути |
| `flags` | `includesArchives`, `includesModels`, `includesScratch` |

`plugins[]` и `models[]` нужны после переноса: `/profile` сравнивает ожидаемое с фактическим и сообщает «не хватает модели X для движка Y» вместо молчаливого отказа распознавания. Модели в ZIP не попадают (`MODELS`), но их отсутствие обязано быть видно.

`schema_version` остаётся **единственной версией core-схемы**; `flywayVersion` нужен для диагностики «профиль новее приложения». Профиль новее текущей схемы отклоняется до распаковки.

**Снимок БД** — `VACUUM INTO` на writer-соединении под `ConcurrencyGuard.withWriteLock` (I-49), не копия файла: в режиме WAL копия на живой базе несогласована. Целевой файл обязан не существовать.

**Восстановление** — две фазы (I-50). Фаза A (`RestoreService`) проверяет архив, манифест, контрольные суммы и открываемость БД с `vec0`, распаковывает в `.restore/staged`, пишет `.restore/plan.json`; после успеха приложение завершается. Фаза B (`RestoreApplier`) выполняется при следующем старте из `WorkspaceInitializer.initialize()` до открытия соединений: текущая БД с `-wal`/`-shm` уезжает в `backups/workspace-backup-<timestamp>/`, затем применяются компоненты по ролям.

**Секреты** в ZIP не попадают: `plugins.settings_json` не экспортируется, неизвестные пути трактуются как `SECRET`.

---

## 9. Соглашения именования

Идентификаторы (`summary_id`, `session_id`, `operation_id`, `event_id`, `artifact_id`, `knowledge_id`, `proposal_id`, `run_id`, `brief_id`) и slug — в `GLOSSARY.md §6`. Инвариант форматов — `I-42`.

Здесь фиксируется только критичное:

- **Темы (`topic_id`):** `kebab-case`, латиница.
- **Slug знаний:** `kebab-case`, ≤ 50 символов; при коллизии — суффикс `-2`, `-3`.
- **Архивы:** `session-<id>.zip` в `archives/YYYY-MM-DD/`.
- **Промпты:** `<task>.md` в `workspace/prompts/`.
- **Диаграммы:** SVG в `workspace/generated/diagrams/`.
- **Графики:** SVG/PNG в `workspace/generated/charts/`.
- **Логи внешних инструментов:** `YYYY-MM-DD-<tool>-<HHMMSS>.log`.
- **Экспорт в markdown (опционально):** `<slug>.md`; имя — производное от slug, не участвует в идентификации.

---

## 10. Версионирование

**Единственная версия схемы БД** (D-ALL-IN-SQLITE): таблица **`schema_version`**. Flyway в `src/main/resources/db/migration/`.

**Не используются как имена:** `db_schema_version`, `file_schema_version`.

**Перед миграцией** — бэкап `workspace/remembrancer.db` в `workspace-backup-<timestamp>/`.

**Миграция `vec_embeddings`** (D-VEC0-ALTER-DESTRUCTIVE): `DROP TABLE` → `CREATE VIRTUAL TABLE` → re-embed. Выполняется **только при явной смене модели эмбеддингов** в конфигурации. Поскольку модель эмбеддингов всегда локальная и фиксированная (`nomic-embed-text`, 768), миграция требуется только при её явной смене.

**Миграция `chat_memory`** (D-CHAT-MEMORY-SCHEMA-LOCK): при обновлении версии Spring AI — обязательная проверка схемы `chat_memory` до мёржа; интеграционный тест входит в сборку.

**Плагины и версия схемы.** Манифест бэкапа включает `id`, версию, `apiVersion` и `hotReloadable` каждого установленного плагина (`plugins[]`, §3.19). В манифесте допускаются только workspace-относительные пути; абсолютные пути и выход за пределы workspace запрещены (I-48). `schema_version` остаётся **единственной версией core-схемы**: версия плагина не является версией схемы БД. Секреты плагинов не включаются в ZIP — `plugins.settings_json` в бэкап не экспортируется.

**Миграция `V3__plugins.sql`** создаёт таблицу `plugins` (§3.19). Плагины не меняют схему: у плагина нет миграций, его состояние живёт в `plugins/data/<id>/` и в `settings_json`. Это правило — причина, по которой плагин можно отключить без риска для БД.

---

## 11. Сводная таблица `CHECK`-констрейнтов

Все E1-инварианты из `INVARIANTS.md §2`:

| Таблица | CHECK | Инвариант |
|---|---|---|
| `messages` | `role IN ('user','assistant')` | I-15 |
| `sessions` | `(ended_at IS NULL) = (end_reason IS NULL)` | I-1 |
| `sessions` | `end_reason IS NULL OR end_reason IN (...)` | I-2 |
| `sessions` | `processed IN (0, 1)` | I-5 |
| `summaries` | `level IN ('L1','L2','L3')` | I-5 |
| `summaries` | `status IN ('saved','on_clarification')` | I-5 |
| `summaries` | `revision >= 1` | I-6 |
| `summaries` | `level != 'L3' OR session_id IS NULL` | I-12 |
| `summaries` | partial unique on `(topic_id) WHERE level='L3'` | I-11 |
| `topics` | `status IN ('active','archived')` | I-5 |
| `knowledge` | `category IN ('self','tool','repo','general')` | I-5 |
| `knowledge` | `commit_hash IS NULL OR category = 'self'` | I-8 |
| `knowledge` | `needs_review IN (0, 1)` | I-5 |
| `artifacts` | `type IN (...)`, `source IN (...)` | I-5 |
| `soul` | `id = 1`, `version >= 1` | I-3 |
| `user_profile` | `id = 1` | I-3 |
| `soul_proposals` | `section IN (...)`, `status IN (...)` | I-5 |
| `calendar_events` | `all_day IN (0,1)`, `repeat IN (...)`, `end >= start`, `repeat_until >= start` | I-5, I-7 |
| `pending_briefs` | `deferred IN (0, 1)` | I-5 |
| `reflection_runs` | `depth IN (...)`, `status IN (...)`, `user_profile_updated IN (0,1)` | I-5 |
| `pending_operations` | `type IN (...)`, `attempts ∈ [1,4]`, `status IN (...)` | I-4, I-5 |
| `processing` | `id = 1`, `active IN (0,1)`, `step IN (...)` | I-3, I-5, I-9 |

**Application-level инварианты** (E2): I-13 (unique logical key `vec_embeddings`), I-14 (размерность), I-16, I-17 (наличие эмбеддингов), I-19 (приоритет retrieval), I-25, I-26 (backoff), I-27 (идемпотентность WF-8), I-42 (форматы ID).

---

## 12. Связанные документы

- `CONCEPT.md` — общее видение, принципы.
- `INVARIANTS.md` — инварианты проекта (I-*).
- `DECISIONS.md` — принятые решения (D-*).
- `REQUIREMENTS.md` — требования (FR/NFR).
- `ARCHITECTURE.md` — слои, задачи, модели.
- `WORKFLOWS.md` — бизнес-процессы (WF-*).
- `ROADMAP.md` — порядок реализации.
- `INDEX.md` — сводная таблица шагов.
- `GLOSSARY.md` — термины, идентификаторы, slug.