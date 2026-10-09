# 00-03. SQLite + sqlite-vec: подключение и загрузка расширения

## Мета

| Поле | Значение |
|---|---|
| Шаг | `00-03` |
| Фаза | Phase 0 — Скелет и spike внешних зависимостей |
| Сложность | средняя |
| Обязательность | обязательный |
| Зависит от | `00-01` (Gradle-каркас), `00-02` (Spring Boot + JavaFX) |
| Разблокирует | `00-04` (Flyway), `00-05` (конкурентность), `00-06` (pre-flight), все шаги с `vec_embeddings` |

## Цель

Подключить к приложению SQLite (`org.sqlite.JDBC`) и расширение `sqlite-vec`, загружаемое через `enableLoadExtension(true)` + `load_extension("vec0")`. После шага приложение при старте создаёт `workspace/remembrancer.db`, успешно загружает расширение `vec0` и корректно закрывает соединение при завершении.

## Ссылки

**Требования:** FR-IDX-04 (загрузка расширения `sqlite-vec` — через `enableLoadExtension(true)` + `load_extension("vec0")`), NFR-P-03 (хранение — SQLite; файлы — только архивы, промпты, generated, логи), NFR-P-04 (Docker не требуется), NFR-P-05 (браузер не требуется), NFR-P-06 (Python, Node.js, uvx не требуются).

**Решения:** D-SQLITE-VEC-EXTENSION (загрузка через `enableLoadExtension(true)` + `load_extension("vec0")`; native-библиотеки в `app/native/`), D-ALL-IN-SQLITE (всё структурированное и курируемое — в `remembrancer.db`), D-CONCURRENCY (writer-pool max=1 и read-pool 4–8 с `journal_mode=WAL` — шаг `00-05`, но предусловие появляется здесь), D-A4 (Docker не требуется), D-VEC0-ALTER-DESTRUCTIVE (`vec0` не поддерживает ALTER — на этом шаге не применяется, но важно помнить).

**Инварианты:** — (инварианты схемы появляются после `00-04`).

**Разделы:** `ARCHITECTURE.md §7` (Хранилище), `DATA_MODEL.md §2` (структура workspace), `DATA_MODEL.md §3` (схема SQLite; заголовок о драйвере и расширении), `DATA_MODEL.md §3.18` (`vec_embeddings` — понадобится в `00-04`).

**Вне области:** Flyway-миграции и таблицы (шаг `00-04`), writer-pool/read-pool и `ConcurrencyGuard` (шаг `00-05`), splash screen (шаг `00-06`), `application.yml` (шаг `00-06`), таблица `vec_embeddings` (шаг `00-04`).

---

## Содержание

### 1. Зависимости

В `gradle/libs.versions.toml` должны быть объявлены:

- `sqlite-jdbc` — Xerial SQLite JDBC. Версия — актуальная на момент старта.
- `sqlite-vec` native libraries — поставляются отдельно (см. §3).

В `build.gradle.kts`:

```kotlin
implementation(libs.sqlite.jdbc)
```

На этом шаге **никаких** Spring Data JDBC / JPA абстракций — используется прямой `org.sqlite.JDBC` через `DataSource` (HikariCP — шаг `00-05`).

### 2. Расположение native-библиотек `sqlite-vec`

`sqlite-vec` — это native-расширение SQLite, поставляемое в виде:

- `vec0.so` — Linux
- `vec0.dylib` — macOS
- `vec0.dll` — Windows

**Расположение в dev-режиме:** `src/main/resources/app/native/<platform>/`.

**Расположение при упаковке:** `app/native/` в jpackage-образе (Phase 13).

**Правило загрузки:** jar содержит native-библиотеки для всех платформ; при старте приложение определяет текущую ОС и загружает соответствующий файл.

**Реализация:**

- `NativeLibraryLoader` (`@Component`) — Spring-бин, ответственный за:
  1. Определение текущей платформы (`os.name`, `os.arch`).
  2. Извлечение нужного файла из classpath во временную директорию (`java.io.tmpdir`) при запуске в dev-режиме.
  3. Возврат абсолютного пути к файлу.

При упаковке (Phase 13) native-библиотеки будут лежать рядом с jar в `app/native/`; тот же класс найдёт их по абсолютному пути.

**Не shaded** — это отдельные файлы, извлекаются при старте. Проверка — в spike `00-08`.

### 3. Получение `Connection` и загрузка расширения

**Ключевая операция:** перед открытием соединения с SQLite JDBC нужно разрешить загрузку расширений. Xerial SQLite JDBC предоставляет для этого `SQLiteConfig`:

```java
SQLiteConfig config = new SQLiteConfig();
config.enableLoadExtension(true);

try (Connection conn = config.createConnection("jdbc:sqlite:" + dbPath)) {
    try (Statement stmt = conn.createStatement()) {
        stmt.execute("SELECT load_extension('" + vec0AbsolutePath + "')");
    }
}
```

**Важно:** путь к `.so`/`.dylib`/`.dll` подставляется в SQL-строку. Это не user input (путь формируется самим приложением), но в контексте безопасности стоит:

- Экранировать одинарные кавычки (формально, для устойчивости).
- Использовать `PreparedStatement` невозможно — `load_extension` не поддерживает параметры в SQLite. Поэтому — ручное экранирование.

**Альтернатива:** `SQLiteConnection.loadExtension(path)` — если доступен через API Xerial. Проверить API на момент старта; предпочтителен именно этот метод, а не raw SQL.

**На этом шаге** прямое `Connection` создаётся только для проверки. Постоянный пул соединений — шаг `00-05`.

### 4. `WorkspaceInitializer`

**Расположение:** `src/main/java/com/example/remembrancer/storage/WorkspaceInitializer.java`.

**Ответственности:**

1. `@Component`, `@Order(Ordered.HIGHEST_PRECEDENCE)` — запускается раньше остальных бинов, работающих с БД.
2. Создаёт директорию workspace (`workspace/`), если её нет. Путь — дефолт `~/.remembrancer/` (переопределяется в `application.yml`, шаг `00-06`).
3. Создаёт поддиректории: `archives/`, `prompts/`, `generated/`, `scratch/`, `logs/`, `logs/external/`.
4. **Не создаёт** `remembrancer.db` — это делает SQLite при первом открытии соединения.
5. **Не создаёт** файлы внутри `prompts/` — их создаёт соответствующий шаг (`00-06` для дефолтных промптов).

**Проверки:**

- Права на запись в workspace (`Files.isWritable`).
- Свободное место (мягкая проверка; WARN — если < 1 ГБ).

При ошибке — ERROR + прерывание старта (до splash screen).

### 5. `SqliteDataSource` — минимальный бин

**Цель:** создать `DataSource`, который возвращает соединения с уже загруженным `vec0`.

**На этом шаге** — простой `DataSource`:

- Создаёт `SQLiteConfig` один раз.
- `enableLoadExtension(true)`.
- `createConnection(...)`.
- Загружает `vec0` через `load_extension(...)`.

**Полноценный HikariCP** — шаг `00-05`. На `00-03` бин нужен только для проверки загрузки расширения.

**Отдельно:** отдельный бин `VecExtensionLoader` (`@Component`), ответственный только за загрузку `vec0`. В `00-05` он будет вызываться для каждого нового соединения в пуле через `connection-init-sql` (или через `setConnectionInitSql` HikariCP).

**Ограничение:** `load_extension` — на уровне соединения. Каждое новое соединение требует повторной загрузки. В `00-03` это проверяется на одном соединении.

### 6. Проверка загрузки `vec0`

При старте (до открытия окна) приложение выполняет проверку:

1. Открыть соединение с SQLite.
2. Выполнить `SELECT load_extension(...)`.
3. Выполнить запрос к `vec_version()`:

```sql
SELECT vec_version();
```

Ожидаемый результат: строка версии (например, `v0.1.6`).

4. Если `vec_version()` возвращает ошибку — расширение не загрузилось, ERROR в лог, приложение не стартует (на этом шаге — прямолинейно; полноценный pre-flight — шаг `00-06`).

**Проверка в момент старта приложения** — не в тесте, а именно как startup-проверка. Причины:

- Загрузка native-библиотеки зависит от платформы, и это критичная проверка (FR-PF-01, шаг `00-06`).
- Пользователь должен видеть понятную ошибку сразу, а не при первом запросе к `vec_embeddings`.

### 7. Диагностический лог

При старте в `app.log` (или в stdout на этом шаге) печатать:

```
SQLite version: <version>
sqlite-vec version: <vec_version>
DB path: <absolute path to remembrancer.db>
Workspace: <absolute path>
```

Это упрощает отладку на `00-04` (Flyway), `00-05` (пулы), `00-08` (spike в jpackage).

### 8. Проверка в dev-режиме

```bash
./gradlew run
```

Ожидаемый результат:

- Создана директория `~/.remembrancer/` с поддиректориями `archives/`, `prompts/`, `generated/`, `scratch/`, `logs/`, `logs/external/`.
- Создан `~/.remembrancer/remembrancer.db` (пустой, без таблиц).
- В логе — `sqlite-vec version: vX.Y.Z`.
- Приложение запускает `MainWindow` (пустое окно из `00-02`).
- При закрытии окна процесс завершается.

**Проверка вручную:**

```bash
sqlite3 ~/.remembrancer/remembrancer.db ".databases"
```

Файл должен существовать. Таблиц нет.

### 9. Открытие соединения для внутренних проверок

**Не создавать** `Connection` в бине на этапе инициализации, а затем держать его как поле. Это приведёт к утечке (соединение должно закрываться) и к проблемам при `00-05`, когда появится пул.

**Правило:** в `00-03` — открывать/закрывать соединение только в момент проверки. Полноценное управление соединениями — `00-05`.

### 10. Структура классов на этом шаге

Минимально:

| Класс | Пакет | Ответственность |
|---|---|---|
| `NativeLibraryLoader` | `storage` | Извлечение `vec0.*` из classpath, определение платформы, возврат абсолютного пути |
| `WorkspaceInitializer` | `storage` | Создание `workspace/` и поддиректорий |
| `SqliteDataSource` | `storage` | Минимальный `DataSource` с `enableLoadExtension(true)` и загрузкой `vec0` |
| `VecExtensionLoader` | `storage` | Загрузка `vec0` на конкретном `Connection` (переиспользуется в `00-05`) |

**Никаких** `@Repository`, `JdbcTemplate`, `EntityManager`, Flyway-конфигураций — их время придёт в `00-04`.

### 11. Обработка ошибок

| Ситуация | Действие |
|---|---|
| Не удалось создать `workspace/` | ERROR, прерывание старта |
| Не удалось создать `remembrancer.db` | ERROR, прерывание старта |
| `vec0` не найден для текущей платформы | ERROR, прерывание старта |
| `load_extension` вернул ошибку | ERROR, прерывание старта |
| `vec_version()` недоступен | ERROR, прерывание старта |
| Диск заполнен | ERROR, прерывание старта |

**Fail-fast** (D-FAIL-FAST): на этом шаге — без отложенной обработки, без очереди. `pending_operations` появится в `00-05`/`06`.

---

## Критерий завершения

1. `./gradlew run` открывает `MainWindow` (после `00-02`).
2. Директория `~/.remembrancer/` создана с поддиректориями: `archives/`, `prompts/`, `generated/`, `scratch/`, `logs/`, `logs/external/`.
3. `~/.remembrancer/remembrancer.db` создан (пустой).
4. В логе — версия SQLite и `sqlite-vec`.
5. `SELECT vec_version()` возвращает валидную версию при старте.
6. При закрытии окна процесс завершается в течение ~1 секунды.
7. Никаких `@Repository`, `JdbcTemplate`, Flyway-миграций, таблиц — они появятся в `00-04`.
8. Никакого HikariCP — появится в `00-05`.

---

## Что НЕ делается

- **Не создаются** Flyway-миграции и таблицы — шаг `00-04`.
- **Не создаются** writer-pool/read-pool через HikariCP — шаг `00-05`.
- **Не создаётся** `ConcurrencyGuard` — шаг `00-05`.
- **Не создаётся** `application.yml` с настройками datasource — шаг `00-06`.
- **Не создаётся** таблица `vec_embeddings` — шаг `00-04` (или позже, при появлении эмбеддингов — Phase 2).
- **Не создаётся** splash screen с pre-flight — шаг `00-06`.
- **Не создаётся** `ChatModel` / `ChatClient` — шаг `00-06`.
- **Не пишется** код, использующий таблицы — Phase 1+.
- **Не настраивается** `jpackage` — Phase 13.

---

## Примечания и риски

**Риск 1. Загрузка extension через Xerial SQLite JDBC.** Xerial SQLite JDBC поддерживает `enableLoadExtension(true)`, но API может отличаться в разных версиях:

- `SQLiteConfig.enableLoadExtension(boolean)` — до версии 3.42.
- `SQLiteConfig.enableLoadExtension(boolean)` + `SQLiteConnection.loadExtension(path)` — более новые версии.

Проверить на конкретной версии в spike `00-08`. Если метод отсутствует — использовать raw SQL `SELECT load_extension(...)`.

**Риск 2. Windows и `vec0.dll`.** На Windows `load_extension` требует, чтобы путь был без префикса `\\?\` — иначе файл не найдётся. Проверить в spike `00-08`.

**Риск 3. macOS и SIP.** На macOS путь к `.dylib` должен быть разрешён; `load_extension` из user-space обычно работает, но возможны проблемы с подписью. Проверить в spike `00-08`.

**Риск 4. Версия `sqlite-vec`.** `vec0` быстро развивается; API `vec_version()`, `distance_metric=cosine`, `float[768]` — должны быть доступны в используемой версии. Зафиксировать версию в `libs.versions.toml`.

**Риск 5. Извлечение native-библиотек в tempdir.** Извлечение в `java.io.tmpdir` работает в dev-режиме, но при упаковке (Phase 13) native-библиотеки будут лежать в `app/native/` рядом с jar. `NativeLibraryLoader` должен сначала проверять `app/native/`, и только потом — classpath. На `00-03` — только classpath-вариант (dev); `app/native/` — Phase 13.

**Риск 6. Пустая `remembrancer.db`.** На `00-03` создаётся пустой файл. Если приложение стартует повторно, файл не пересоздаётся. Если файл повреждён — SQLite вернёт ошибку при первом `SELECT`. Полноценная проверка целостности — шаг `00-06` (`PRAGMA integrity_check`).

**Риск 7. `load_extension` и безопасность.** SQLite по умолчанию запрещает `load_extension` (компилируется с `SQLITE_OMIT_LOAD_EXTENSION` или блокируется через `sqlite3_enable_load_extension`). Xerial SQLite JDBC включает её через `enableLoadExtension(true)`. Если это не сработает — проверить флаги компиляции в используемой сборке драйвера.

**Spike (шаг `00-08`) проверяет:**

- Загрузку `vec0` в dev-режиме (этот шаг).
- Загрузку `vec0` в jpackage-сборке (после Phase 13).

**Если spike падает** — блокирует всю Phase 0 и все последующие шаги, использующие `vec_embeddings`.

---

## Связанные шаги

- **Предыдущий:** `00-02-javafx-spring.md` — интеграция JavaFX и Spring Boot.
- **Следующий:** `00-04-flyway.md` — Flyway-миграции, все таблицы, включая `chat_memory`.
- **Разблокирует:** `00-04`, `00-05`, `00-06`, все шаги Phase 2+, где используется `vec_embeddings`.