# 00-05. Конкурентность: writer-pool, read-pool, ConcurrencyGuard

## Мета

| Поле | Значение |
|---|---|
| Шаг | `00-05` |
| Фаза | Phase 0 — Скелет и spike внешних зависимостей |
| Сложность | средняя |
| Обязательность | обязательный |
| Зависит от | `00-01` (Gradle), `00-02` (Spring Boot + JavaFX), `00-03` (SQLite + sqlite-vec), `00-04` (Flyway) |
| Разблокирует | `00-06` (pre-flight), `00-07` (чат-форма), все Phase 1+ (запись/чтение через пулы) |

## Цель

Настроить два HikariCP-пула к одной SQLite-БД: **writer-pool** (`maximumPoolSize=1`) и **read-pool** (`maximumPoolSize=4–8`). Установить обязательные `PRAGMA`: `journal_mode=WAL`, `busy_timeout=5000`, `synchronous=NORMAL`, `foreign_keys=ON`. Реализовать `ConcurrencyGuard` — сервис захвата writer-lock; `EmbeddingRepository`-подобные сервисы будут использовать его в Phase 1+. После шага приложение при старте открывает два пула, оба корректно закрываются, запись сериализуется, чтение идёт параллельно.

## Ссылки

**Требования:** FR-CONC-01 (writer-pool: max=1; read-pool: 4–8; PRAGMA WAL, busy_timeout=5000, synchronous=NORMAL), FR-CONC-02 (все записи — через `ConcurrencyGuard`), FR-CONC-03 (UI-блокировка только при `processing.step ∈ {archive, summarize, persist}` — на этом шаге только каркас; UI появится в Phase 1), FR-CONC-04 (retry-операции не блокируют UI, но сериализуют запись), FR-Q-08 (retry-операции используют writer-pool), NFR-P-03 (хранение — SQLite).

**Решения:** D-CONCURRENCY (writer-pool max=1, read-pool 4–8, PRAGMA, UI-блокировка при `processing.active=1`), D-REFLECTION-NON-BLOCKING-UI (UI-блокировка — только при `step ∈ {archive, summarize, persist}`; рефлексия — без блокировки; уточняет D-CONCURRENCY в части UI), D-ALL-IN-SQLITE (всё в одной БД), D-VEC-UNIQUE-LOGICAL-KEY (правило `DELETE` + `INSERT` — в Phase 2, но `ConcurrencyGuard` — его основа).

**Инварианты:** I-20 (FK-целостность — через `PRAGMA foreign_keys=ON`), I-23 (UI-блокировка только при `step ∈ {archive, summarize, persist}`; на этом шаге — только каркас), I-27 (идемпотентность фоновых операций — Phase 6+).

**Разделы:** `ARCHITECTURE.md §8` (Конкурентность), `ARCHITECTURE.md §7` (Хранилище), `DATA_MODEL.md §3` (заголовок о конкурентности), `WORKFLOWS.md` (WF-1, WF-2, WF-3 в части `processing`).

**Вне области:** `processing` — только маркер в БД (уже создан в `00-04`); UI-блокировка (`OverlayBlocker`) — Phase 1+ (`01-05`, `06-06`); `PendingOperationsService` — шаг `06-03`; `ResourceMonitor` — шаг `06-04`; полноценная интеграция writer-lock в сервисы — Phase 1+.

---

## Содержание

### 1. Зависимость

В `gradle/libs.versions.toml` объявляется `hikari` (HikariCP).

В `build.gradle.kts`:

```kotlin
implementation(libs.hikari)
```

HikariCP идёт транзитивно со `spring-boot-starter-jdbc`, но лучше объявить явно — фиксированная версия в каталоге.

### 2. Два `DataSource`

**Проблема:** Spring Boot ожидает один `DataSource` как бин. Нужно два — writer и read — и оба к одной SQLite-БД.

**Решение:**

1. Отключить авто-конфигурацию `DataSource` в Spring Boot:
   ```yaml
   spring:
     autoconfigure:
       exclude:
         - org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration
   ```
2. Создать `@Configuration WriterDataSourceConfig` и `@Configuration ReadDataSourceConfig` — каждый возвращает `HikariDataSource` с явными параметрами.
3. Пометить **`writerDataSource`** как `@Primary` — чтобы Spring по умолчанию использовал его там, где `DataSource` инжектируется без квалификатора (Flyway, транзакционный `@Transactional`).
4. Использовать `@Qualifier("readDataSource")` явно в `SearchService`, `RetrievalService` и т. п.

**Альтернатива:** один `DataSource` с `@Primary` — writer; read — через `@Qualifier` — только в сервисах, которые много читают. Но `D-CONCURRENCY` требует явного разделения — используем два.

### 3. Writer-pool

**Параметры:**

| Параметр | Значение |
|---|---|
| `maximumPoolSize` | 1 |
| `minimumIdle` | 1 |
| `connectionTimeout` | 30 000 мс |
| `idleTimeout` | 600 000 мс |
| `maxLifetime` | 1 800 000 мс |
| `autoCommit` | true (для SQLite) |
| `poolName` | `WriterPool` |
| `connectionInitSql` | см. §5 |

**Обоснование `maximumPoolSize=1`:** SQLite по умолчанию работает с одной writer-сессией; WAL позволяет читателей параллельно, но писателей — только одного. Single-writer pool на уровне пула устраняет гонки без ручных блокировок (D-CONCURRENCY).

### 4. Read-pool

**Параметры:**

| Параметр | Значение |
|---|---|
| `maximumPoolSize` | 4–8 (по умолчанию 4) |
| `minimumIdle` | 1 |
| `connectionTimeout` | 30 000 мс |
| `idleTimeout` | 600 000 мс |
| `maxLifetime` | 1 800 000 мс |
| `readOnly` | true |
| `autoCommit` | true |
| `poolName` | `ReadPool` |
| `connectionInitSql` | см. §5 |

**Обоснование:** WAL позволяет параллельные чтения во время записи. Read-pool больше 1 даёт параллелизм `SearchService`, `RetrievalService`.

**Важно:** `readOnly=true` — это подсказка; SQLite может писать (например, `PRAGMA`), но приложение через read-pool не должно выполнять `INSERT`/`UPDATE`/`DELETE`. Это ответственность сервисов (Phase 1+).

### 5. Обязательные `PRAGMA`

**Устанавливаются один раз при создании соединения** через `HikariConfig.setConnectionInitSql(...)`. SQLite JDBC поддерживает выполнение нескольких `PRAGMA` через `;`-разделитель — если нет, использовать `SQLiteConfig` (из `00-03`) и передать его в `HikariDataSource`.

**Список:**

```sql
PRAGMA journal_mode = WAL;
PRAGMA busy_timeout = 5000;
PRAGMA synchronous = NORMAL;
PRAGMA foreign_keys = ON;
```

**Обоснование:**

- `journal_mode=WAL` — параллельные чтения во время записи (D-CONCURRENCY).
- `busy_timeout=5000` — 5 секунд ожидания при блокировке (SQLite retry при busy).
- `synchronous=NORMAL` — баланс между производительностью и надёжностью при WAL.
- `foreign_keys=ON` — включение FK-контроля (I-20); по умолчанию SQLite его не enforce'ит.

**Расширение `vec0`:** каждое новое соединение требует `load_extension('vec0')` (из `00-03`). `VecExtensionLoader` вызывается в `connectionInitSql` **после** `PRAGMA`-ов. Порядок: сначала `PRAGMA`, потом `load_extension`.

**Альтернатива:** `SQLiteConfig.enableLoadExtension(true)` + `connectionInitSql` с `PRAGMA`-ами. Оба варианта работают; конкретный — проверить в spike `00-08`.

### 6. `ConcurrencyGuard` — сервис writer-lock

**Расположение:** `src/main/java/com/example/remembrancer/services/ConcurrencyGuard.java`.

**Ответственности:**

1. `@Component`.
2. Предоставить API для сериализации записи. Наиболее простой вариант — `ReentrantLock` (fair) или `Semaphore(1)`.
3. Все операции записи (INSERT/UPDATE/DELETE) выполняются внутри `guard.withWriteLock(() -> ...)`.

**Почему не `synchronized`:**

- `synchronized` не даёт явного контроля таймаута.
- `synchronized` не позволяет расширить API (например, метрики, аудит, ожидание в очереди).

**Почему не `HikariCP` сам по себе:**

- HikariCP сериализует доступ к соединениям, но не сериализует **логические** транзакции на уровне приложения. Два потока могут одновременно взять единственное соединение в разное время и выполнить несколько последовательных операций — если внутри одной логической операции нужна атомарность, её должен обеспечить `ConcurrencyGuard`.

**API:**

```java
public <T> T withWriteLock(Supplier<T> action);
public void withWriteLock(Runnable action);
public <T> T withWriteLock(long timeout, TimeUnit unit, Supplier<T> action); // опционально
```

**Реализация:** `ReentrantLock(true)` (fair) — гарантирует FIFO-порядок для retry-операций и пользовательских операций. Таймаут — опционально; для дефолтного варианта — ждать бесконечно (все операции короткие).

**Использование:** в Phase 1+ — репозитории оборачивают INSERT/UPDATE/DELETE в `guard.withWriteLock(...)`. В `00-05` создаётся только сам сервис и smoke-тест.

### 7. `processing` — маркер активной обработки

Таблица `processing` создана в `00-04`. На этом шаге:

1. Создать `ProcessingRepository` (`storage`):
   - `setActive(step, sessionId)`: `UPDATE processing SET active=1, step=?, session_id=?, started_at=?, pid=?`.
   - `clear()`: `UPDATE processing SET active=0, step=NULL, session_id=NULL`.
   - `isActive()`: `SELECT active FROM processing WHERE id=1`.
   - `getStep()`: `SELECT step FROM processing WHERE id=1`.

**На этом шаге** — без логики UI-блокировки (это Phase 1+/6). Только базовый CRUD.

2. При старте приложение проверяет `processing`:
   - `active=1` и `pid` = наш → «активная обработка»; поведение — по шагу `00-06` (pre-flight).
   - `active=1` и `pid` не существует → висящая запись; `clear()`; логировать WARN.
   - `active=0` → норма.

**Проверка `pid`** — через `ProcessHandle.of(pid).isPresent()`. Работает на всех платформах, поддерживаемых Java 25.

### 8. Транзакции

**Spring `@Transactional`:**

- `@Transactional` работает с `@Primary` `DataSource` — writer.
- Для SQLite транзакции короткие; изоляция — `SERIALIZABLE` (по умолчанию в SQLite через WAL).
- `@Transactional(readOnly=true)` — использовать read-pool? Нет: Spring не переключает `DataSource` автоматически. Если нужен read-pool — инжектить `@Qualifier("readDataSource") JdbcTemplate` явно.

**Правило:** на этом шаге `@Transactional` не используется — только в Phase 1+.

### 9. `PRAGMA foreign_keys=ON` и Flyway

Flyway выполняется через writer-pool (`@Primary`). Значит, `foreign_keys=ON` уже установлен в `connection-init-sql`. Flyway создаёт таблицы с FK-констрейнтами — они будут enforced.

**Порядок создания таблиц:** в `V1__init.sql` FK-ссылки могут быть на таблицы, созданные позже. SQLite допускает это, если `foreign_keys=ON` при `CREATE TABLE`, но не проверяет FK до момента INSERT. Правило: создавать таблицы в порядке, при котором FK-цели существуют (либо использовать `-- no FKs` на время создания, либо создавать в правильном порядке).

**На шаге `00-04`** — таблицы созданы без явных FK (`DATA_MODEL §3` не требует `FOREIGN KEY` в DDL; FK-целостность обеспечивается на уровне приложения). Если решите добавить FK — проверить порядок и `PRAGMA`.

### 10. Структура классов

| Класс | Пакет | Ответственность |
|---|---|---|
| `WriterDataSourceConfig` | `storage` | `@Bean @Primary HikariDataSource writerDataSource(...)` |
| `ReadDataSourceConfig` | `storage` | `@Bean @Qualifier("readDataSource") HikariDataSource readDataSource(...)` |
| `ConcurrencyGuard` | `services` | `withWriteLock(...)` |
| `ProcessingRepository` | `storage` | CRUD по `processing` |
| `PoolHealthCheck` | `storage` | Логирование статуса пулов (опционально) |

### 11. Диагностический лог

После старта печатать:

```
Writer pool: maxPoolSize=1, active=1, idle=1
Read pool:   maxPoolSize=4, active=0, idle=4
PRAGMA: journal_mode=WAL, busy_timeout=5000, synchronous=NORMAL, foreign_keys=ON
processing: active=0
```

Это упрощает отладку `00-06` (pre-flight), `00-07` (чат).

### 12. Проверка в dev-режиме

```bash
./gradlew run
```

Ожидаемый результат:

- Оба пула созданы, оба успешно открывают соединения к `~/.remembrancer/remembrancer.db`.
- PRAGMA применены (проверяется через `SELECT * FROM pragma_journal_mode;` и аналогичные).
- `vec0` загружен (проверка через `SELECT vec_version();`).
- `processing` = `active=0`.
- Приложение запускает `MainWindow`.
- При закрытии окна оба пула корректно закрываются.

**Проверка корректного закрытия:**

```bash
./gradlew run &
sleep 10
kill %1  # или закрыть окно
sleep 2
ps aux | grep remembrancer  # процесса быть не должно
```

### 13. Обработка ошибок

| Ситуация | Действие |
|---|---|
| Не удалось создать writer-pool | ERROR, прерывание старта |
| Не удалось создать read-pool | ERROR, прерывание старта |
| PRAGMA не применились | ERROR, прерывание старта |
| `vec0` не загружен | ERROR, прерывание старта |
| Ошибка CRUD `processing` | ERROR, прерывание старта (на этом шаге) |
| Висящая `processing` (`pid` не существует) | WARN + `clear()` |

**Fail-fast** (D-FAIL-FAST): на этом шаге — без отложенной обработки.

---

## Критерий завершения

1. `./gradlew run` открывает `MainWindow`.
2. Writer-pool: `maximumPoolSize=1`.
3. Read-pool: `maximumPoolSize=4` (или иное значение из конфигурации).
4. `PRAGMA journal_mode` = `wal`.
5. `PRAGMA busy_timeout` = `5000`.
6. `PRAGMA synchronous` = `1` (NORMAL).
7. `PRAGMA foreign_keys` = `1` (ON).
8. `SELECT vec_version()` работает.
9. `ProcessingRepository` создан; базовый CRUD работает.
10. Висящая `processing` корректно очищается при старте.
11. При закрытии окна оба пула корректно закрываются; процесс завершается в течение ~1 секунды.

---

## Что НЕ делается

- **Не создаётся** `PendingOperationsService` — шаг `06-03`.
- **Не создаётся** `ResourceMonitor` — шаг `06-04`.
- **Не создаётся** `OverlayBlocker` — шаг `06-06`.
- **Не создаётся** UI-блокировка при `processing.active=1` — Phase 1+/6.
- **Не создаются** репозитории, сервисы, задачи (кроме `ProcessingRepository`) — Phase 1+.
- **Не используется** `@Transactional` — Phase 1+.
- **Не создаётся** `ChatModel` / `ChatClient` — шаг `00-06`.
- **Не создаётся** splash screen и pre-flight — шаг `00-06`.
- **Не создаётся** `application.yml` с настройками пулов — шаг `00-06` (на этом шаге — дефолты в `@Configuration`).

---

## Примечания и риски

**Риск 1. HikariCP и SQLite.** HikariCP не «знает» про SQLite; настройки пула — наши. `maximumPoolSize=1` для writer — обязательное условие корректности. Не увеличивать без пересмотра `D-CONCURRENCY`.

**Риск 2. `connection-init-sql` и SQLite JDBC.** Xerial SQLite JDBC поддерживает выполнение SQL в `connectionInitSql`, но не все `PRAGMA` применимы ко всем соединениям (например, `journal_mode` — на уровне БД, не соединения). `journal_mode=WAL` идемпотентно; повторное применение — no-op. `foreign_keys` — на уровне соединения; требуется на каждом соединении. Проверить в spike `00-08`.

**Риск 3. SQLite и `busy_timeout`.** `busy_timeout` — на уровне соединения. При `maximumPoolSize=1` в writer-pool конфликтов нет; в read-pool — читатели не блокируют писателя. Если появится ошибка `SQLITE_BUSY` — увеличить `busy_timeout` (но не полагаться на него как на единственный механизм).

**Риск 4. `PRAGMA foreign_keys=ON` и Flyway.** Если `foreign_keys=ON` при миграции, а FK-цели ещё не созданы — миграция упадёт. Порядок таблиц в `V1__init.sql` должен это учитывать. Если FK в DDL не используются (`DATA_MODEL §3` их не требует), риск исчезает.

**Риск 5. Fair lock и throughput.** `ReentrantLock(true)` гарантирует FIFO, но снижает throughput. Для пет-проекта это приемлемо; при необходимости — перейти на не-fair lock.

**Риск 6. Жизненный цикл пула.** HikariCP должен закрываться при `context.close()` (Spring автоматически закрывает `HikariDataSource` как `DisposableBean`). Проверить: после закрытия окна нет висящих соединений; процесс завершается. Если что-то держит соединение — увеличить `maxLifetime` (влияет) или проверить `@Transactional`.

**Риск 7. `ProcessingRepository` и race condition.** На этом шаге нет конкурентного доступа к `processing`, но в Phase 6+ два процесса (или два потока) могут попытаться выставить `active=1` одновременно. `ConcurrencyGuard` + `writer-pool max=1` решают это; правило — все записи через `withWriteLock`.

**Риск 8. `pid` и контейнеры.** В контейнере `ProcessHandle.current().pid()` возвращает PID главного процесса. При перезапуске PID может совпасть с чьим-то чужим. Для пет-проекта — приемлемо; в продакшене — использовать отдельный instance-id.

**Spike (шаг `00-08`) проверяет:**

- Применение `PRAGMA` через `connection-init-sql` в HikariCP + Xerial SQLite JDBC.
- `load_extension` в `connection-init-sql`.
- Корректное закрытие пулов.

**Если spike падает** — скорректировать `connection-init-sql` (возможно, программный вызов вместо SQL).

---

## Связанные шаги

- **Предыдущий:** `00-04-flyway.md` — Flyway, все таблицы.
- **Следующий:** `00-06-splash-llm.md` — splash screen, pre-flight, `ChatModel` / `ChatClient`, i18n.
- **Разблокирует:** `00-06`, `00-07`, все Phase 1+ (запись/чтение через пулы).