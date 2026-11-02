# Шаг 03-02 (cleanup): фабрика Hikari-пулов

## Мета

| | |
|---|---|
| **Шаг** | 03-02 (cleanup) |
| **Фаза** | 03 — Cleanup |
| **Сложность** | низкая |
| **Обязательность** | обязательный |
| **Зависит от** | 03-01 (cleanup) |
| **Разблокирует** | 03-03 (cleanup) |

## Цель

Устранить дублирование настройки Hikari между `storage/ReadDataSourceConfig` и `storage/WriterDataSourceConfig`. Оба класса содержали одну и ту же последовательность `HikariConfig`: `setDataSource`, `minimumIdle(1)`, `connectionTimeout(30_000)`, `idleTimeout(600_000)`, `maxLifetime(1_800_000)`, `autoCommit(true)` — и отличались только именем пула, размером и `@Primary` на writer.

[`docs/ENGINEERING.md`](../../docs/ENGINEERING.md) §8 относит такое дублирование к каталогу антипаттернов: две копии одной настройки расходятся при первом изменении, а различие важных параметров (единственный писатель — `D-CONCURRENCY`) теряется в шуме одинаковых таймаутов.

## Что уже сделано

- Создан `src/main/java/kavalex/remembrancer/storage/HikariPoolFactory.java` — package-private `final` класс с приватным конструктором и константами:

```java
static final int CONNECTION_TIMEOUT_MS = 30_000;
static final int IDLE_TIMEOUT_MS = 600_000;
static final int MAX_LIFETIME_MS = 1_800_000;

static HikariDataSource create(String poolName, int maxPoolSize, SqliteVecDataSource dataSource)
```

- `storage/ReadDataSourceConfig`: бин стал однострочным делегированием `HikariPoolFactory.create("ReadPool", maxPoolSize, sqliteVecDataSource)`; `@Value("${remembrancer.db.read.max-pool-size:4}")` сохранён.
- `storage/WriterDataSourceConfig`: то же с `"WriterPool"`; `@Value("${remembrancer.db.writer.max-pool-size:1}")` и `@Primary` сохранены.
- Javadoc об обоих конфигах сохранён, включая замечание, что `readOnly` не выставляется из-за ограничения Xerial и что `HikariDataSource` — `Closeable`, поэтому destroy-метод выводится Spring'ом.

## Задачи

1. Выделить общий код в `HikariPoolFactory` (package-private, без `@Component` — это не бин, а хелпер).
2. Оставить в каждом конфиге только то, что действительно различается: имя пула, размер, `@Primary`.
3. Не переносить дефолты размеров пулов в `application.yml` — они заданы в одном месте (`@Value`-дефолт), §3.3 это допускает для инфраструктурных значений.
4. Прогнать `./gradlew build`, включая `TopicRepositoryIT` и `RawPersistServiceIT`.

## Критерий завершения

- Настройка таймаутов существует ровно в одном месте.
- `@Primary` остаётся на writer-пуле; размер writer-пула по умолчанию — 1 (`D-CONCURRENCY`).
- `./gradlew build` зелёный.
