# 04-05. `/search` — RRF (FTS5 + vector), `@Tool searchMemory` и `@Tool searchTopicMemory`

## Мета

| Поле | Значение |
|---|---|
| Шаг | `04-05` |
| Фаза | Phase 4 — Управление саммари и векторный поиск |
| Сложность | средняя |
| Обязательность | обязательный |
| Зависит от | `04-04` (`VectorSearchService`, `EmbeddingRepository.findNearest` → `EmbeddingNeighbour`), `02-06` (`DialogToolProvider`, `RetrievalService`), `04-01` (`findByTopic`) |
| Разблокирует | Phase 5 (поиск по знаниям/артефактам), Phase 8 (L3) |

## Цель

Дать семантический поиск по саммари: гибридное ранжирование RRF (FTS5 + вектор), приоритет
knowledge > summary > artifact при равных score (I-19), плюс два `@Tool` для диалоговой LLM
(FR-SR-01..06).

## Ссылки

**Требования:** FR-SR-01, FR-SR-02, FR-SR-03, FR-SR-04, FR-SR-05, FR-SR-06.
**Решения:** D-D5, D-ALL-IN-SQLITE, D-VEC-UNIQUE-LOGICAL-KEY, D-FAIL-FAST.
**Инварианты:** I-13, I-18, I-19.
**Разделы:** `ARCHITECTURE §4`, `§6`, `§19.10`; `ENGINEERING §1`, `§2`; `WORKFLOWS §WF-9`; `DATA_MODEL §3.4`, `§3.18`.

---

## Содержание

### 1. Что уже есть

- `summaries_fts` (FTS5, внешний контент, `summary_id UNINDEXED`, `content`) — синхронизируется
  триггерами (I-18). Поиск: `SELECT summary_id, bm25(summaries_fts) FROM summaries_fts WHERE
  summaries_fts MATCH ? ORDER BY bm25(summaries_fts)`.
- `services/RetrievalService` (`core/`) implements `DialogToolProvider` — `@Tool listSummaries`,
  `@Tool readSummary`; регистрируется в `dialogChatClient` через `.defaultTools(...)`.
- `EmbeddingRepository.upsert`; `findNearest(scope, float[], int)` → `List<EmbeddingNeighbour>`
  (сырое косинусное расстояние) добавляется в `04-04`; `VectorSearchService.nearestSummaries(...)`
  отдаёт уже `ScoredEmbedding(entityId, score)`, где `score = 1 - distance`. Метрический score
  используется **только** для порядка внутри канала и в итоговый `SearchHit.score` не попадает.
- `SummaryService.findDetail`, `SummaryRef`/`SummaryDetail`, `SummarySnippets`.
- `storage/SummaryRepository` — `findById`, `findRecent`, `findByTopic` (`04-01`), `findBySession`
  (`04-03`).
- **Отсутствует**: `SearchService`, RRF, гибридный запрос.

### 2. Задачи

1. **`storage/SummaryRepository`** — добавить FTS-поиск:
   ```java
   /** FTS5-поиск; возвращает id в порядке релевантности. */
   List<String> searchIds(String query, int limit);
   ```
   Реализация — `MATCH ?` по `summaries_fts`, `ORDER BY bm25(summaries_fts), summary_id LIMIT ?`.
   Экранирование: пользовательский ввод передаётся как **значение параметра**, не конкатенируется в
   SQL (инъекций нет); FTS-синтаксис (`AND`/`OR`/`NEAR`) — допустим, но при `SQLITE_ERROR` от
   невалидного выражения пробрасываем `RuntimeException` (D-FAIL-FAST, без тихого `LIKE`-фолбэка).

2. **`services/SearchService`** (`@Service @Slf4j @RequiredArgsConstructor`):
   ```java
   public record SearchHit(String kind, String entityId, String title, String snippet,
                           Instant created, double score) {
       public String marker() { ... }   // 📚 knowledge / 📄 artifact / 📝 summary
   }
   ```
   - `List<SearchHit> search(String query, int limit)`:
     1. `ftsIds = summaryRepository.searchIds(query, RRF_DEPTH)` — `RRF_DEPTH = 50`;
     2. `vecHits = vectorSearchService.nearestSummaries(query, RRF_DEPTH)`;
     3. RRF: `score(id) = Σ 1 / (k + rank_i)` для каждой выдачи, `k = 60` (стандарт Cormack);
        объединить по `summary_id`. **`SearchHit.score` — всегда RRF-ранг**, а не сырое
        cosine-расстояние: шкалы несопоставимы (`1/61 ≈ 0.016` против `0.5…0.9`), и от того,
        какой величиной заполнять `score`, зависит работоспособность приоритета I-19. Тот же
        принцип применяется в Phase 5 к каналам знаний и артефактов (`05-02` п. 6, `05-08` п. 7):
        cosine даёт порядок внутри вида, в fused score идёт `1 / (k + rank + 1)`;
     4. дедупликация ревизий: если у саммари задан `superseded_by` — оставить только новейшую
        (`findById` → если `supersededBy != null`, отбросить); **уточнение**: обе ревизии остаются в
        индексе (I-16), но выдача показывает актуальную;
     5. сортировка: `score DESC`, затем приоритет `kind` (`knowledge` > `summary` > `artifact`,
        I-19), затем `entityId` — стабильная;
     6. `snippet` — `SummarySnippets.snippet(content)`; `title` — первые ~80 символов либо дата.
   - `List<SearchHit> searchInTopic(String topicId, String query, int limit)` — те же шаги, но
     кандидаты ограничены `summaryRepository.findByTopic(topicId, ...)` (FR-SR-02: scope «в теме»).
   - Ошибка FTS/vec/эмбеддинга → проброс (`D-FAIL-FAST`), лог ERROR; DEBUG — счётчики каналов.

3. **Форматирование для UI/LLM** — `SearchHit.marker()` (📚 knowledge / 📄 artifact / 📝 summary)
   объявлен в самом record (шаг 04-audit-fixup/06): это чистая функция от `kind`, а не знание о
   представлении; `ChatCommandHandler` и описания `@Tool` только склеивают строку.

4. **`ChatCommandHandler`** — команда `/search <query>`:
   - пустой аргумент → `showError(i18n.get("search.empty"))`;
   - выполнение на `chatExecutor`, результат — `Platform.runLater(chatView.showInfo(...))`;
   - формат строки: `<marker> <дата> — <snippet>` (дата через `ui/UiFormats.formatDateTime`);
   - ключ `search.empty`, `search.title`, `search.error` в трёх бандлах.

5. **`@Tool` в `core/RetrievalService`**:
   ```java
   @Tool(description = "Семантический поиск по памяти (саммари). Возвращает краткие результаты.")
   public List<SearchHit> searchMemory(
           @ToolParam(description = "Поисковый запрос") String query,
           @ToolParam(description = "Сколько результатов вернуть", required = false) Integer limit) { ... }

   @Tool(description = "Семантический поиск по памяти в рамках одной темы.")
   public List<SearchHit> searchTopicMemory(
           @ToolParam(description = "Идентификатор темы") String topicId,
           @ToolParam(description = "Поисковый запрос") String query,
           @ToolParam(description = "Сколько результатов вернуть", required = false) Integer limit) { ... }
   ```
   `limit` клампится `[1, MAX_LIMIT=20]` (контекст LLM); `SearchHit` — record из `services`
   (своих DTO в `core/` не создавать). Регистрация — автоматическая через `DialogToolProvider`
   (`ChatClientConfig` не меняется).

6. **Границы слоёв** — `core → services` разрешено; `core` не импортирует `storage`
   (`RetrievalService` работает через `SearchService`).

### 3. Критерий завершения

```bash
./gradlew build
# SUCCESS: SearchServiceTest, RetrievalServiceTest (расширен), ChatCommandHandlerTest
```

```bash
grep -rn "storage" src/main/java/kavalex/remembrancer/core/RetrievalService.java
# пусто
```

**Тесты:**
- `SearchServiceTest` (mock `SummaryRepository`, `VectorSearchService`):
  - документ на 1-м месте в обоих каналах → максимальный score, один `SearchHit`;
  - документ только в FTS / только в векторе → присутствует в выдаче;
  - RRF: при `k=60` ранг 1 даёт `1/61` — проверить точное значение;
  - при равном score порядок `knowledge` > `summary` > `artifact`;
  - ревизия со `superseded_by` не попадает в выдачу, актуальная — попадает;
  - `searchInTopic` не возвращает саммари других тем;
  - ошибка FTS пробрасывается (без LIKE-фолбэка).
- `RetrievalServiceTest`: `searchMemory("q", null)` → `limit` по умолчанию; `searchMemory("q", 500)` →
  клампится до 20; `searchTopicMemory` делегирует в `SearchService.searchInTopic`.
- `ChatCommandHandlerTest`: `/search` без аргумента → `showError`; с аргументом → `showInfo`,
  UI-обновление на FX-потоке.
- `SummarySearchIT`: `searchIds` находит по слову, `bm25` упорядочивает; невалидное FTS-выражение
  → `RuntimeException`.

**Ручная проверка (dev):** `/search командировка` → релевантные саммари; в чате «найди в памяти
про командировку» → LLM вызывает `searchMemory`.

### 4. Что НЕ делается

- Поиск по знаниям и артефактам (`scope='knowledge'`/`'artifact'`) — Phase 5; приоритет I-19
  реализуется сразу, но каналов кроме `summary` пока нет.
- `getL3` — Phase 8.
- Веб-поиск — Phase 11.
- Кеш результатов, пагинация, highlight-разметка сниппетов.
- Изменение схемы БД.

### 5. Примечания

- **Почему RRF, а не взвешенная сумма**: RRF не требует нормировки скоров разных каналов (bm25
  неограничен сверху, cosine — в `[-1,1]`); стандарт `k=60` из Cormack et al.
- **`score` — только ранг.** Метрические величины (`bm25`, `1 - distance`) остаются внутри своих
  каналов и в `SearchHit` не выставляются. Иначе при добавлении каналов знаний и артефактов
  (Phase 5) `cosine ∈ [0.5, 0.9]` доминировал бы над RRF-вкладом `≈ 0.016`, и I-19 стал бы
  недостижим: любое знание оказывалось бы выше любого саммари, а не только при равном score.
- **FTS-синтаксис**: пользователь может ввести кавычки/`*`; ошибка парсера FTS5 → ERROR, не
  подменяем на `LIKE` (D-FAIL-FAST, аудит фазы 03 — «никаких тихих фолбэков»).
- **`@Tool` возвращает только сниппеты**, полный текст — через `readSummary` (экономия контекста,
  ARCHITECTURE §19.10).

## Связанные шаги

- **Предыдущий:** `04-04`.
- **Следующий:** `04-06`.
- **Разблокирует:** Phase 5 (`/search` по знаниям/артефактам), Phase 8 (L3).
