# 04-04. Векторный индекс саммари (`vec_embeddings`)

## Мета

| Поле | Значение |
|---|---|
| Шаг | `04-04` |
| Фаза | Phase 4 — Управление саммари и векторный поиск |
| Сложность | средняя |
| Обязательность | обязательный |
| Зависит от | `02-03` (`EmbeddingService.indexSummary`, `EmbeddingRepository.upsert`), `04-01`/`04-02` (операции, которые пишут/удаляют саммари) |
| Разблокирует | `04-05` (`/search` использует векторный канал), `04-06` (`/reindex`) |

## Цель

Гарантировать, что каждое L1/L2-саммари имеет ровно одну строку в `vec_embeddings`
(`scope='summary'`), записанную в одной транзакции с самим саммари (I-16, FR-IDX-01/02/05).

## Ссылки

**Требования:** FR-IDX-01, FR-IDX-02, FR-IDX-05, FR-S-04, FR-SR-05.
**Решения:** D-VEC-EMBEDDINGS-ONE-TABLE, D-VEC-UNIQUE-LOGICAL-KEY, D-EMBEDDINGS-LOCAL-ONLY, D-VEC0-ALTER-DESTRUCTIVE, D-ALL-IN-SQLITE.
**Инварианты:** I-13, I-14, I-16.
**Разделы:** `ARCHITECTURE §6`, `§19.10`; `ENGINEERING §1`, `§3`; `DATA_MODEL §3.18`.

---

## Содержание

### 1. Что уже есть

- Схема `vec_embeddings` — **уже приведена к рабочему виду в `04-00`** (`V2__vec_embeddings_scope_metadata.sql`, D-VEC-SCOPE-METADATA):
  ```sql
  CREATE VIRTUAL TABLE vec_embeddings USING vec0(
    vector float[768] distance_metric=cosine,
    scope TEXT, entity_id TEXT,          -- metadata: фильтруются внутри KNN
    +model TEXT, +updated_at TEXT        -- auxiliary: только хранение
  );
  ```
  `scope`/`entity_id` — **metadata columns** (auxiliary `+`-колонки в `WHERE` KNN запрещены).
  Повторно схему не менять: `vec0` не поддерживает `ALTER` (D-VEC0-ALTER-DESTRUCTIVE).
- `storage/EmbeddingRepository.upsert(scope, entityId, model, float[])` —
  `@Transactional(MANDATORY)`, `DELETE` + `INSERT` по `(scope, entity_id)` (I-13).
- `JdbcEmbeddingRepository.vecToBlob(float[])` — little-endian, 768 × 4 байта,
  `IllegalArgumentException` при неверной длине.
- `services/EmbeddingService.embed(String)` — 768, fail-fast при иной размерности;
  `indexSummary(summaryId, content)` — вызывается из `SummaryService.persistSessionSummary` в той же
  транзакции.
- `RemembrancerProperties` — модель эмбеддинга берётся из Spring AI
  `OllamaEmbeddingProperties` (`spring.ai.ollama.embedding.model`), не из `@Value`.
- **Отсутствует**: чтение/поиск по `vec_embeddings` (методов `find`/`search` нет), а также
  `delete(scope, entityId)` — добавляется в `04-01`.

### 2. Задачи

1. **Инвариантность записи** — уже выполнено в `02-02`/`02-03`; в этом шаге добавить
   **проверку согласованности** на старте и по требованию.

   Вся логика — в `services/EmbeddingIndexService` (`@Service @Slf4j @RequiredArgsConstructor`),
   SQL остаётся в портах `storage` (ENGINEERING §1 — сервис не пишет SQL):
   ```java
   // storage/EmbeddingRepository
   long countByScope(String scope);

   // storage/SummaryRepository
   long countByLevels(java.util.List<String> levels);
   ```
   ```java
   // services/EmbeddingIndexService
   public ConsistencyReport verifyConsistency();  // счётчики + boolean consistent
   public int backfill();                          // число добавленных эмбеддингов
   ```
   `verifyConsistency()` — при расхождении `log.warn` со счётчиками; **не** бросает исключение
   (диагностика не должна валить старт, ENGINEERING §3.4).

2. **Бэкфилл существующих саммари**:
   - в порт `SummaryRepository` добавить выборку неиндексированных:
     ```java
     List<SummaryRow> findWithoutEmbedding();
     ```
   - реализация выборки — `NOT EXISTS` по `vec_embeddings`. Это единственное место, где SQL
     `summaries` ссылается на векторную таблицу: предикат принадлежит выборке саммари, поэтому
     он живёт в `JdbcSummaryRepository`, а не в `JdbcEmbeddingRepository`;
   - `services/EmbeddingIndexService.backfill()`: для каждой найденной строки вектор считается
     **вне** транзакции и вне `ConcurrencyGuard` (вызов модели — дорогая внешняя операция):
     `embeddingService.embed(...)`, затем короткая транзакция
     `embeddingService.storeSummaryEmbedding(id, vector)` под `concurrencyGuard.withWriteLock`
     (по одной транзакции на запись — не гигантская транзакция на весь бэкфилл, иначе
     заблокируется единственный writer);
   - `log.info("Бэкфилл эмбеддингов: {} записей", n)`; ошибка LLM пробрасывается
     (D-FAIL-FAST, без молчаливого пропуска);
   - при пустом результате — `log.debug`, без шума;
   - идемпотентен: повторный запуск вставляет 0 записей.
   - **`config/EmbeddingBackfillRunner`** — тонкий `ApplicationRunner`-делегат (ENGINEERING §2:
     `config/` — инфраструктура без бизнес-логики): только вызов
     `embeddingIndexService.verifyConsistency()` + `embeddingIndexService.backfill()` с
     `log.error` при сбое. Никаких SQL, транзакций и `withWriteLock` в `config/`.

3. **Порт чтения** — добавить в `EmbeddingRepository` (необходим для `04-05`).
   Репозиторий отдаёт **сырое** косинусное расстояние; семантика ранжирования остаётся в сервисе:
   ```java
   /** Сосед в vec0 с сырым косинусным расстоянием (0 — идентичны, 2 — противоположны). */
   record EmbeddingNeighbour(String entityId, double distance) { }

   /** KNN-поиск по vec0: `MATCH` + `k`, фильтр по scope (metadata column). Порядок — по возрастанию distance. */
   List<EmbeddingNeighbour> findNearest(String scope, float[] query, int limit);
   ```
   SQL: `SELECT entity_id, distance FROM vec_embeddings WHERE vector MATCH ? AND k = ? AND scope = ?`;
   `limit` ограничен `[1, 100]`. Синтаксис проверен в `04-00` (`Vec0QuerySyntaxIT`).
   Реализация читает через `@Qualifier("readJdbcTemplate")` (D-READ-POOL-JDBCTEMPLATE): поиск
   не входит в транзакцию.

4. **`services/VectorSearchService`** (`@Service @Slf4j @RequiredArgsConstructor`):
   - `record ScoredEmbedding(String entityId, double score)` — DTO уровня сервиса;
   - `List<ScoredEmbedding> nearestSummaries(String query, int limit)` — `embeddingService.embed(query)`
     + `embeddingRepository.findNearest("summary", vector, limit)`, затем преобразование
     `score = 1 - distance` (диапазон `[-1, 1]`);
   - fail-fast: ошибка эмбеддинга или `vec0` пробрасывается (D-FAIL-FAST);
   - логирование — DEBUG (частый вызов из `/search`).

5. **Диагностика** — `StartupChecker` **не трогаем**: проверка `vec_version()` там уже есть
   (`SQLITE_VEC`), а расхождение счётчиков — WARNING, не критичный пункт pre-flight.

### 3. Критерий завершения

```bash
./gradlew build
# SUCCESS: EmbeddingIndexServiceTest, EmbeddingBackfillRunnerTest, VectorSearchServiceTest
```

```bash
grep -rn "vec_embeddings" src/main/java/kavalex/remembrancer/ \
  | grep -v "JdbcEmbeddingRepository" | grep -v "JdbcSummaryRepository"
# пусто — SQL живёт только в адаптерах storage: JdbcEmbeddingRepository
# (upsert/delete/findNearest/countByScope/indexedEntityIds) и JdbcSummaryRepository
# (anti-join findWithoutEmbedding)

grep -n "transactionTemplate\|withWriteLock\|SELECT" src/main/java/kavalex/remembrancer/config/EmbeddingBackfillRunner.java
# пусто — раннер только делегирует в EmbeddingIndexService
```

**Тесты:**
- `EmbeddingIndexServiceTest` (IT, реальный SQLite + заглушка `EmbeddingModel`):
  - пустая БД → `verifyConsistency()` без WARN;
  - 2 L1-саммари без эмбеддингов → после `backfill()` в `vec_embeddings` 2 строки, повторный вызов
    добавляет 0 (идемпотентность);
  - искусственное расхождение (удалить строку из `vec_embeddings`) → `verifyConsistency()` логирует
    WARN, исключения нет.
- `EmbeddingBackfillRunnerTest` (unit): раннер вызывает `verifyConsistency()` и `backfill()`;
  исключение из `backfill()` не пробрасывается наружу (только `log.error`).
- `VectorSearchServiceTest` (mock `EmbeddingRepository`): `nearestSummaries` передаёт `scope="summary"`,
  ограничивает `limit`; ошибка эмбеддинга пробрасывается.
- `JdbcEmbeddingRepositoryTest` (IT): `findNearest` возвращает ближайший вектор первым и
  **сырое** `distance` (проверка, что `1 - distance` не применяется в репозитории);
  `countByScope` считает только строки своего scope.

**Ручная проверка (dev):** `SELECT COUNT(*) FROM vec_embeddings WHERE scope='summary'` совпадает
с `SELECT COUNT(*) FROM summaries WHERE level IN ('L1','L2')` (I-16).

### 4. Что НЕ делается

- Поиск по знаниям/артефактам (`scope='knowledge'`/`'artifact'`) — Phase 5.
- RRF и `/search` — `04-05`.
- Пересборка по команде — `04-06`.
- Повторное изменение схемы `vec_embeddings` — она приведена к рабочему виду в `04-00`
  (D-VEC-SCOPE-METADATA); дальнейшие изменения запрещены (D-VEC0-ALTER-DESTRUCTIVE).
- Хранение эмбеддингов в `topics.embedding` — отдельная итерация
  [`phase-04-embedding-router`](../phase-04-embedding-router/README.md).
- Кеширование результатов поиска.

### 5. Примечания

- **Почему не Spring AI `VectorStore`**: в Spring AI 2.0.1 нет `VectorStore` для `sqlite-vec`;
  кастомная реализация дублировала бы тот же SQL, обходила `ConcurrencyGuard`/single-writer и не
  давала бы RRF поверх FTS5 + vec0 (см. аудит фазы 03).
- **Транзакция на запись, а не на весь бэкфилл** — иначе долгая блокировка writer-pool
  (`maxPoolSize=1`, D-CONCURRENCY) остановит UI-запись.
- **`1 - distance`**: `vec0 ... distance_metric=cosine` возвращает косинусное расстояние
  (`0` — идентичны, `2` — противоположны); similarity = `1 - distance` приводится к `[-1, 1]`
  в сервисе, чтобы слой хранения не знал семантики ранжирования.

## Связанные шаги

- **Предыдущий:** `04-03`.
- **Следующий:** `04-05`.
- **Разблокирует:** `/search`, `/reindex`.
