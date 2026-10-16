# 02-03. `EmbeddingService` + `nomic-embed-text` → запись в `vec_embeddings` (`scope='summary'`) в той же транзакции

## Мета

| Поле | Значение |
|---|---|
| Шаг | `02-03` |
| Фаза | Phase 2 — Суммаризация |
| Сложность | средняя |
| Обязательность | обязательный |
| Зависит от | `02-02` (`SummaryService`, `SummaryRepository`), `00-03`/`00-04`/`00-05` (sqlite-vec, схема `vec_embeddings`, `ConcurrencyGuard`, writer-pool, `TransactionTemplate`) |
| Разблокирует | `02-04`, `02-05`, `02-06` |

## Цель

Реализовать локальный эмбеддинг (`nomic-embed-text`, 768, D-EMBEDDINGS-LOCAL-ONLY, I-14) и записывать эмбеддинг саммари в `vec_embeddings` (`scope='summary'`, `entity_id = summary_id`) **в той же транзакции** с `INSERT` в `summaries` (FR-S-04, I-16). Upsert — через `DELETE` + `INSERT` по `(scope, entity_id)` (D-VEC-UNIQUE-LOGICAL-KEY, I-13).

**Семантика `vec_embeddings.model`** (согласовано с `DATA_MODEL §3.18`): колонка хранит **идентификатор embedding-модели** (`nomic-embed-text`), а не модели суммаризации. Нужна для будущей миграции (Phase 12, D-VEC0-ALTER-DESTRUCTIVE). Источник значения — `EmbeddingService` (из `spring.ai.ollama.embedding.options.model`); `SummaryService` его не передаёт.

**Финальные сигнатуры Phase 2:** `EmbeddingRepository.upsert(String scope, String entityId, String model, float[] vector)`, `EmbeddingService.embed(String text) → float[]`, `EmbeddingService.indexSummary(String summaryId, String content)`. Точка расширения в `SummaryService.persistSessionSummary` (комментарий из `02-02`) заменяется фактическим вызовом **без правки сигнатуры**.

## Ссылки

**Требования:** FR-S-04, FR-IDX-01, FR-IDX-02, FR-IDX-05, FR-SR-05.
**Решения:** D-EMBEDDINGS-LOCAL-ONLY, D-VEC-UNIQUE-LOGICAL-KEY, D-VEC-EMBEDDINGS-ONE-TABLE, D-SQLITE-VEC-EXTENSION, D-ALL-IN-SQLITE, D-VEC0-ALTER-DESTRUCTIVE (миграция — Phase 12).
**Инварианты:** I-13, I-14, I-16, I-18.
**Разделы:** `DATA_MODEL §3.18`; `ARCHITECTURE §18`, `§19.25`; `WORKFLOWS §4.2 WF-2` (шаг 7), `§24 WF-22` (шаги 1–2); `ENGINEERING §1`, `§4`.

---

## Содержание

### 1. Что уже есть

- `vec_embeddings` создана Flyway (`vec0`, `vector float[768] distance_metric=cosine`, `+scope`, `+entity_id`, `+model`, `+updated_at`); расширение `sqlite-vec` загружено (`SqliteVecDataSource` + `VecExtensionLoader`, `00-03`).
- `application.yml`: `spring.ai.ollama.embedding.options.model: nomic-embed-text` (`00-06`); бин `EmbeddingModel` создаётся автоматически.
- `02-02`: `SummaryService.persistSessionSummary` пишет в `summaries` под `ConcurrencyGuard` + `TransactionTemplate`; содержит точку расширения:
  ```java
  summaryRepository.insert(row);
  // 02-03: embeddingService.indexSummary(row.summaryId(), row.content());
  return row.summaryId();
  ```
- `lombok.config`: `copyableAnnotations += ...Qualifier` (из `02-01`); строки для `@Value` нет.

### 2. Задачи

1. **`lombok.config`** — добавить строку (идемпотентно):
   ```properties
   lombok.copyableAnnotations += org.springframework.beans.factory.annotation.Value
   ```
   Без неё `@Value` на `final`-поле не переносится в параметр конструктора.

2. **`EmbeddingRepository`** (`storage/EmbeddingRepository.java`, `JdbcEmbeddingRepository.java`):
   ```java
   public interface EmbeddingRepository {
       void upsert(String scope, String entityId, String model, float[] vector);
   }
   ```
   `JdbcEmbeddingRepository` — `@Repository` + `@RequiredArgsConstructor` + `JdbcTemplate`; метод с `@Transactional(propagation = Propagation.MANDATORY)`:
   ```java
   jdbcTemplate.update("DELETE FROM vec_embeddings WHERE scope = ? AND entity_id = ?", scope, entityId);
   jdbcTemplate.update("INSERT INTO vec_embeddings (vector, scope, entity_id, model, updated_at) VALUES (?, ?, ?, ?, ?)",
           vecToBlob(vector), scope, entityId, model, Instant.now().toString());
   ```
   `static byte[] vecToBlob(float[] v)` — проверка `v != null && v.length == 768`, `ByteBuffer.allocate(4*768).order(LITTLE_ENDIAN)`, `putFloat`, `array()`.

3. **`EmbeddingService`** (`services/EmbeddingService.java`):
   ```java
   @Service
   @Slf4j
   @RequiredArgsConstructor
   public class EmbeddingService {
       @Value("${spring.ai.ollama.embedding.options.model:nomic-embed-text}")
       private final String embeddingModel;

       private final EmbeddingModel model;
       private final EmbeddingRepository embeddingRepository;

       public float[] embed(String text) { ... }
       @Transactional(propagation = Propagation.MANDATORY)
       public void indexSummary(String summaryId, String content) {
           embeddingRepository.upsert("summary", summaryId, embeddingModel, embed(content));
       }
   }
   ```
   `embed`: пусто/`null` → `IllegalArgumentException`; `model.embed(text).getResult().getOutput()` → `float[]`; длина ≠ 768 → `IllegalStateException` (I-14). Ошибки LLM пробрасываются (D-FAIL-FAST).

4. **`SummaryService`** — добавить зависимость `EmbeddingService embeddingService` (конструктор расширится через `@RequiredArgsConstructor`) и **заменить комментарий** на исполняемый вызов:
   ```java
   summaryRepository.insert(row);
   embeddingService.indexSummary(row.summaryId(), row.content());
   return row.summaryId();
   ```
   Сигнатура `persistSessionSummary(String, SummaryContent)` — не меняется; порядок `INSERT` → `upsert` сохраняется; ошибка embedding откатывает транзакцию целиком.

### 3. Критерий завершения

```bash
./gradlew build
# SUCCESS; ArchitectureTest, обновлённые SummaryServiceIT/SessionEndServiceIT, новый EmbeddingServiceTest
```

```bash
grep -n "copyableAnnotations" lombok.config
# строки ...Qualifier и ...Value

grep -n "public void indexSummary" src/main/java/kavalex/remembrancer/services/EmbeddingService.java
# (String summaryId, String content)

grep -n "embeddingService.indexSummary" src/main/java/kavalex/remembrancer/services/SummaryService.java
# embeddingService.indexSummary(row.summaryId(), row.content())  — без row.model()
```

**Ручная проверка (dev, реальная LLM):** `ollama pull nomic-embed-text && ./gradlew run`, завершить непустую сессию:
```bash
sqlite3 ~/.remembrancer/remembrancer.db \
  "SELECT scope, entity_id, model, length(vector) FROM vec_embeddings WHERE scope='summary';"
```
Ожидание: 1 строка; `scope='summary'`; `entity_id` = `summaries.summary_id`; **`model='nomic-embed-text'`**; `length(vector) = 3072`.

**Тесты:**
- `EmbeddingServiceTest` (unit): `vecToBlob` для 768 → 3072 байт; для неверной длины — `IllegalArgumentException`; `embed(null/blank)` → `IllegalArgumentException`; `embed` с mock `EmbeddingModel` длиной ≠ 768 → `IllegalStateException`; `indexSummary` передаёт в `upsert` `model = nomic-embed-text`.
- `SummaryServiceIT` (`@SpringBootTest`, `@MockitoBean EmbeddingModel`): после `endActiveSession(...)` — 1 строка в `summaries`, 1 в `vec_embeddings` с ожидаемыми полями.
- `SessionEndServiceIT` — добавить `@MockitoBean EmbeddingService` (или `EmbeddingModel`).

### 4. Что НЕ делается

- `/reindex`, индексация `knowledge`/`artifact`, миграция `vec0`, RRF — Phase 4/5/12.
- `@Tool` для эмбеддинга; логирование `content`/`vec`; изменение сигнатуры `persistSessionSummary`.
- Изменение `SummaryRow`, `SummaryContent`, `SessionEndOutcome`, `endActiveSession` (`02-02`), `SummaryContent`/`SummarizationService` (`02-01`).
- Обращение `EmbeddingService` к `SummaryService` (инкапсуляция).

### 5. Примечания

- **`sqlite-vec` BLOB** — float32 little-endian; при расхождении (big-endian) исправить `vecToBlob`.
- **`@Transactional(MANDATORY)`** на `indexSummary` и `upsert` — защита от вызова вне транзакции `persistSessionSummary` (I-16).
- **Ошибка embedding откатывает транзакцию** — саммари не создаётся, FTS-триггеры откатываются; корректно: либо всё, либо ничего.
- **API `EmbeddingModel.embed(...)`** — в Spring AI 2.0.1 проверить фактическую сигнатуру (`float[]` vs `EmbeddingResponse.getResult().getOutput()`); адаптировать вызов, сохранив возврат `float[768]`.
- **`lombok.config`** — вторая строка (`@Value`) вводится здесь, первый потребитель — `EmbeddingService`; правило идемпотентно.

---

## Связанные шаги

- **Предыдущий:** `02-02-summary-storage.md` — точка расширения в `SummaryService.persistSessionSummary` с финальной сигнатурой `indexSummary(row.summaryId(), row.content())`.
- **Следующий:** `02-04-greeting.md` — приветствие после сессии (вводит `SummarySnippets`).
- **Разблокирует:** `02-05`, `02-06`.