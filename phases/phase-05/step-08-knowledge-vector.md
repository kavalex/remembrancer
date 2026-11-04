# 05-08. Индексация знаний в `vec_embeddings` и расширение переиндексации

## Мета

| Поле | Значение |
|---|---|
| Шаг | `05-08` |
| Фаза | Phase 5 — Артефакты, знания, promotion, UI-редактор |
| Сложность | средняя |
| Обязательность | обязательный |
| Зависит от | `05-03` (`KnowledgeService`), `05-04` (инициализация), `05-07` (promotion), `05-02` (образец индексации артефактов), `04-06` (`ReindexService`) |
| Разблокирует | `05-09` (редактор пересчитывает эмбеддинг знания), Phase 6 (`/search` по знаниям с 📚) |

## Цель

Включить знания в векторный поиск (`scope='knowledge'`, I-17) с той же дисциплиной, что у
саммари и артефактов, и расширить `/reindex` на оглавление знаний (D-F4, FR-IDX-04, WF-22).

## Ссылки

**Требования:** FR-K-08, FR-IDX-01, FR-IDX-03, FR-IDX-04.
**Решения:** D-F4, D-VEC-EMBEDDINGS-ONE-TABLE, D-VEC-UNIQUE-LOGICAL-KEY, D-VEC-SCOPE-METADATA,
D-D5, D-READ-POOL-JDBCTEMPLATE, D-CONCURRENCY, D-FAIL-FAST.
**Инварианты:** I-13, I-17, I-19.
**Разделы:** `ARCHITECTURE §6`; `DATA_MODEL §3.6`, `§3.18`; `WORKFLOWS §WF-22`; `ENGINEERING §1`.

---

## Содержание

### 1. Что уже есть

- `services/EmbeddingService`: `SUMMARY_SCOPE`, `ARTIFACT_SCOPE`, `KNOWLEDGE_SCOPE` (объявлены в
  `05-02`), `embed(...)`, `@Transactional(MANDATORY)` `indexSummary`/`deleteSummaryEmbedding`/
  `storeSummaryEmbedding`/`indexArtifact`/`deleteArtifactEmbedding`/`storeArtifactEmbedding`.
- `storage/EmbeddingRepository` — `upsert`, `delete`, `findNearest`, `countByScope`.
- `services/EmbeddingIndexService` (`04-04` + `05-02`): `verifyConsistency()` (саммари),
  `backfill()`, `verifyArtifacts()`, `backfillArtifacts()`.
- `storage/KnowledgeRepository` (`05-03`): `countAll`, `findAll`, `findById`.
- `services/ReindexService` (`04-06`): `ReindexReport(int ftsRebuilt, int embeddingsBackfilled)`,
  `reindex()` = FTS rebuild под writer-lock + `embeddingIndexService.backfill()`.
- `services/VectorSearchService` — `nearest(scope, query, limit)` (обобщён в `05-02`),
  `nearestSummaries`, `nearestArtifacts`.
- `services/SearchService` — каналы `summary` (RRF) и `artifact` (cosine), `KIND_PRIORITY`
  уже содержит `knowledge` на первом месте.

### 2. Задачи

1. **`storage/KnowledgeRepository`** — выборки для индексации:
   ```java
   List<KnowledgeRow> findWithoutEmbedding();
   ```
   Реализация по образцу `SummaryRepository.findWithoutEmbedding` (`04-04`):
   ```sql
   SELECT <COLUMNS> FROM knowledge k
   WHERE NOT EXISTS (SELECT 1 FROM vec_embeddings v
                     WHERE v.scope = 'knowledge' AND v.entity_id = k.knowledge_id)
   ORDER BY k.updated, k.knowledge_id
   ```
   Единственное место, где порт знаний знает про `vec_embeddings`, — как у саммари;
   это предикат отбора, а не чтение векторов (комментарий в javadoc, как в `04-04`).

2. **`services/EmbeddingService`** — методы записи знания:
   ```java
   @Transactional(propagation = Propagation.MANDATORY)
   public void indexKnowledge(String knowledgeId, String content);

   @Transactional(propagation = Propagation.MANDATORY)
   public void deleteKnowledgeEmbedding(String knowledgeId);

   @Transactional(propagation = Propagation.MANDATORY)
   public void storeKnowledgeEmbedding(String knowledgeId, float[] vector);
   ```
   Текст для эмбеддинга — `indexText(row)`:
   ```java
   static String indexText(KnowledgeRow row) {
       return row.content().isBlank()
               ? row.displayName()
               : row.displayName() + "\n\n" + row.content();
   }
   ```
   Название участвует в семантике (как у артефакта). **Вырожденный случай обязателен:**
   знание-каркас после `/knowledge add` имеет `content = ""` (легальное состояние, `05-03`),
   а `EmbeddingService.embed` бросает `IllegalArgumentException` на `isBlank()`-тексте —
   `displayName + "\n\n"` тоже `isBlank()`. Поэтому для пустого `content` индексируется
   только `displayName`: каждая строка знания получает ровно один вектор, I-17 выполняется
   буквально, а `verifyKnowledge()`/`backfillKnowledge()` не требуют спецслучая и не падают
   на каркасах. Метод принимает уже склеенный текст, поэтому вызывающий (сервис знаний)
   отвечает за формат.

3. **`services/KnowledgeService`** — индексация в тех же транзакциях, что и запись:
   - `create(...)`: `insert` + `indexKnowledge(id, indexText(row))` — одна транзакция (I-17);
   - `promoteFromArtifact(...)` (`05-07`): добавить `indexKnowledge(...)` в существующую
     транзакцию (закрывает отложенный инвариант, см. `05-07` §5);
   - `updateContent(...)`: `updateContent` репозитория + `indexKnowledge(...)` — пересчёт
     при правке (FR-EDIT-05);
   - `delete(...)` — `deleteKnowledgeEmbedding` + `deleteById` в одной транзакции.
     Метод появляется здесь (не в `05-09`): инвариант I-17 требует, чтобы удаление знания
     и его вектора были атомарны, а UI-редактор только вызывает готовый метод;
   - `refreshSelf()` (`05-04`) — после `updateContent` пересчёт эмбеддинга.
   **Важно:** `embed(...)` — сетевой вызов Ollama; держать его внутри транзакции writer-lock
   нельзя (блокировка единственного writer на время HTTP). Решение — как в
   `EmbeddingIndexService.backfill`: считать вектор **до** `withWriteLock`, а в транзакции
   только `storeKnowledgeEmbedding`. Для `create`/`updateContent` это означает:
   ```java
   String text = indexText(...);
   float[] vector = embeddingService.embed(text);            // вне lock
   concurrencyGuard.withWriteLock(() -> transactionTemplate.execute(s -> {
       knowledgeRepository.insert(row);
       embeddingService.storeKnowledgeEmbedding(row.knowledgeId(), vector);
       return row.knowledgeId();
   }));
   ```
   Это отступление от буквального «index в той же транзакции» (I-17), но сохраняет смысл
   инварианта: запись сущности и её вектор фиксируются атомарно. Обоснование обязательно
   в javadoc и в `ralph/DECISIONS.md`.

4. **`services/EmbeddingIndexService`** — третий вид:
   ```java
   public ConsistencyReport verifyKnowledge();
   public int backfillKnowledge();
   ```
   `backfillKnowledge()` — `embed(...)` вне lock, затем короткая транзакция
   `storeKnowledgeEmbedding`; счётчик и `log.info`.

5. **`services/ReindexService`** — расширить отчёт и охват (D-F4):
   ```java
   public record ReindexReport(int ftsRebuilt, int embeddingsBackfilled,
                               int knowledgeBackfilled) {}
   ```
   `reindex()` = writer-lock транзакция с `rebuildSearchIndex()` → `backfill()` (саммари) →
   `backfillArtifacts()` → `backfillKnowledge()`. Порядок не семантичен (разные scope),
   но фиксируется ради читаемости; каждый шаг идёт своей короткой транзакцией.
   `log.info("Переиндексация: FTS={}, саммари+{}, артефакты+{}, знания+{}", ...)`.
   Обновить `ChatCommandHandler.handleReindexCommand()` — сообщение
   `i18n.get("reindex.done", report.ftsRebuilt(), report.embeddingsBackfilled(),
   report.knowledgeBackfilled())` и ключ `reindex.done` во всех трёх бандлах
   (`Переиндексировано: FTS {0}, эмбеддингов саммари/артефактов {1}, знаний {2}`).

6. **`config/EmbeddingBackfillRunner`** — третий этап: `verifyKnowledge()` +
   `backfillKnowledge()` в том же `try/catch` (диагностика не валит старт).

7. **`services/SearchService`** — канал знаний:
   ```java
   List<VectorSearchService.ScoredEmbedding> knowledgeHits =
           vectorSearchService.nearestKnowledge(query, RRF_DEPTH);
   ```
   Cosine (D-D5) даёт **порядок внутри вида**, а в общий fused score идёт тот же
   RRF-вклад `1.0 / (RRF_K + rank + 1)`, что и для саммари — см. `05-02` п. 6 и
   `phases/phase-04/step-05-search.md` §5. Сырое cosine-расстояние в score **не**
   подставляется: его шкала `[0.5, 0.9]` несопоставима с RRF-вкладом `[0.016, 0.033]`,
   и знание оказывалось бы выше саммари всегда, а не только при равном score.
   Приоритет `knowledge` выше `summary` и `artifact` реализуется тай-брейкером
   `KIND_PRIORITY` (I-19 — уже в этом порядке). Заголовок результата —
   `displayName` знания (не обрезка контента): у знаний есть имя, в отличие от саммари.
   Сниппет — `SummarySnippets.snippet(content)`, а при пустом результате (знание-каркас
   без содержимого) — `displayName`: иначе `/search` печатал бы `📚 <дата> — ` и ничего
   после тире.
   Отсутствующие id отбрасываются пакетной загрузкой `KnowledgeRepository.findByIds(...)`.

### 3. Критерий завершения

```bash
./gradlew build
# SUCCESS: ArchitectureTest, новые тесты
```

```bash
grep -rn "embeddingService.embed" src/main/java/kavalex/remembrancer/services/KnowledgeService.java
# только ВНЕ withWriteLock — проверяется чтением, не grep'ом; в критерии фиксируется тестом
```

```bash
grep -n "knowledgeBackfilled" src/main/java/kavalex/remembrancer/services/ReindexService.java
# поле отчёта присутствует
```

**Тесты:**
- `KnowledgeServiceTest` (расширить): `create` вызывает `embed(...)` **до**
  `concurrencyGuard.withWriteLock(...)` (`InOrder` на этих двух вызовах — единственное
  место в фазе, где порядок важен); `storeKnowledgeEmbedding` вызывается внутри транзакции;
  `updateContent` пересчитывает эмбеддинг; `delete` удаляет вектор и строку в одной транзакции.
  Отдельный кейс: `create` с `content = ""` индексирует `displayName` (не `displayName + "\n\n"`),
  `embed(...)` не получает blank-текст и не бросает исключение.
- `KnowledgeVectorIT` (реальный SQLite + мок `EmbeddingModel`): `create` → одна строка
  `vec_embeddings` со `scope='knowledge'`, `entity_id = knowledge_id` (I-17);
  `create` с пустым `content` тоже даёт ровно один вектор (каркас после `/knowledge add`);
  инициализация (`05-04`) создаёт 4 знания → 4 вектора сразу (без `backfillKnowledge`:
  шаблоны непустые) и `verifyKnowledge()` → `consistent = true`;
  `promoteFromArtifact` → вектор есть сразу (инвариант `05-07` закрыт);
  `updateContent` не увеличивает число строк (upsert по логическому ключу, D-VEC-UNIQUE-LOGICAL-KEY).
- `ReindexServiceIT` (расширить): отчёт содержит три счётчика; второй вызов даёт нули по
  эмбеддингам и `ftsRebuilt = 1`.
- `SearchServiceTest` (расширить): знание попадает в выдачу с маркером `📚`;
  при равном score знание выше саммари и артефакта (I-19); у знания-каркаса (пустой
  `content`) сниппет равен `displayName`, а не пустой строке.
- `EmbeddingBackfillRunnerTest` (расширить): расхождение по знаниям вызывает
  `backfillKnowledge()`.

**Ручная проверка (dev):** `/reindex` сообщает три числа; `/search` находит знание и
помечает его 📚; правка знания через `/edit knowledge <id>` (после `05-09`) меняет
результат поиска.

### 4. Что НЕ делается

- UI-редактор знаний — `05-09`.
- FTS5 для знаний — знаний в `summaries_fts` нет, отдельная FTS-таблица не создаётся
  (D-D5: знания ищутся чистым cosine).
- Изменение схемы `vec_embeddings` — не требуется.
- Версионирование эмбеддингов и переиндексация при смене модели — вне фазы.
- Пакетная индексация при `refresh all` за пределами `reindex` — `refresh all` пересчитывает
  и эмбеддинг через `updateContent`, отдельный проход `backfillKnowledge` не нужен.

### 5. Примечания

- **Почему `embed` вне транзакции.** Writer-pool — один коннект (D-CONCURRENCY); держать
  его на время HTTP-запроса в Ollama (сотни миллисекунд) означало бы остановить все записи
  приложения. Инвариант I-17 сохраняется: сущность и вектор фиксируются атомарно, а
  вычисление вектора — идемпотентная подготовка.
- **`storeKnowledgeEmbedding` отдельно от `indexKnowledge`.** Ровно для этого сценария:
  `indexKnowledge` (embed + upsert) удобен в тестах и для бэкфилла «под ключ»,
  `storeKnowledgeEmbedding` — когда вектор уже посчитан. Та же пара есть у саммари и артефактов.
- **Три счётчика в `ReindexReport`.** Пользователю нужно понимать, что именно
  восстановилось; складывать саммари и знания в одно число — терять диагностику.
- **`nearestKnowledge`** добавляется в `VectorSearchService` как тонкая обёртка над
  `nearest(KNOWLEDGE_SCOPE, ...)` — без дублирования логики.
- **Заголовок знания — `displayName`**, а не фрагмент контента: в отличие от саммари,
  у знания есть человекочитаемое имя, и оно точнее для списка результатов.
- **Знание-каркас индексируется по имени.** `/knowledge add` создаёт запись с пустым
  `content` и сразу открывает редактор (WF-17); до первой правки её текст для эмбеддинга —
  `displayName`. Альтернатива «не индексировать, пока нет содержимого» отклонена: она даёт
  постоянное расхождение `countAll()` vs `countByScope('knowledge')` (WARN на каждом старте
  в `EmbeddingBackfillRunner`), требует фильтра `TRIM(content) <> ''` в `findWithoutEmbedding`
  и делает I-17 невыполнимым для части строк. Индексирование по имени держит инвариант
  буквальным и не создаёт шума: каркас — одна запись на пользовательское действие.

## Связанные шаги

- **Предыдущий:** `05-07`.
- **Следующий:** `05-09`.
- **Разблокирует:** `05-09`, Phase 6.
