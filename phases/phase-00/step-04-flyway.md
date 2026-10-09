# 00-04. Flyway: все таблицы, включая chat_memory

## Мета

| Поле | Значение |
|---|---|
| Шаг | `00-04` |
| Фаза | Phase 0 — Скелет и spike внешних зависимостей |
| Сложность | средняя |
| Обязательность | обязательный |
| Зависит от | `00-01` (Gradle), `00-02` (Spring Boot + JavaFX), `00-03` (SQLite + sqlite-vec) |
| Разблокирует | `00-05` (конкурентность), `00-06` (pre-flight), `00-07` (чат-форма), все Phase 1+ |

## Цель

Подключить Flyway и создать единым набором миграций **все таблицы схемы** (кроме тех, что появятся в последующих фазах — они добавляются своими шагами). После шага при старте приложения Flyway применяет миграции, в `remembrancer.db` появляются таблицы, Spring AI отключает автоматическую инициализацию `chat_memory` (`initialize-schema=never`), а таблица `schema_version` отражает текущую версию схемы.

## Ссылки

**Требования:** FR-V-01 (единственная версия схемы — таблица `schema_version`; имя `db_schema_version` как таблицы/поля не используется), FR-V-02 (проверка при старте), FR-V-03 (при расхождении — Flyway-миграция), FR-V-04 (бэкап `remembrancer.db` перед миграцией — шаг `12-01`), NFR-P-03 (хранение — SQLite).

**Решения:** D-FLYWAY-CHAT-MEMORY (все таблицы, включая `chat_memory`, создаются Flyway; Spring AI — `initialize-schema=never`), D-CHAT-MEMORY-SCHEMA-LOCK (версия Spring AI фиксируется в Version Catalog; интеграционный тест на `chat_memory` — шаг `12-01`), D-ALL-IN-SQLITE (всё структурированное и курируемое — в SQLite), D-EMBEDDINGS-LOCAL-ONLY (размерность `vec_embeddings` — 768), D-VEC0-ALTER-DESTRUCTIVE (`vec0` не поддерживает ALTER — важно при создании `vec_embeddings`), D-VEC-UNIQUE-LOGICAL-KEY (логический ключ `(scope, entity_id)` — обеспечивается приложением, не схемой), D-CONCURRENCY (writer-pool/read-pool — шаг `00-05`).

**Инварианты:** I-1, I-2 (`sessions.end_reason` nullable + `CHECK`), I-3 (single-row таблицы `soul`, `user_profile`, `processing`), I-4 (`attempts ∈ [1, 4]`), I-5 (enum-значения `CHECK`), I-6 (`summaries.revision ≥ 1`), I-7 (`calendar_events` валидация), I-8 (`commit_hash` только для `self`), I-9 (`processing` — одна строка), I-10 (PK непустые), I-11 (одна L3 на тему — частичный уникальный индекс), I-12 (`L3 ⇒ session_id IS NULL`), I-18 (`summaries_fts` синхронизирован триггерами), I-20 (FK-целостность через `PRAGMA foreign_keys=ON`).

**Разделы:** `DATA_MODEL.md §3` (полная схема SQLite), `DATA_MODEL.md §3.4` (FTS5 + триггеры), `DATA_MODEL.md §3.18` (`vec_embeddings`), `DATA_MODEL.md §10` (версионирование), `DATA_MODEL.md §11` (сводная таблица `CHECK`-констрейнтов), `ARCHITECTURE.md §7` (Хранилище).

**Вне области:** writer-pool/read-pool и `ConcurrencyGuard` (шаг `00-05`), splash screen и pre-flight с проверкой версии схемы (шаг `00-06`), Flyway-миграции с изменениями после Phase 0 (Phase 12 — миграции, бэкап перед миграцией, dry-run, откат), миграция `vec_embeddings` при смене модели эмбеддингов (Phase 12), интеграционный тест на `chat_memory` (шаг `12-01`).

---

## Содержание

### 1. Зависимости

В `gradle/libs.versions.toml` должны быть объявлены:

- `flyway-core` — Flyway.
- `flyway-database-sqlite` — плагин Flyway для SQLite (нужен отдельно с Flyway 10+).

В `build.gradle.kts`:

```kotlin
implementation(libs.flyway.core)
implementation(libs.flyway.database.sqlite)
```

Версия Spring AI **зафиксирована** в Version Catalog (D-CHAT-MEMORY-SCHEMA-LOCK) — на этом шаге проверяется, что Flyway создаёт совместимую с ней схему `chat_memory`.

### 2. Расположение миграций

`src/main/resources/db/migration/`.

Имена файлов в формате Flyway:

- `V1__init.sql` — первичная инициализация: все таблицы Phase 0, кроме тех, что появятся позже.
- `V2__add_X.sql` — последующие миграции (Phase 1+).

**Правило:** файлы только нумеруются версией; суффикс — краткое описание через `__`. Стиль имени — snake_case, латиница.

**На этом шаге** создаётся **один файл `V1__init.sql`**. Он содержит все таблицы, которые определены в `DATA_MODEL §3` (кроме `vec_embeddings` — она создаётся отдельной миграцией, см. §6).

### 3. Что входит в `V1__init.sql`

Полный список таблиц из `DATA_MODEL §3`:

| Таблица | Раздел | Примечание |
|---|---|---|
| `messages` | §3.1 | Только `user.content` / `assistant.content` |
| `sessions` | §3.2 | `end_reason` nullable + `CHECK` (I-1, I-2) |
| `summaries` | §3.3 | `revision`, `content_hash`, частичный уникальный индекс (I-6, I-11, I-12) |
| `summaries_fts` | §3.4 | FTS5 + триггеры |
| `topics` | §3.5 | `status IN ('active','archived')` |
| `knowledge` | §3.6 | `commit_hash` nullable + `CHECK` (I-8) |
| `artifacts` | §3.7 | `type`, `source` |
| `soul` | §3.8 | single-row (I-3), `version ≥ 1` |
| `user_profile` | §3.9 | single-row (I-3) |
| `soul_proposals` | §3.10 | `section`, `status` (в том числе `edited`) |
| `calendar_events` | §3.11 | Валидация `end ≥ start`, `repeat_until ≥ start` (I-7) |
| `pending_briefs` | §3.12 | `deferred IN (0, 1)` |
| `reflection_runs` | §3.13 | `depth`, `status`, `resolutions`, `l3_history` (JSON) |
| `pending_operations` | §3.14 | `attempts ∈ [1, 4]` (I-4), типы без `dialog` |
| `processing` | §3.15 | single-row (I-3), `active IN (0, 1)` (I-9), `step` enum |
| `chat_memory` | §3.16 | Схема — под фиксированную версию Spring AI (D-CHAT-MEMORY-SCHEMA-LOCK) |
| `schema_version` | §3.17 | Историю ведёт Flyway; таблица `schema_version` — «наша» точка чтения |

**Таблица `vec_embeddings` (§3.18) — отдельно.** Причина: виртуальная таблица `vec0` требует **загруженного расширения** `sqlite-vec` до её создания. Flyway-миграция выполняется в соединении с уже загруженным `vec0` (см. §6).

**Правило:** `V1__init.sql` — единственная миграция, которая создаёт **все** базовые таблицы. Это упрощает Phase 0 и соответствует D-FLYWAY-CHAT-MEMORY.

### 4. Ключевые `CHECK`-констрейнты

Полная сводка — `DATA_MODEL §11`. Ниже — обязательные на этом шаге:

**`sessions`:**
```sql
CHECK ((ended_at IS NULL) = (end_reason IS NULL))
CHECK (end_reason IS NULL OR end_reason IN ('user_command','timeout','crash','shutdown'))
CHECK (processed IN (0, 1))
```

**`summaries`:**
```sql
CHECK (level IN ('L1','L2','L3'))
CHECK (status IN ('saved','on_clarification'))
CHECK (revision >= 1)
CHECK (level != 'L3' OR session_id IS NULL)
```

Плюс — **частичный уникальный индекс** (I-11):
```sql
CREATE UNIQUE INDEX idx_summaries_one_l3_per_topic
  ON summaries(topic_id)
  WHERE level = 'L3' AND topic_id IS NOT NULL;
```

**`topics`:**
```sql
CHECK (status IN ('active','archived'))
```

**`knowledge`:**
```sql
CHECK (category IN ('self','tool','repo','general'))
CHECK (needs_review IN (0, 1))
CHECK (commit_hash IS NULL OR category = 'self')
```

**`artifacts`:**
```sql
CHECK (type IN ('note','excerpt','search_result','draft'))
CHECK (source IS NULL OR source IN ('user','web_search','dialog'))
```

**`soul`:**
```sql
CHECK (id = 1)
CHECK (version >= 1)
```

**`user_profile`:**
```sql
CHECK (id = 1)
```

**`soul_proposals`:**
```sql
CHECK (section IN ('character','values','style'))
CHECK (status IN ('pending','accepted','rejected','edited'))
```

**`calendar_events`:**
```sql
CHECK (all_day IN (0, 1))
CHECK (repeat IS NULL OR repeat IN ('daily','weekly','monthly','yearly'))
CHECK (end IS NULL OR end >= start)
CHECK (repeat_until IS NULL OR repeat_until >= start)
```

**`pending_briefs`:**
```sql
CHECK (deferred IN (0, 1))
```

**`reflection_runs`:**
```sql
CHECK (depth IS NULL OR depth IN ('L1','L2','L3'))
CHECK (status IS NULL OR status IN ('completed','partial','failed'))
CHECK (user_profile_updated IS NULL OR user_profile_updated IN (0, 1))
```

**`pending_operations`:**
```sql
CHECK (type IN ('summarize','reflect','l3','restore','reminder','regenerate'))
CHECK (attempts >= 1 AND attempts <= 4)
CHECK (status IN ('pending','running','failed','cancelled'))
```

**`processing`:**
```sql
CHECK (id = 1)
CHECK (active IN (0, 1))
CHECK (step IN ('archive','analyze','summarize','persist','cleanup',
                'reflect-L1','reflect-L2','reflect-L3',
                'reflect-user','reflect-soul','reflect-knowledge'))
```

### 5. FTS5 и триггеры

**`summaries_fts`** — виртуальная таблица FTS5 с `content='summaries'` (external content). Триггеры `summaries_ai`, `summaries_ad`, `summaries_au` — обязательны (I-18).

```sql
CREATE VIRTUAL TABLE summaries_fts USING fts5(
  summary_id UNINDEXED,
  content,
  content='summaries',
  content_rowid='rowid'
);

CREATE TRIGGER summaries_ai AFTER INSERT ON summaries BEGIN
  INSERT INTO summaries_fts(rowid, summary_id, content)
  VALUES (new.rowid, new.summary_id, new.content);
END;

CREATE TRIGGER summaries_ad AFTER DELETE ON summaries BEGIN
  INSERT INTO summaries_fts(summaries_fts, rowid, summary_id, content)
  VALUES ('delete', old.rowid, old.summary_id, old.content);
END;

CREATE TRIGGER summaries_au AFTER UPDATE ON summaries BEGIN
  INSERT INTO summaries_fts(summaries_fts, rowid, summary_id, content)
  VALUES ('delete', old.rowid, old.summary_id, old.content);
  INSERT INTO summaries_fts(rowid, summary_id, content)
  VALUES (new.rowid, new.summary_id, new.content);
END;
```

**Проверка I-18:** после серии INSERT/UPDATE/DELETE количество строк в `summaries_fts` совпадает с `summaries`. Полноценный тест — шаг `12-01` (интеграционный).

### 6. `vec_embeddings` — отдельная миграция

**Причина:** `vec0` — виртуальная таблица из расширения `sqlite-vec`. Она может быть создана **только** после `load_extension('vec0')` в соединении. Flyway выполняется в соединении, которое должно быть подготовлено: `enableLoadExtension(true)` + `load_extension('vec0')` до старта Flyway.

**Реализация:**

Два варианта:

**A. Все миграции идут после загрузки extension.** `SqliteDataSource` (из `00-03`) отдаёт соединения с уже загруженным `vec0`. Flyway использует это же соединение. Тогда `vec_embeddings` может быть в `V1__init.sql`.

**B. `vec_embeddings` — отдельная миграция `V2__vec_embeddings.sql`.** Если по какой-то причине extension не загружается автоматически (например, другой datasource для Flyway).

**Решение:** вариант A. Поскольку `00-03` уже загружает `vec0` в каждое соединение через `VecExtensionLoader`, Flyway получает готовое соединение. Поэтому **`vec_embeddings` включена в `V1__init.sql`** — это упрощает схему.

```sql
CREATE VIRTUAL TABLE vec_embeddings USING vec0(
  vector float[768] distance_metric=cosine,
  +scope TEXT NOT NULL,
  +entity_id TEXT NOT NULL,
  +model TEXT NOT NULL,
  +updated_at TEXT NOT NULL
);
```

**Напоминание (D-VEC0-ALTER-DESTRUCTIVE):** любое изменение схемы `vec_embeddings` (размерность, метрика, набор metadata columns) — только через `DROP` / `CREATE VIRTUAL TABLE` / re-embed. Выполняется только при явной смене модели эмбеддингов (Phase 12).

**Логический ключ** (D-VEC-UNIQUE-LOGICAL-KEY): `(scope, entity_id)` — уникален. `vec0` не поддерживает `UNIQUE`, поэтому правило обеспечивается приложением: перед `INSERT` — `DELETE` по `(scope, entity_id)`. Схема этого не отражает.

### 7. `chat_memory` — схема Spring AI

**Проблема:** `chat_memory` создаётся Flyway, но её схема зависит от версии Spring AI `JdbcChatMemoryRepository`. Spring AI настраивается на `initialize-schema=never`, чтобы не создавать таблицу повторно.

**Что делать:**

1. **Зафиксировать версию Spring AI** в `libs.versions.toml` (D-CHAT-MEMORY-SCHEMA-LOCK).
2. **Взять точную DDL** из документации/исходников Spring AI для выбранной версии.
3. **Скопировать DDL в `V1__init.sql`.**
4. **Проверить интеграционным тестом** (шаг `12-01`): `JdbcChatMemoryRepository` пишет и читает; только роли `user`/`assistant` (I-15).

**На этом шаге:** DDL берётся по документации на момент старта. Точную схему **проверить** в spike `00-08`. Если Spring AI публикует миграцию сама — адаптировать её как `V1__init.sql`.

**Возможные расхождения:** некоторые версии Spring AI используют `conversation_id`, `message_index`, `content`, `type` — точный набор колонок и типов см. в release notes выбранной версии.

### 8. `schema_version`

Таблица `schema_version` — это «наша» точка чтения версии схемы (FR-V-01). Flyway ведёт свою историю в `flyway_schema_history` (стандартное имя). Возможны варианты:

**A. Отдельная таблица `schema_version`** (как в `DATA_MODEL §3.17`), обновляемая триггером/приложением.

**B. Использовать `flyway_schema_history` как источник истины**, а `schema_version` — представление/алиас.

**Решение:** вариант A. Создать `schema_version` в `V1__init.sql` и обновлять её при применении миграций (например, через `afterMigrate` callback Flyway или через Spring-бин).

```sql
CREATE TABLE schema_version (
  version INTEGER PRIMARY KEY,
  applied_at TEXT NOT NULL
);
```

**Обновление:** при старте после `Flyway.migrate()` приложение вставляет/обновляет строку с текущей версией. Альтернатива — `FlywayCallback` (`afterMigrate`), который пишет в `schema_version`.

**Правило:** имя `db_schema_version` как таблицы/поля **не используется** (FR-V-01). Только `schema_version`.

### 9. Конфигурация Flyway

**Источник настроек:** `application.yml` (создаётся в `00-06`). На этом шаге настройки могут быть переданы через `@ConfigurationProperties` или через `application.properties` (временный).

Минимум:

```yaml
spring:
  flyway:
    locations: classpath:db/migration
    baseline-on-migrate: false
    validate-on-migrate: true
  ai:
    chat:
      memory:
        repository:
          jdbc:
            initialize-schema: never
```

**Ключевые правила:**

- `locations: classpath:db/migration` — фиксировано.
- `initialize-schema: never` — Spring AI не трогает схему `chat_memory` (D-FLYWAY-CHAT-MEMORY).
- `baseline-on-migrate: false` — Flyway **не** создаёт baseline; первый запуск создаёт схему с нуля.
- `validate-on-migrate: true` — Flyway проверяет целостность миграций.

**Программный вызов:** альтернатива автоконфигурации — программный вызов `Flyway.configure().dataSource(dataSource).load().migrate()`. Для случая, когда нужно контролировать порядок относительно `load_extension`, предпочтителен программный вызов: сначала подготовить `DataSource` с загруженным расширением, потом запустить Flyway.

**Решение:** программный вызов из `FlywayRunner` (`@Component`), потому что `SqliteDataSource` (из `00-03`) не является стандартным HikariCP и авто-конфигурация Flyway может его не подхватить.

### 10. `FlywayRunner` — программный запуск

**Расположение:** `src/main/java/com/example/remembrancer/storage/FlywayRunner.java`.

**Ответственности:**

1. `@Component`, `@Order(Ordered.HIGHEST_PRECEDENCE + 100)` — после `WorkspaceInitializer`, после `VecExtensionLoader`.
2. Вызвать `Flyway.configure().dataSource(dataSource).locations("classpath:db/migration").load().migrate()`.
3. После успеха — обновить `schema_version` (INSERT/UPDATE).
4. При ошибке миграции — ERROR + прерывание старта.

**Проверка:**

- `Flyway.info().applied()` — список применённых миграций.
- Сравнение с `schema_version` — предупреждение, если расхождение.

**На шаге `00-04`** — только базовая проверка: миграции применились, `schema_version` заполнена.

### 11. Диагностический лог

После успешной миграции печатать:

```
Flyway: <N> migrations applied
Schema version: <V>
Tables: messages, sessions, summaries, ...
```

Это упрощает отладку `00-05` (пулы), `00-06` (pre-flight), `00-08` (spike).

### 12. Проверка в dev-режиме

```bash
./gradlew run
```

Ожидаемый результат:

- Flyway применяет `V1__init.sql`.
- В `~/.remembrancer/remembrancer.db` появляются таблицы.
- `schema_version` содержит одну строку.
- Приложение запускает `MainWindow`.
- При закрытии окна процесс завершается.

**Проверка вручную:**

```bash
sqlite3 ~/.remembrancer/remembrancer.db ".tables"
sqlite3 ~/.remembrancer/remembrancer.db "SELECT * FROM schema_version;"
sqlite3 ~/.remembrancer/remembrancer.db "SELECT vec_version();"
```

Все три команды должны отработать; `vec_version()` — вернуть валидную версию.

### 13. Обработка ошибок

| Ситуация | Действие |
|---|---|
| Ошибка миграции Flyway | ERROR, прерывание старта |
| `chat_memory` несовместима со Spring AI | ERROR, прерывание старта; инструкция обновить версию Spring AI |
| `vec0` не загружен до Flyway | ERROR, прерывание старта (проверка в `VecExtensionLoader`) |
| Ошибка обновления `schema_version` | ERROR, прерывание старта |
| Диск заполнен | ERROR, прерывание старта |

**Fail-fast** (D-FAIL-FAST): на этом шаге — без отложенной обработки. Полноценный pre-flight с бэкапом перед миграцией — шаг `00-06` и Phase 12.

---

## Критерий завершения

1. `./gradlew run` открывает `MainWindow`.
2. В `~/.remembrancer/remembrancer.db` присутствуют все таблицы из `DATA_MODEL §3`, кроме тех, что появятся в последующих фазах.
3. `schema_version` содержит одну строку с текущей версией.
4. `vec_version()` возвращает валидную версию.
5. `PRAGMA foreign_keys` = `ON` (или проверяется программно — в `00-05`).
6. `summaries_fts` создан; триггеры `summaries_ai`, `summaries_ad`, `summaries_au` активны (I-18).
7. Частичный уникальный индекс `idx_summaries_one_l3_per_topic` присутствует (I-11).
8. Все `CHECK`-констрейнты из §4 активны (I-1 … I-9).
9. `chat_memory` создан; схема совместима с зафиксированной версией Spring AI (проверка — шаг `12-01`).
10. При закрытии окна процесс завершается.

---

## Что НЕ делается

- **Не создаются** writer-pool/read-pool через HikariCP — шаг `00-05`.
- **Не создаётся** `ConcurrencyGuard` — шаг `00-05`.
- **Не настраивается** `PRAGMA foreign_keys=ON` в `connection-init-sql` — шаг `00-05` (здесь — только если программный вызов Flyway его устанавливает).
- **Не создаётся** splash screen и pre-flight с проверкой версии схемы — шаг `00-06`.
- **Не создаётся** интеграционный тест на `chat_memory` — шаг `12-01`.
- **Не создаётся** логика бэкапа перед миграцией — Phase 12 (`WF-10`).
- **Не пишется** код, использующий таблицы (репозитории, сервисы) — Phase 1+.
- **Не создаются** таблицы, специфичные для последующих фаз (все уже перечислены; новых таблиц в Phase 1–20 не появляется).
- **Не настраивается** `jpackage` — Phase 13.

---

## Примечания и риски

**Риск 1. Схема `chat_memory` под версию Spring AI.** D-CHAT-MEMORY-SCHEMA-LOCK требует фиксации версии Spring AI. Если версия обновится — схема может расходиться. **Правило:** обновление Spring AI — только через явную правку `V1__init.sql` (или новой миграции) и проверку интеграционным тестом (шаг `12-01`). Автоматическое обновление зависимостей запрещено.

**Риск 2. Flyway и SQLite.** Flyway 10+ требует `flyway-database-sqlite`. Если используется Flyway 9 или ниже — SQLite поддерживается из коробки. Проверить зависимости на момент старта.

**Риск 3. FTS5 и external content.** Синтаксис `content='summaries'` + триггеры — стандартный паттерн. Альтернатива — `contentless` таблица; не подходит для поиска. Проверить, что выбранная сборка SQLite (Xerial) поддерживает FTS5.

**Риск 4. `vec0` и Flyway.** `vec0` — виртуальная таблица; её создание возможно только с загруженным расширением. `SqliteDataSource` (из `00-03`) обеспечивает загрузку. Если Flyway создаёт своё соединение в обход `SqliteDataSource` — `vec0` не загрузится. **Решение:** программный вызов Flyway с явным `DataSource` (§10).

**Риск 5. Обновление `schema_version`.** Если `schema_version` пишется после `Flyway.migrate()`, есть окно, в котором схема уже обновлена, а `schema_version` — нет. Это не критично при `fail-fast` (приложение не стартует до успешного апдейта), но стоит помнить при отладке.

**Риск 6. Частичные миграции.** Если `V1__init.sql` упадёт на середине, SQLite откатит транзакцию (SQLite DDL транзакционен). Flyway отметит миграцию как failed; при следующем старте потребуется правка. **Правило:** не запускать приложение в продакшене без бэкапа (Phase 12).

**Риск 7. `PRAGMA foreign_keys=ON`.** SQLite по умолчанию не enforce'ит FK. Это включается через `PRAGMA foreign_keys = ON` **на каждом соединении**. `SQLiteConfig` из `00-03` может это делать; иначе — шаг `00-05` (HikariCP `connection-init-sql`).

**Spike (шаг `00-08`) проверяет:**

- Схему `chat_memory` под фиксированную версию Spring AI.
- Создание `vec_embeddings` при загруженном `vec0`.
- Работу FTS5 в целевой сборке SQLite (Xerial).

**Если spike падает** — блокирует всю Phase 0 и последующие шаги.

---

## Связанные шаги

- **Предыдущий:** `00-03-sqlite-vec.md` — SQLite + `sqlite-vec`.
- **Следующий:** `00-05-concurrency.md` — writer-pool, read-pool, `ConcurrencyGuard`.
- **Разблокирует:** `00-05`, `00-06`, `00-07`, все Phase 1+.