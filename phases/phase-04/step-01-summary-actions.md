# 04-01. Кнопки «Удалить» и «Перепривязать» для саммари

## Мета

| Поле | Значение |
|---|---|
| Шаг | `04-01` |
| Фаза | Phase 4 — Управление саммари и векторный поиск |
| Сложность | средняя |
| Обязательность | обязательный |
| Зависит от | `02-05` (`SummaryService.findDetail`, `SummaryView.showDetail`), `02-03` (`EmbeddingService.indexSummary`, `ConcurrencyGuard`), `03-04` (`TopicRepository.findActive`) |
| Разблокирует | `04-02` (перегенерация использует те же операции записи), `04-06` (`/reindex` пересобирает то, что удалено/перепривязано) |

## Цель

Дать пользователю удалять саммари и менять его привязку к теме (FR-M-05, FR-M-08), не оставляя
мусора в `vec_embeddings` и не ломая FTS5.

## Ссылки

**Требования:** FR-M-05, FR-M-08, FR-IDX-05.
**Решения:** D-VEC-UNIQUE-LOGICAL-KEY, D-ALL-IN-SQLITE, D-CONCURRENCY, D-FAIL-FAST.
**Инварианты:** I-13, I-16, I-18, I-20.
**Разделы:** `ARCHITECTURE §6`, `§19.10`; `ENGINEERING §1`, `§3.5`, `§4`; `WORKFLOWS §WF-8`; `DATA_MODEL §3.3`, `§3.18`.

---

## Содержание

### 1. Что уже есть

- `storage/SummaryRepository` — **только** `insert(SummaryRow)`, `findById(String)`,
  `findRecent(int)`. Методов удаления/обновления/выборки по теме **нет**.
- `storage/JdbcSummaryRepository` — `COLUMNS`-константа, `SUMMARY_ROW_MAPPER`,
  `SELECT_PREFIX`; FTS5 синхронизируется триггерами `summaries_ai`/`summaries_ad`/`summaries_au`
  (I-18) — ручной пересборки индекса при `DELETE` **не требуется**.
- `storage/EmbeddingRepository` — только `upsert(scope, entityId, model, float[])`
  (`@Transactional(MANDATORY)`, `DELETE` + `INSERT`). Метода удаления **нет**.
- `services/SummaryService` — `persistSessionSummary`, `recentSummaries`, `findDetail`,
  `toRef`/`toDetail`; пишет через `concurrencyGuard.withWriteLock(...)` +
  `transactionTemplate.execute(...)`, `@Lazy EmbeddingService`.
- `storage/TopicRepository.findActive()` — источник списка тем для «Перепривязать».
- `ui/SummaryView` — `ListView<SummaryRef>`, `showDetail`, `refresh()`; кнопок действий **нет**.
- `services/ConcurrencyGuard.withWriteLock(...)` — единственная разрешённая точка записи (D-CONCURRENCY).

### 2. Задачи

1. **Расширить порт `SummaryRepository`** (без изменения существующих сигнатур):
   ```java
   void deleteById(String summaryId);

   /** UPDATE topic_id; null = «Без темы». Возвращает число изменённых строк. */
   int updateTopicId(String summaryId, String topicId);

   List<SummaryRow> findByTopic(String topicId, int limit);
   ```
   `deleteById` — `DELETE FROM summaries WHERE summary_id = ?`; триггер `summaries_ad`
   сам чистит FTS5 (I-18). `updateTopicId` — `UPDATE summaries SET topic_id = ? WHERE summary_id = ?`
   (триггер `summaries_au` обновляет FTS5, даже если содержимое не менялось).

2. **Расширить порт `EmbeddingRepository`**:
   ```java
   void delete(String scope, String entityId);
   ```
   `DELETE FROM vec_embeddings WHERE scope = ? AND entity_id = ?` — `@Transactional(MANDATORY)`,
   как у `upsert` (I-13).

   Точка записи остаётся **одна** — `services/EmbeddingService` (как `indexSummary`):
   ```java
   /** Удаляет эмбеддинг саммари; только внутри транзакции записи. */
   @Transactional(propagation = Propagation.MANDATORY)
   public void deleteSummaryEmbedding(String summaryId) {
       embeddingRepository.delete("summary", summaryId);
   }
   ```
   `SummaryService` не получает зависимость на `EmbeddingRepository` (иначе запись в
   `vec_embeddings` шла бы мимо сервиса эмбеддингов).

3. **`services/SummaryService`** — две операции, обе под `withWriteLock` + `TransactionTemplate`
   (порядок операций **не семантичен**: обе идут в одной транзакции, откат восстанавливает обе
   таблицы; см. «Примечания»):
   - `deleteSummary(String summaryId)` → `embeddingService.deleteSummaryEmbedding(summaryId)` +
     `summaryRepository.deleteById(summaryId)`; `log.info("Саммари удалено: {}", summaryId)`;
     архив сессии **не трогается** (FR-M-08).
   - `reassignSummary(String summaryId, String topicId)` → проверка `topicRepository.findById(topicId)`
     при `topicId != null` (иначе `IllegalArgumentException` → `D-FAIL-FAST`);
     `summaryRepository.updateTopicId(...)`; `0` изменённых строк → `EmptyResultDataAccessException`.
     Эмбеддинг **не пересчитывается** (текст саммари не изменился), `updated_at` не меняется.
   - Оба метода бросают наружу `RuntimeException` — UI показывает ошибку, без fallback
     (D-FAIL-FAST). Логирование — INFO на успех, ERROR на сбой.

4. **`ui/SummaryView`** — панель действий под списком:
   - кнопка «Удалить» → `Alert(CONFIRMATION)` → `executor.execute(() -> summaryService.deleteSummary(id))`
     → `Platform.runLater(refresh + clearDetail)`;
   - кнопка «Перепривязать» → `ChoiceDialog<String>` со списком `topicUiService.activeTopics()`
     плюс пункт «Без темы» (`null`) → `reassignSummary` → `Platform.runLater(refresh + showTopicOf(id))`;
   - кнопки disabled, пока не выбран элемент (`listView.getSelectionModel().selectedItemProperty()`);
   - все обращения к сервисам — **на `chatExecutor`**, обновление UI — только `Platform.runLater`
     (ENGINEERING §3.5); инъекция `@Qualifier("chatExecutor") TaskExecutor` и `I18n`.

5. **`ui/SummaryView` не должен знать о `storage`** — работает только с `SummaryService`,
   `TopicUiService` и DTO `SummaryDetail`/`TopicSummary` (граница `ui ∤ storage`, ArchUnit).

6. **i18n** — ключи в `messages.properties`, `messages_ru.properties`, `messages_en.properties`:
   `summary.delete`, `summary.delete.confirm`, `summary.reassign`, `summary.reassign.none`,
   `summary.delete.error`, `summary.reassign.error`. Пользовательских строк в коде нет (FR-I18N-01).

7. **Обновление агрегатов UI** — после удаления/перепривязки `SummaryView.refresh()` и
   `TopicTreeView.refresh()` перезапрашивают данные; никакого локального кеша счётчиков нет.

### 3. Критерий завершения

```bash
./gradlew build
# SUCCESS: ArchitectureTest (ui ∤ storage), новые тесты
```

```bash
grep -n "EmbeddingRepository\|vec_embeddings" src/main/java/kavalex/remembrancer/services/SummaryService.java
# пусто — запись/удаление эмбеддингов только через EmbeddingService
```

**Тесты:**
- `SummaryServiceTest` (unit, mocks): `deleteSummary` вызывает `embeddingService.deleteSummaryEmbedding(id)`
  и `summaryRepository.deleteById(id)` в одной транзакции (`verify(transactionTemplate).execute(any())`;
  `InOrder` **не** проверяется — порядок внутри транзакции не важен);
  `reassignSummary(id, null)` → `updateTopicId(id, null)`, эмбеддинг не трогается;
  `reassignSummary(id, "unknown")` → `IllegalArgumentException`, запись не тронута;
  `updateTopicId` вернул `0` → `EmptyResultDataAccessException`; сбой репозитория пробрасывается.
- `SummaryServiceIT` (реальный SQLite): insert → delete → `findById` пуст, `SELECT COUNT(*) FROM
  summaries_fts WHERE summary_id = ?` = 0 (I-18), `vec_embeddings` пуст (I-13);
  insert → reassign → `topic_id` изменился, число строк в `vec_embeddings` не изменилось.

**Ручная проверка (dev):** удалить саммари → исчезло из списка; `/search` больше его не находит;
перепривязать на другую тему → в дереве темы оно появилось.

### 4. Что НЕ делается

- Кнопка «В редактор» (`MarkdownEditorDialog`, `EditService`) — Phase 5 (`05-09`, FR-M-04).
- Перегенерация — `04-02`.
- Мягкое удаление / корзина: удаление физическое (`DELETE`), архивы сессий не трогаются (FR-M-08).
- Пересчёт эмбеддинга при перепривязке (текст не изменился).
- Экран обработки архива — `04-03`.
- Изменение схемы БД: миграций нет.

### 5. Примечания

- **Порядок удаления нейтрален**: `vec_embeddings` и `summaries` удаляются внутри одного
  `transactionTemplate.execute(...)`, поэтому откат восстанавливает обе таблицы при любом порядке.
  Порядок в коде — «сначала эмбеддинг, потом саммари» — выбран по читаемости (удаляем зависимую
  запись первой) и не влияет на I-16: инвариант проверяется на согласованном состоянии БД, а не
  внутри транзакции.
- **`@Transactional(MANDATORY)`** у `EmbeddingRepository.delete` — напоминание, что вызывать его
  можно только внутри транзакции (как `upsert`).
- **FTS5**: триггеры уже покрывают `DELETE`/`UPDATE`; ручной `INSERT INTO summaries_fts(...)`
  запрещён — внешний контент-табличный режим (I-18).
- **Read-pool**: `SummaryRepository.findById`/`findRecent` уже читают через `readJdbcTemplate`
  (`04-00`, D-READ-POOL-JDBCTEMPLATE). Новые методы удаления/перепривязки — **write**-операции,
  они идут через `jdbcTemplate` внутри `transactionTemplate`; читать внутри транзакции можно только
  writer-шаблоном.

## Связанные шаги

- **Предыдущий:** `02-06`.
- **Следующий:** `04-02`.
- **Разблокирует:** `04-06` (`/reindex` пересобирает изменённое), Phase 5 (редактор).
