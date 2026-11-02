# 04-00. Read-pool и схема `vec_embeddings` (подготовка)

## Мета

| Поле | Значение |
|---|---|
| Шаг | `04-00` |
| Фаза | Phase 4 — Управление саммари и векторный поиск |
| Сложность | средняя |
| Обязательность | обязательный |
| Зависит от | `00-03` (`SqliteVecDataSource`, `VecExtensionLoader`), `00-05` (`ReadDataSourceConfig`, `WriterDataSourceConfig`, `HikariPoolFactory`), `02-03` (`EmbeddingRepository.upsert`) |
| Разблокирует | `04-04` (`findNearest`/`countByScope`), `04-05` (`/search`), `04-06` (`/reindex`) |

## Цель

Устранить два препятствия, без которых остальные шаги фазы 4 либо не работают, либо нарушают
NFR-PF-04:

1. **Read-pool не подключён.** `readDataSource` создаётся (`ReadDataSourceConfig`), но его
   использует только `PoolHealthCheck`; все шесть `Jdbc*Repository` инжектят неквалифицированный
   `JdbcTemplate`, то есть `@Primary` writer-pool с `maximumPoolSize=1`
   (`WriterDataSourceConfig`, D-CONCURRENCY). Любой поиск встаёт в очередь за записью —
   целевые `< 150 мс` при 5000 саммари (NFR-PF-04) недостижимы.
2. **Фильтр по `scope` в KNN невозможен.** В `V1__init.sql` все невекторные колонки
   `vec_embeddings` объявлены **auxiliary** (`+scope`, `+entity_id`, `+model`, `+updated_at`).
   По документации sqlite-vec auxiliary-колонки **не могут** участвовать в `WHERE` KNN-запроса
   («Cannot appear in the `WHERE` clause of a KNN query»); фильтровать можно только
   metadata-колонки (объявляются без `+`). Поэтому запрос
   `WHERE vector MATCH ? AND k = ? AND scope = ?` из спеки `04-04` не выполнится.

## Ссылки

**Требования:** NFR-PF-04, FR-IDX-01, FR-IDX-02, FR-SR-05.
**Решения:** D-CONCURRENCY, D-SQLITE-VEC-EXTENSION, D-VEC0-ALTER-DESTRUCTIVE,
D-VEC-EMBEDDINGS-ONE-TABLE, D-VEC-SCOPE-METADATA, D-READ-POOL-JDBCTEMPLATE.
**Инварианты:** I-13, I-14, I-16.
**Разделы:** `ARCHITECTURE §6`, `§11`; `ENGINEERING §1`, `§3.4`; `DATA_MODEL §3.18`.

---

## Содержание

### 1. Что уже есть

- `storage/SqliteVecDataSource` — единый `DataSource` с `enableLoadExtension(true)`,
  `journal_mode=WAL`, `busy_timeout=5000`, `synchronous=NORMAL`, `foreign_keys=on`;
  каждое соединение получает `vec0`.
- `storage/HikariPoolFactory.create(poolName, maxPoolSize, dataSource)` — общие настройки пула
  (30 с / 600 с / 1800 с, `minimumIdle=1`, `autoCommit=true`).
- `storage/WriterDataSourceConfig` → `@Bean @Primary writerDataSource` (`maxPoolSize=1`).
- `storage/ReadDataSourceConfig` → `@Bean("readDataSource") readDataSource` (`maxPoolSize=4`).
- Boot-автоконфигурация: `JdbcTemplateAutoConfiguration` строит `@Primary JdbcTemplate` поверх
  `@Primary`-`DataSource`; `DataSourceTransactionManagerAutoConfiguration` — `JdbcTransactionManager`
  тоже поверх writer. Оба остаются активными (`application.yml` исключает только
  `JdbcChatMemoryRepositoryAutoConfiguration` и `DataSourceAutoConfiguration`).
- `vec_embeddings` создана в `V1__init.sql` с auxiliary-колонками.
- Тестов на `vec_embeddings` нет — синтаксис KNN ни разу не проверялся эмпирически.

### 2. Задачи

1. **`storage/JdbcTemplateConfig`** — новый `@Configuration` с двумя бинами:
   ```java
   @Bean
   @Primary
   JdbcTemplate jdbcTemplate(@Qualifier("writerDataSource") DataSource dataSource);

   @Bean("readJdbcTemplate")
   JdbcTemplate readJdbcTemplate(@Qualifier("readDataSource") DataSource dataSource);
   ```
   Оба бина объявляются **явно**: добавление второго `JdbcOperations`-бина отключает
   `JdbcTemplateConfiguration` Boot (`@ConditionalOnMissingBean(JdbcOperations.class)`), поэтому
   `@Primary`-бин для writer нужно объявить самому. `TransactionTemplate`/`@Transactional`
   продолжают работать через `JdbcTransactionManager` на writer-pool — транзакции read-only
   не планируются.

2. **Правило выбора пула** (в javadoc `JdbcTemplateConfig` и `ENGINEERING §1`):
   - запись и чтение **внутри** `transactionTemplate.execute(...)` / `@Transactional` —
     только `jdbcTemplate` (writer): иначе не видно незакоммиченных данных и возможен
     deadlock на `maxPoolSize=1`;
   - самостоятельные чтения для отображения и поиска — `readJdbcTemplate` (read-pool).

3. **Переключить чистые read-методы репозиториев** на `@Qualifier("readJdbcTemplate")`:
   | Репозиторий | Методы |
   |---|---|
   | `JdbcSummaryRepository` | `findRecent`, `findById` (+ новые `findByTopic`, `findBySession`, `searchIds`, `countByLevels`, `findWithoutEmbedding` из 04-03…04-05) |
   | `JdbcTopicRepository` | `findActive`, `findById`, `findEmbedding` |
   | `JdbcSessionRepository` | `findById` (+ новые `findRecent`, `findByTopic`, `countAll` из 04-03) |
   | `JdbcMessageRepository` | `findBySessionId` |
   | `JdbcEmbeddingRepository` | `countByScope`, `findNearest` (04-04) |

   Остаются на writer-шаблоне:
   - `JdbcSessionRepository.findActive` — читается под `ConcurrencyGuard` непосредственно перед
     записью в `SessionEndService`/`SessionService`; нужен самый свежий снапшот в той же
     «write-серии»;
   - `JdbcTopicRepository.countAll` — вызывается **внутри** `transactionTemplate.execute` в
     `TopicSeedService`;
   - `JdbcProcessingRepository.isActive`/`getStep` — читаются в `PoolHealthCheck` и
     `StartupInitializer` как часть startup-диагностики;
   - все write-методы.

4. **Миграция `V2__vec_embeddings_scope_metadata.sql`** — `vec0` не поддерживает `ALTER`
   (D-VEC0-ALTER-DESTRUCTIVE), поэтому схема пересобирается с сохранением данных:
   ```sql
   CREATE VIRTUAL TABLE vec_embeddings_new USING vec0(
     vector float[768] distance_metric=cosine,
     scope TEXT,          -- metadata: фильтруется в KNN
     entity_id TEXT,      -- metadata: нужен для DELETE по логическому ключу
     +model TEXT,         -- auxiliary: только выборка
     +updated_at TEXT     -- auxiliary: только выборка
   );

   INSERT INTO vec_embeddings_new (vector, scope, entity_id, model, updated_at)
   SELECT vector, scope, entity_id, model, updated_at FROM vec_embeddings;

   DROP TABLE vec_embeddings;

   CREATE VIRTUAL TABLE vec_embeddings USING vec0(
     vector float[768] distance_metric=cosine,
     scope TEXT,
     entity_id TEXT,
     +model TEXT,
     +updated_at TEXT
   );

   INSERT INTO vec_embeddings (vector, scope, entity_id, model, updated_at)
   SELECT vector, scope, entity_id, model, updated_at FROM vec_embeddings_new;

   DROP TABLE vec_embeddings_new;
   ```
   Векторы **переносятся, а не пересчитываются** — окно нарушения I-16 отсутствует.
   `NOT NULL` у metadata-колонок не ставится: `vec0` не поддерживает `UNIQUE`/`NOT NULL`
   на metadata-колонках. `scope`/`entity_id` — короткие (≤ 16 символов), поэтому штраф
   metadata-индекса незначим.

5. **Спайк-тест `storage/Vec0QuerySyntaxIT`** — доказывает на реальном `vec0` (через
   `SqliteVecDataSource`, `load_extension`), что:
   - KNN с фильтром по metadata работает и **фильтрует**:
     `WHERE vector MATCH ? AND k = ? AND scope = ?`;
   - предикат по auxiliary-колонке в KNN даёт ошибку (`+model = ?`) — фиксируем как запрет;
   - `DELETE FROM vec_embeddings WHERE scope = ? AND entity_id = ?` удаляет ровно одну строку;
   - `DROP TABLE` vec0 удаляет и внутренние таблицы (`vec_embeddings_*`).
   Тест изолирован (`remembrancer.workspace=build/step-0400-workspace`), реальной БД
   пользователя не касается (ENGINEERING §6).

6. **Документация**:
   - `docs/DATA_MODEL.md §3.18` — исправить терминологию (auxiliary vs metadata) и показать новую
     схему + KNN-запрос;
   - `docs/DECISIONS.md` — `D-VEC-EMBEDDINGS-ONE-TABLE` переписать (metadata `scope`/`entity_id`,
     auxiliary `+model`/`+updated_at`), добавить `D-VEC-SCOPE-METADATA` и
     `D-READ-POOL-JDBCTEMPLATE`;
   - `docs/ENGINEERING.md §1` — строка про read/write `JdbcTemplate`;
   - `docs/INDEX.md` — строка `04-00` в таблице фазы 4.

### 3. Критерий завершения

```bash
./gradlew build
# SUCCESS: ArchitectureTest, Vec0QuerySyntaxIT
```

```bash
grep -rn "readJdbcTemplate" src/main/java/kavalex/remembrancer/storage/ | wc -l
# >= 3 (конфиг + JdbcSummaryRepository + JdbcTopicRepository)

grep -n "ReadPool" src/main/java/kavalex/remembrancer/storage/ReadDataSourceConfig.java
# пул по-прежнему называется ReadPool
```

**Тесты:**
- `Vec0QuerySyntaxIT`: KNN-фильтр по `scope` возвращает только свой scope; `k` соблюдается;
  auxiliary в KNN-`WHERE` → `SQLException`; `DELETE` по `(scope, entity_id)` точечный;
  `DROP TABLE` чистит shadow-таблицы.
- `JdbcTemplateConfigTest` (unit): в контексте ровно два `JdbcTemplate`; `@Primary` —
  на writer-`DataSource`; `readJdbcTemplate` — на `readDataSource`.
- Регресс: существующие `TopicRepositoryIT`, `SummaryServiceIT`, `SessionPersistenceIT` зелёные
  (переключение на read-pool не меняет наблюдаемого поведения).

**Ручная проверка (dev):** `PoolHealthCheck` в логе показывает оба пула; `/search` (появится в
`04-05`) не блокируется во время записи.

### 4. Что НЕ делается

- Бэкфилл эмбеддингов и `findNearest` — `04-04`.
- `/search`, `/reindex` — `04-05`, `04-06`.
- Второй `PlatformTransactionManager` для read-only транзакций — не нужен: чтения
  нетранзакционные.
- Партиционирование `vec0` по `scope` — отклонено (over-sharding при малых `knowledge`/`artifact`).
- Пересчёт эмбеддингов при миграции — не требуется, векторы переносятся.

### 5. Примечания

- **Почему metadata, а не partition key.** `partition key` ускоряет выборку, но требует
  «+100's of vectors per unique partition key value»; `scope='knowledge'`/`'artifact'` в фазе 4
  пусты — партиции выродятся. `metadata`-колонка даёт точную фильтрацию без риска over-sharding.
- **Почему `entity_id` тоже metadata.** `upsert` делает `DELETE ... WHERE scope = ? AND
  entity_id = ?`; предикат по auxiliary-колонке в `DELETE`-скане не гарантирован документацией,
  по metadata — гарантирован (`=` поддерживается).
- **Второй `JdbcTemplate` и Boot.** `@ConditionalOnMissingBean(JdbcOperations.class)` в
  `JdbcTemplateConfiguration` срабатывает на любой бин этого типа, поэтому writer-шаблон
  объявляется явно с `@Primary` — иначе не останется ни одного `JdbcTemplate`.
- **Почему `findActive` остаётся на writer.** Он читается под `ConcurrencyGuard` прямо перед
  записью (`SessionEndService.doEndActiveSession`); использовать другой пул — значит допустить
  гонку чтения снапшота и последующей записи в разных соединениях.

## Связанные шаги

- **Предыдущий:** `03-08` (фаза 3 завершена).
- **Следующий:** `04-01`.
- **Разблокирует:** `04-04`, `04-05`, `04-06`.
