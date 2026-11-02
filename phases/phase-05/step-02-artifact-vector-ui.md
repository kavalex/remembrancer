# 05-02. Индексация артефактов и UI просмотра

## Мета

| Поле | Значение |
|---|---|
| Шаг | `05-02` |
| Фаза | Phase 5 — Артефакты, знания, promotion, UI-редактор |
| Сложность | средняя |
| Обязательность | обязательный |
| Зависит от | `05-01` (`ArtifactService`, `ArtifactRepository`), `04-04` (`EmbeddingRepository.findNearest`/`countByScope`, `EmbeddingService.SUMMARY_SCOPE`) |
| Разблокирует | `05-08` (та же схема индексации для знаний), `05-09` (редактор артефакта пересчитывает эмбеддинг) |

## Цель

Включить артефакты в векторный поиск (`scope='artifact'`, I-17) и дать пользователю
экран просмотра артефактов с удалением и перепривязкой (FR-A-07, FR-A-08).

## Ссылки

**Требования:** FR-A-03, FR-A-07, FR-A-08, FR-IDX-01, FR-IDX-03.
**Решения:** D-VEC-EMBEDDINGS-ONE-TABLE, D-VEC-UNIQUE-LOGICAL-KEY, D-VEC-SCOPE-METADATA,
D-READ-POOL-JDBCTEMPLATE, D-CONCURRENCY, D-FAIL-FAST.
**Инварианты:** I-13, I-17.
**Разделы:** `ARCHITECTURE §6`, `§19.10`; `DATA_MODEL §3.7`, `§3.18`; `WORKFLOWS §WF-14`, `§WF-22`; `ENGINEERING §1`, `§3.5`.

---

## Содержание

### 1. Что уже есть

- `storage/vec_embeddings` (V2): `vector float[768] distance_metric=cosine, scope TEXT,
  entity_id TEXT, +model TEXT, +updated_at TEXT` — `scope`/`entity_id` metadata-колонки,
  фильтруемые внутри KNN (D-VEC-SCOPE-METADATA, подтверждено `Vec0QuerySyntaxIT`).
- `services/EmbeddingService`: `EXPECTED_VECTOR_SIZE = 768`,
  `public static final String SUMMARY_SCOPE = "summary"`; методы `embed(String)`,
  `@Transactional(MANDATORY)` `indexSummary`, `deleteSummaryEmbedding`, `storeSummaryEmbedding`.
  Методов для `knowledge`/`artifact` **нет**.
- `storage/EmbeddingRepository`: `upsert(scope, entityId, model, float[])`,
  `delete(scope, entityId)`, `findNearest(scope, query, limit)`, `countByScope(scope)`.
- `services/ArtifactService` (`05-01`): `save`, `recent`, `byTopic`, `findDetail`, `delete`, `reassign`.
- `ui/MainWindow`: `TabPane` с табами «Чат» / «Сессии»; `SessionListView` — образец таба
  с ленивой сборкой, `chatExecutor` + `Platform.runLater`, `ui/UiFormats.formatDateTime`.
- `services/VectorSearchService.nearestSummaries(...)` — образец «embed → findNearest → score = 1 - distance».
- `services/SearchService` уже умеет маркировать `kind = "artifact"` (`📄`), но канал артефактов
  не подключён.

### 2. Задачи

1. **`services/EmbeddingService`** — вторая/третья область и методы записи в том же стиле,
   чтобы точка записи осталась одна:
   ```java
   public static final String ARTIFACT_SCOPE = "artifact";
   public static final String KNOWLEDGE_SCOPE = "knowledge";   // понадобится в 05-08, объявить здесь

   @Transactional(propagation = Propagation.MANDATORY)
   public void indexArtifact(String artifactId, String content);

   @Transactional(propagation = Propagation.MANDATORY)
   public void deleteArtifactEmbedding(String artifactId);

   @Transactional(propagation = Propagation.MANDATORY)
   public void storeArtifactEmbedding(String artifactId, float[] vector);
   ```
   Три литерала `SUMMARY_SCOPE` уже вынесены в константу (шаг 05 audit-fixup) — по этой же
   схеме добавить `ARTIFACT_SCOPE`/`KNOWLEDGE_SCOPE`, чтобы scope не дублировался строками
   в сервисах (ENGINEERING §8).

2. **`services/ArtifactService`** — индексация в **той же транзакции**, что и INSERT
   (I-17, D-VEC-UNIQUE-LOGICAL-KEY):
   ```java
   public String save(...) {
       ...
       return concurrencyGuard.withWriteLock(() -> transactionTemplate.execute(status -> {
           artifactRepository.insert(row);
           embeddingService.indexArtifact(row.artifactId(), indexText(row));
           return row.artifactId();
       }));
   }
   ```
   `indexText(row)` = `title + "\n\n" + content` (заголовок участвует в семантике: поиск
   «заметка про X» должен находить её по названию). `delete` — сначала
   `embeddingService.deleteArtifactEmbedding`, затем `artifactRepository.deleteById`
   в одной транзакции (порядок не семантичен, как в `04-01`).

3. **`services/EmbeddingIndexService`** — расширить `findWithoutEmbedding`-механику на артефакты:
   ```java
   public record ConsistencyReport(long summaries, long embeddings, boolean consistent)  // существует
   public ConsistencyReport verifyArtifacts();     // countByScope("artifact") vs countArtifacts()
   public int backfillArtifacts();
   ```
   `verifyConsistency()` остаётся про саммари (не ломаем существующее поведение и тесты).
   `backfillArtifacts()` переиспользует ту же схему: `embed(...)` **вне** lock/транзакции,
   затем короткая транзакция с `storeArtifactEmbedding`. Порт получает
   `ArtifactRepository.countAll()` и `ArtifactRepository.findWithoutEmbedding()` —
   второй запрос по образцу `SummaryRepository.findWithoutEmbedding` (`NOT EXISTS` по
   `vec_embeddings` с `scope = 'artifact'`).

4. **`config/EmbeddingBackfillRunner`** — второй этап диагностики: после проверки саммари
   вызвать `verifyArtifacts()` и при расхождении `backfillArtifacts()`. Раннер уже на
   `@EventListener(ApplicationReadyEvent)` (шаг 04-01 audit-fixup) — порядок относительно
   миграций гарантирован.

5. **`services/VectorSearchService`** — обобщить на произвольный scope, не ломая существующий API:
   ```java
   public List<ScoredEmbedding> nearestArtifacts(String query, int limit);   // новый
   private List<ScoredEmbedding> nearest(String scope, String query, int limit);
   ```
   `nearestSummaries` делегирует в `nearest(SUMMARY_SCOPE, ...)`.

6. **`services/SearchService`** — подключить канал артефактов как **ранговый канал RRF**
   (D-D5: cosine даёт порядок внутри вида, но не складывается с RRF-суммой напрямую):
   ```java
   List<VectorSearchService.ScoredEmbedding> artifactHits = vectorSearchService.nearestArtifacts(query, RRF_DEPTH);
   ```
   Cosine-расстояния **не** попадают в итоговый score: они упорядочивают артефакты, а вклад
   в fused score считается той же формулой `1.0 / (RRF_K + rank + 1)`, что и для саммари.
   **Почему:** RRF-вклад саммари лежит в `[0.016, 0.033]`, cosine — в `[0.5, 0.9]`;
   прямая сумма сделала бы артефакты и знания всегда выше саммари и сделала бы I-19
   недостижимым. Единая ранговая шкала сохраняет WF-9 §3 («сортировка по score,
   при равенстве — knowledge > summary > artifact») буквально.
   Строки артефактов загружаются пакетно — `ArtifactRepository.findByIds(List<String>)`,
   без N+1 и без отбрасывания отсутствующих id по одному.

7. **`ui/ArtifactListView`** — новый таб по образцу `SessionListView`:
   - `@Component @Slf4j @RequiredArgsConstructor`; deps `I18n`, `ArtifactService`,
     `TopicUiService`, `@Qualifier("chatExecutor") TaskExecutor`.
     Отдельный `ArtifactUiService` не вводится: `ArtifactService` уже отдаёт DTO
     (`ArtifactRef`/`ArtifactDetail`), дублирующий слой был бы лишним (ENGINEERING §8).
   - ленивая `ensureBuilt()`: `ListView<ArtifactRef>` + `TextArea`-превью + кнопки
     «Обновить», «Удалить», «Перепривязать»; `Alert CONFIRMATION` на удаление,
     `ChoiceDialog<String>` на перепривязку (как в `SummaryView`).
   - `updateButtons()` вызывается и из `refresh()`, и из listener'а выбора —
     ровно тот дефект, что был в `SessionListView` (шаг 04-02 audit-fixup), здесь не повторять.
   - выбранные значения захватывать на FX-потоке **до** `executor.execute`.
   - даты — только через `ui/UiFormats.formatDateTime`.

8. **`ui/MainWindow`** — третий `Tab` «Артефакты» (`artifact.tab.title`), `setOnSelectionChanged`
   → `artifactListView.refresh()` при активации (тот же паттерн, что у таба «Сессии»).

9. **i18n** — ключи в трёх бандлах: `artifact.tab.title`, `artifact.list.title`,
   `artifact.list.empty`, `artifact.list.refresh`, `artifact.list.delete`,
   `artifact.list.delete.confirm`, `artifact.list.reassign`, `artifact.list.reassign.title`,
   `artifact.list.reassign.none`, `artifact.list.error`, `artifact.count.suffix`,
   `artifact.detail.empty`.

### 3. Критерий завершения

```bash
./gradlew build
# SUCCESS: ArchitectureTest (ui ∤ storage), новые тесты
```

```bash
grep -rn "vec_embeddings" src/main/java/kavalex/remembrancer/services/ src/main/java/kavalex/remembrancer/ui/
# пусто — SQL только в JdbcEmbeddingRepository / JdbcSummaryRepository (поиск отсутствующих)
```

**Тесты:**
- `ArtifactServiceTest` (unit): `save` вызывает `insert` и `indexArtifact` в одной транзакции
  (`verify(transactionTemplate).execute(any())`); `delete` вызывает `deleteArtifactEmbedding`
  и `deleteById` в одной транзакции.
- `ArtifactVectorIT` (реальный SQLite + `@TestConfiguration` с `@Bean @Primary EmbeddingModel`;
  `@MockBean` в Spring Boot 4 не существует): `save` → ровно одна строка
  `vec_embeddings` со `scope='artifact'` и `entity_id = artifact_id` (I-17); `delete` → 0 строк;
  повторный `save` с тем же id невозможен (id генерируется заново), но повторный
  `indexArtifact` для того же id даёт одну строку (D-VEC-UNIQUE-LOGICAL-KEY).
- `EmbeddingIndexServiceIT`: добавить кейсы `verifyArtifacts`/`backfillArtifacts`
  (нет эмбеддинга → бэкфилл → счётчики совпали).
- `SearchServiceTest`: артефакт попадает в результаты с `marker() = "📄"`; score артефакта
  посчитан по RRF-формуле (не равен cosine); `artifact` уступает `summary` при равенстве
  score (I-19); удалённый артефакт не возвращается.
- `ArtifactListViewTest` (JavaFX, `Platform.startup`): выбор артефакта включает
  «Удалить»/«Перепривязать» (регрессия на дефект `SessionListView`).

**Ручная проверка (dev):** таб «Артефакты» показывает сохранённые записи; `/search` находит
артефакт и помечает его 📄; удаление убирает его из поиска.

### 4. Что НЕ делается

- Индексация знаний — `05-08`.
- Редактор артефакта (`MarkdownEditorDialog`, `EditService`) — `05-09`.
- Кнопка «В редактор» в списке артефактов — `05-09` (здесь только просмотр/удаление/перепривязка).
- Изменение схемы `vec_embeddings` — не требуется (scope уже metadata).
- Пересборка FTS для артефактов — артефакты в FTS5 не участвуют (только векторный канал, D-D5).
- Пакетный `/reindex` для артефактов — расширение `ReindexService` в `05-08` (единая точка
  переиндексации знаний и артефактов) либо `05-06`, если удобнее там.

### 5. Примечания

- **Почему у артефактов один канал, но score всё равно RRF.** D-D5 говорит «знания/артефакты —
  cosine»; это про источник *ранжирования* (у артефактов нет FTS-канала, только вектор).
  Но складывать cosine с RRF-суммой саммари нельзя: шкалы несопоставимы. Поэтому cosine
  упорядочивает артефакты внутри вида, а в общий список идёт тот же RRF-вклад
  `1/(RRF_K + rank + 1)`. Так выполняется и D-D5 (нет FTS-слияния для артефактов),
  и I-19 (сопоставимые score), и NFR-PF-04 (дополнительный проход — только сортировка).
- **`indexText` включает заголовок.** Без него запрос «заметка про встречу с X» не находил бы
  артефакт, у которого заголовок «Встреча с X», а тело — расшифровка.
- **Диагностика не валит старт** (ENGINEERING §3.4): `verifyArtifacts` только логирует,
  `backfillArtifacts` ловится тем же `try/catch` раннера.
- **I-17 проверяется тестом на реальном `vec0`**, а не только моком: именно там ловится
  расхождение `scope`/`entity_id`.

## Связанные шаги

- **Предыдущий:** `05-01`.
- **Следующий:** `05-03`.
- **Разблокирует:** `05-08`, `05-09`.
