# 05-01. Модель артефактов и `@Tool saveArtifact/listArtifacts/readArtifact`

## Мета

| Поле | Значение |
|---|---|
| Шаг | `05-01` |
| Фаза | Phase 5 — Артефакты, знания, promotion, UI-редактор |
| Сложность | средняя |
| Обязательность | обязательный |
| Зависит от | `00-03` (таблица `artifacts` в `V1__init.sql`), `02-06` (`RetrievalService`, `DialogToolProvider`), `03-04` (`TopicRepository.findById`) |
| Разблокирует | `05-02` (индексация + UI), `05-07` (promotion читает артефакт), `05-09` (редактор артефакта) |

## Цель

Дать LLM возможность сохранять заметки, выдержки, результаты поиска и черновики в теме
(FR-A-01..06) и читать их обратно по требованию, не загружая содержимое в контекст
диалога заранее (FR-K-07 по аналогии, WF-18).

## Ссылки

**Требования:** FR-A-01, FR-A-02, FR-A-03, FR-A-04, FR-A-05, FR-A-06.
**Решения:** D-ALL-IN-SQLITE, D-D1, D-D4, D-FAIL-FAST, D-CONCURRENCY.
**Инварианты:** I-13, I-17, I-22.
**Разделы:** `ARCHITECTURE §6.1`, `§19.11`; `DATA_MODEL §3.7`; `WORKFLOWS §WF-14`, `§WF-18`; `ENGINEERING §1`, `§3.6`.

---

## Содержание

### 1. Что уже есть

- Таблица `artifacts` создана в `V1__init.sql` (строки 149-163): `artifact_id TEXT PK,
  topic_id TEXT REFERENCES topics(topic_id), type TEXT NOT NULL, title TEXT NOT NULL,
  content TEXT NOT NULL, source TEXT, tags TEXT, created TEXT NOT NULL, updated TEXT NOT NULL`,
  CHECK `type IN ('note','excerpt','search_result','draft')`,
  CHECK `source IS NULL OR source IN ('user','web_search','dialog')`,
  индекс `idx_artifacts_topic (topic_id, created DESC)`.
- Порт к таблице `artifacts` **отсутствует** — таблица не используется ни одним классом.
- `storage/TopicIds.kebab(String)` — статическая утилита генерации идентификатора из имени
  (NFD, транслитерация, `[a-z0-9]`), переиспользуется как образец стиля.
- `core/RetrievalService` — единственный `DialogToolProvider`; `@Tool`-методы фаз 2 и 4.
- `services/SearchService` — RRF по саммари; `KIND_PRIORITY` уже содержит `artifact`,
  `SearchHit.marker()` уже возвращает `📄` для `kind = "artifact"` (шаг 04-05).
- `services/ConcurrencyGuard.withWriteLock(...)` + `TransactionTemplate` — единственная
  разрешённая точка записи (D-CONCURRENCY).

### 2. Задачи

1. **`storage/ArtifactRow`** — record по колонкам таблицы:
   ```java
   public record ArtifactRow(
           String artifactId, String topicId, String type, String title,
           String content, String source, String tags, Instant created, Instant updated) {
       public static final String TYPE_NOTE = "note";
       public static final String TYPE_EXCERPT = "excerpt";
       public static final String TYPE_SEARCH_RESULT = "search_result";
       public static final String TYPE_DRAFT = "draft";
       public static final String SOURCE_USER = "user";
       public static final String SOURCE_DIALOG = "dialog";
       public static final String SOURCE_WEB_SEARCH = "web_search";
   }
   ```
   `tags` хранится как JSON-строка (как в `SummaryRow`), `topicId` — nullable.

2. **`storage/EntityIds`** — статическая утилита идентификаторов `ar-<hex>` / `kn-<hex>`
   (по формату идентификаторов из `DATA_MODEL §3.6`/`§3.7`; вынесена в `storage`, чтобы её
   использовали и артефакты, и знания. `SummaryService.generateSummaryId` образцом не является —
   он даёт hex без префикса):
   ```java
   public final class EntityIds {
       private static final SecureRandom RANDOM = new SecureRandom();
       public static String artifact() { return "ar-" + hex(); }
       public static String knowledge() { return "kn-" + hex(); }
   }
   ```
   Hex — 16 символов (как `SessionService.SESSION_HEX_LENGTH`). Не бин.

3. **`storage/ArtifactRepository`** — порт в слое, который его потребляет (`services`),
   реализация — `storage/JdbcArtifactRepository`:
   ```java
   void insert(ArtifactRow row);
   Optional<ArtifactRow> findById(String artifactId);
   List<ArtifactRow> findByTopic(String topicId, int limit);
   List<ArtifactRow> findRecent(int limit);
   int deleteById(String artifactId);
   int updateTopicId(String artifactId, String topicId);
   ```
   Реализация: поля `private final JdbcTemplate jdbcTemplate;` +
   `@Qualifier("readJdbcTemplate") private final JdbcTemplate readJdbcTemplate;`
   (D-READ-POOL-JDBCTEMPLATE). Чтения — read-шаблон, записи — writer.
   `findByTopic` — `WHERE topic_id = ? ORDER BY created DESC, artifact_id LIMIT ?`.
   `delete`/`updateTopicId` возвращают число изменённых строк; `0` обрабатывает сервис.

4. **`services/ArtifactService`** — `@Service @Slf4j @RequiredArgsConstructor`:
   ```java
   public String save(String title, String content, String type, String topicId);
   public List<ArtifactRef> recent(int limit);
   public List<ArtifactRef> byTopic(String topicId, int limit);
   public Optional<ArtifactDetail> findDetail(String artifactId);
   public void delete(String artifactId);
   public void reassign(String artifactId, String topicId);
   ```
   - `save` — валидация: `title` не пустой, `content` не пустой, `type` из перечня
     (неизвестный → `IllegalArgumentException`), `topicId` при непустом значении проверяется
     через `topicRepository.findById` (иначе `IllegalArgumentException`). Идентификатор —
     `EntityIds.artifact()`, `created = updated = Instant.now()`, `source = "dialog"`
     по умолчанию. INSERT под `withWriteLock` + `transactionTemplate.execute(...)`.
   - Точка записи остаётся одна — `ArtifactService`; `core/` и `ui/` репозиторий не видят.
   - `ArtifactRef` — record `(String artifactId, String title, String type, Instant created)`
     (внутри `ArtifactService`), `ArtifactDetail` — record
     `(String artifactId, String topicId, String type, String title, String content, Instant created, Instant updated)`.

5. **`core/RetrievalService`** — три `@Tool`-метода (добавить зависимость `ArtifactService`):
   ```java
   @Tool(description = "Сохраняет артефакт (заметку, выдержку, результат поиска, черновик) в теме.")
   public String saveArtifact(@ToolParam String title, @ToolParam String content,
                              @ToolParam(required = false) String type,
                              @ToolParam(required = false) String topicId);

   @Tool(description = "Возвращает список артефактов (id, заголовок, тип, дата).")
   public List<ArtifactRef> listArtifacts(@ToolParam(required = false) Integer limit,
                                          @ToolParam(required = false) String topicId);

   @Tool(description = "Возвращает содержимое артефакта по идентификатору. Если артефакта нет — null.")
   public ArtifactDetail readArtifact(@ToolParam String artifactId);
   ```
   `saveArtifact` возвращает `artifactId` (строка), чтобы LLM могла сослаться на него в ответе.
   `type = null` → `note`. `listArtifacts` без `topicId` → `recent(effective)`, с `topicId` →
   `byTopic(...)`; лимит клампится как у `listSummaries` (`DEFAULT_LIMIT = 10`, `MAX_LIMIT = 50`).

### 3. Критерий завершения

```bash
./gradlew build
# SUCCESS: ArchitectureTest (ui ∤ storage, core ∤ storage), новые тесты
```

```bash
grep -n "JdbcTemplate" src/main/java/kavalex/remembrancer/services/ArtifactService.java
# пусто — сервис работает только через порт ArtifactRepository
```

**Тесты:**
- `ArtifactServiceTest` (unit, mocks): `save` валидирует тип (`IllegalArgumentException` на
  `"unknown"`), пустой заголовок/содержимое, неизвестную тему; успешный `save` пишет
  `source = "dialog"` и один раз вызывает `insert` внутри одной транзакции
  (`verify(transactionTemplate).execute(any())`); `delete("missing")` при `0` строк →
  `EmptyResultDataAccessException`; `reassign` на неизвестную тему → `IllegalArgumentException`.
- `ArtifactRepositoryIT` (реальный SQLite, корневой пакет): insert → `findById` возвращает все
  поля, `created`/`updated` парсятся как `Instant`; `findByTopic` фильтрует и сортирует по
  `created DESC`; `deleteById` удаляет строку; `updateTopicId(id, null)` обнуляет привязку.

**Ручная проверка (dev):** в чате «сохрани в заметки: …» → LLM вызывает `saveArtifact`,
в ответе фигурирует `ar-…`; «покажи заметки этой темы» → `listArtifacts(topicId)`.

### 4. Что НЕ делается

- Индексация в `vec_embeddings` — `05-02` (I-17 требует одну транзакцию с записью сущности,
  поэтому индексация добавляется сразу после появления сервиса).
- UI артефактов — `05-02`.
- Promotion в знание — `05-07`.
- Удаление/перепривязка через UI — `05-02` (методы `delete`/`reassign` появляются здесь,
  потому что оба — операции записи над той же сущностью).
- Экспорт/импорт markdown — `05-09`.
- Миграции БД: схема уже есть.

### 5. Примечания

- **Почему `EntityIds` в `storage`, а не в `services`.** Идентификаторы — деталь хранения
  (формат `ar-<hex>` зафиксирован в `DATA_MODEL §3.7`), а `TopicIds` уже живёт в `storage`.
  Дублировать генератор в двух сервисах означало бы два источника формата (ENGINEERING §8).
- **`tags` пока не заполняется.** Колонка есть в схеме, но FR-A-01..06 тегов не требуют;
  поле переносится в DTO как `null`, чтобы не менять схему позже.
- **Содержимое не попадает в контекст автоматически.** `listArtifacts` возвращает только
  метаданные (WF-18: «содержимое — по запросу»), полный текст отдаёт `readArtifact`.
- **Ошибки чтения** — ERROR + сообщение в чат (D-ERROR-NOT-WARN); «не найдено» —
  `null` (как `readSummary`), LLM формулирует ответ сама. `Optional` в `@Tool` не возвращается:
  Spring AI сериализует результат инструмента в JSON, и обёртка даёт схему, которую модель
  трактует непредсказуемо. `Optional` остаётся во внутренних API сервиса/репозитория.

## Связанные шаги

- **Предыдущий:** `04-06`.
- **Следующий:** `05-02`.
- **Разблокирует:** `05-02`, `05-07`, `05-09`.
