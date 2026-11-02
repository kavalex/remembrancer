# 05-03. Модель знаний и `KnowledgeRepository`

## Мета

| Поле | Значение |
|---|---|
| Шаг | `05-03` |
| Фаза | Phase 5 — Артефакты, знания, promotion, UI-редактор |
| Сложность | средняя |
| Обязательность | обязательный |
| Зависит от | `00-03` (таблица `knowledge` в `V1__init.sql`), `05-01` (`EntityIds`) |
| Разблокирует | `05-04` (инициализация), `05-05` (retrieval), `05-06` (команды), `05-07` (promotion), `05-08` (индексация) |

## Цель

Дать проекту курируемую базу знаний (FR-K-01..04): порт `KnowledgeRepository`, доменную
модель `KnowledgeRow`, перечисление категорий и правила полей — без команд и без `@Tool`,
которые появятся в следующих шагах.

## Ссылки

**Требования:** FR-K-01, FR-K-02, FR-K-03, FR-K-04.
**Решения:** D-C1, D-COMMIT-HASH-NULLABLE, D-NO-VERIFIED-AT, D-ALL-IN-SQLITE,
D-READ-POOL-JDBCTEMPLATE, D-CONCURRENCY.
**Инварианты:** I-8, I-13, I-32.
**Разделы:** `DATA_MODEL §3.6`; `ARCHITECTURE §6.3`; `WORKFLOWS §WF-17`; `ENGINEERING §1`, `§3.3`, `§4`.

---

## Содержание

### 1. Что уже есть

- Таблица `knowledge` создана в `V1__init.sql` (строки 123-145):
  `knowledge_id TEXT PK, category TEXT NOT NULL, scope TEXT NOT NULL, display_name TEXT NOT NULL,
  slug TEXT NOT NULL, content TEXT NOT NULL, version TEXT, sources TEXT, updated TEXT NOT NULL,
  review_after TEXT, commit_hash TEXT, tags TEXT, needs_review INTEGER NOT NULL DEFAULT 0,
  source TEXT`, CHECK `category IN ('self','tool','repo','general')`,
  CHECK `needs_review IN (0,1)`, CHECK `commit_hash IS NULL OR category = 'self'`;
  индексы `idx_knowledge_category`, `idx_knowledge_scope`, `idx_knowledge_review_after`.
  Колонки `verified_at` **нет** (D-NO-VERIFIED-AT) — и добавлять её нельзя.
- Порт к таблице **отсутствует** — таблица не используется ни одним классом.
- `storage/EntityIds` (`05-01`) — генераторы `ar-<hex>` и `kn-<hex>`.
- `storage/TopicIds.kebab(String)` — транслитерация; даёт kebab-case нужного вида, но **не
  обрезает до 50 символов** и не решает коллизии.
- `services/EmbeddingService.SUMMARY_SCOPE`, `ARTIFACT_SCOPE`, `KNOWLEDGE_SCOPE` (`05-02`).
- `storage/vec_embeddings` — общая таблица с metadata-колонкой `scope`.

### 2. Задачи

1. **`storage/KnowledgeCategory`** — enum вместо строковых литералов (D-C1):
   ```java
   public enum KnowledgeCategory {
       SELF, TOOL, REPO, GENERAL;
       public String dbValue() { return name().toLowerCase(Locale.ROOT); }
       public static KnowledgeCategory fromDb(String value);   // IllegalArgumentException
   }
   ```
   Строковое значение совпадает с CHECK-констрейнтом схемы; никакого `enum` в БД —
   колонка остаётся TEXT.

2. **`storage/KnowledgeRow`** — record по колонкам:
   ```java
   public record KnowledgeRow(
           String knowledgeId, KnowledgeCategory category, String scope, String displayName,
           String slug, String content, String version, String sources, Instant updated,
           Instant reviewAfter, String commitHash, String tags, boolean needsReview, String source) {
   }
   ```
   `reviewAfter == null` означает «никогда не устаревает» (DATA_MODEL §3.6), поэтому тип —
   `Instant`, а не `Optional`. `sources`/`tags` — JSON-строки (как в `SummaryRow`).
   Фабрика для новой записи:
   ```java
   public static KnowledgeRow created(KnowledgeCategory category, String scope,
                                      String displayName, String slug, String content,
                                      Instant reviewAfter, String source);
   ```
   внутри — `EntityIds.knowledge()`, `version = "1"`, `updated = Instant.now()`,
   `needsReview = false`, `commitHash = null` (заполняется только инициализатором для `self`).

3. **`storage/KnowledgeRepository`** — порт:
   ```java
   void insert(KnowledgeRow row);
   Optional<KnowledgeRow> findById(String knowledgeId);
   Optional<KnowledgeRow> findBySlug(String scope, String slug);
   List<KnowledgeRow> findAll();
   List<KnowledgeRow> findByCategory(KnowledgeCategory category);
   List<KnowledgeRow> findByScope(String scope, int limit);
   List<KnowledgeRow> findStale(Instant now, int limit);   // review_after <= now OR needs_review = 1
   int updateContent(String knowledgeId, String content, String tags, Instant updated);
   int updateReview(String knowledgeId, Instant reviewAfter, boolean needsReview);
   int updateCommitHash(String knowledgeId, String commitHash);
   long countAll();
   ```
   Реализация `storage/JdbcKnowledgeRepository`: writer/read-шаблоны по
   D-READ-POOL-JDBCTEMPLATE (записи и `countAll` внутри транзакции — writer;
   самостоятельные чтения — read). `findStale`:
   ```sql
   WHERE (review_after IS NOT NULL AND review_after <= ?) OR needs_review = 1
   ORDER BY COALESCE(review_after, ''), knowledge_id
   LIMIT ?
   ```
   Значения `Instant` пишутся `toString()` и читаются `Instant.parse(...)` — как в
   `JdbcSummaryRepository`.

4. **`services/KnowledgeService`** — `@Service @Slf4j @RequiredArgsConstructor`, только
   безопасные операции без командной логики:
   ```java
   public KnowledgeRow create(KnowledgeCategory category, String scope, String displayName,
                              String content, Instant reviewAfter, String source);
   public Optional<KnowledgeDetail> findDetail(String knowledgeId);
   public List<KnowledgeRef> catalog(int limit);                        // без content
   public List<KnowledgeRef> byCategory(KnowledgeCategory category);
   public List<KnowledgeRef> stale(int limit);
   public void updateContent(String knowledgeId, String content);
   public void verify(String knowledgeId);                              // review_after = now + 3m, needs_review = 0
   public void postpone(String knowledgeId, Duration duration);
   ```
   - `create` — валидация: `displayName` не пустой, `content` не пустой, `scope` — `global`
     или существующий `topic_id` (проверка через `TopicRepository.findById` при значении,
     отличном от `global`; неизвестный → `IllegalArgumentException`).
     `slug` = `TopicIds.kebab(displayName)`, обрезанный до 50 символов; при коллизии в
     пределах `scope` — суффикс `-2`, `-3`, … (проверка через `findBySlug` в цикле).
     Вставка под `withWriteLock` + `transactionTemplate.execute(...)`.
   - `updateContent`/`verify`/`postpone` — `withWriteLock` + транзакция, `0` строк →
     `EmptyResultDataAccessException`.
   - `KnowledgeRef` — record `(String knowledgeId, KnowledgeCategory category, String scope,
     String displayName, Instant reviewAfter, boolean needsReview)` (без `content` —
     WF-18: в контекст идёт только оглавление).
   - `KnowledgeDetail` — record `(String knowledgeId, KnowledgeCategory category, String scope,
     String displayName, String content, Instant updated, Instant reviewAfter, boolean needsReview)`.

5. **`RemembrancerProperties.Knowledge`** — уже содержит `defaultReviewInterval`
   (`@DefaultValue("3m")`), но тип `String`. Добавить разбор:
   ```java
   public static Duration parseInterval(String value);   // "3m" → Duration.ofMinutes(3)
   ```
   Разбор — в `services/KnowledgeService` (или маленьком `services/Durations`), чтобы не
   тянуть логику в `properties`-record. Допустимые суффиксы — ровно те, что задаёт `FR-K-11`:
   `y` (годы, 365 дней), `m` (месяцы, 30 дней), `w` (недели, 7 дней).
   `FR-K-11` перечисляет только `1y|6m|3m|1m|1w`, поэтому `h` и `d` не поддерживаются:
   неизвестный суффикс → `IllegalArgumentException` (D-FAIL-FAST). Расширять набор без
   правки требования нельзя — иначе `defaultReviewInterval` («3m») и `/knowledge postpone`
   начнут жить по разным контрактам.

### 3. Критерий завершения

```bash
./gradlew build
# SUCCESS: ArchitectureTest, новые тесты
```

```bash
grep -rn "verified_at" src/main/java src/main/resources/db/migration
# пусто — D-NO-VERIFIED-AT
```

```bash
grep -rn "JdbcTemplate" src/main/java/kavalex/remembrancer/services/KnowledgeService.java
# пусто — только порт KnowledgeRepository
```

**Тесты:**
- `KnowledgeCategoryTest` (unit): `fromDb("self")` → `SELF`; `fromDb("SELF")` → `SELF`;
  `fromDb("unknown")` → `IllegalArgumentException`; `dbValue()` возвращает нижний регистр.
- `KnowledgeServiceTest` (unit, mocks): `create` → `insert` в одной транзакции, `slug`
  kebab-case и ≤ 50; коллизия → суффикс `-2`; неизвестный `scope` → `IllegalArgumentException`;
  пустой `displayName`/`content` → `IllegalArgumentException`; `verify` ставит
  `review_after = now + 3m` и `needs_review = false`; `postpone("1y")` — `now + 365 дней`;
  `postpone("2x")` → `IllegalArgumentException`; `updateContent("missing", ...)` →
  `EmptyResultDataAccessException`.
- `KnowledgeRepositoryIT` (реальный SQLite): insert/findById round-trip (включая `null`
  `review_after` и `commit_hash`); CHECK `commit_hash IS NULL OR category='self'` — попытка
  записать `commit_hash` в `general` падает; `findStale` находит строку с истёкшим
  `review_after` и строку с `needs_review = 1`, но не свежую; `findBySlug` уникален в scope.

**Ручная проверка (dev):** через временный вызов `create` в тесте/дебаге строка видна в
`SELECT * FROM knowledge`; `slug` транслитерирован из русского `display_name`.

### 4. Что НЕ делается

- Инициализация `self`/`tool`/`repo`/`general` при первом запуске — `05-04`.
- `@Tool listKnowledge`/`readKnowledge`/`getProfile` — `05-05`.
- Команды `/knowledge *` — `05-06`.
- Promotion из артефакта — `05-07`.
- Индексация в `vec_embeddings` — `05-08`.
- UI-редактор — `05-09`.
- HTTP-обновление `sources` — Phase 11 (`11-02`).
- Git-проверка устаревания `self` — Phase 7.
- Изменение схемы: `verified_at` не добавляется, новых миграций нет.

### 5. Примечания

- **`review_after` как `Instant`, а не `Optional`.** `null` — доменное значение «никогда»,
  и `Optional` в record-компоненте усложнил бы маппинг без выгоды. Это же решение
  используется для `Instant reviewAfter` в `KnowledgeRow`.
- **`scope = 'global'`.** Литерал нужен и в репозитории (`findByScope`), и в сервисе;
  объявить `public static final String SCOPE_GLOBAL = "global"` в `KnowledgeRow` и
  использовать везде.
- **CHECK на `commit_hash` — не наша валидация.** Схема уже запрещает `commit_hash` вне
  категории `self`; сервис просто не выставляет поле, а тест фиксирует, что БД не даст
  его записать (I-8).
- **`countAll` на writer-шаблоне** — вызывается из транзакции инициализации (`05-04`),
  читать внутри транзакции read-шаблоном нельзя (D-READ-POOL-JDBCTEMPLATE).
- **`needs_review` — `boolean` в домене, `INTEGER` в БД**: маппинг `rs.getInt(...) != 0`.

## Связанные шаги

- **Предыдущий:** `05-02`.
- **Следующий:** `05-04`.
- **Разблокирует:** `05-04`, `05-05`, `05-06`, `05-07`, `05-08`.
