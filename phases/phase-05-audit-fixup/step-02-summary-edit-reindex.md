# Шаг 05-02: Пересчёт эмбеддинга при правке саммари

## Мета

| | |
|---|---|
| **Шаг** | 05-02 (audit-fixup) |
| **Фаза** | Phase 5 — Audit Fixup |
| **Сложность** | средняя |
| **Обязательность** | обязательный |
| **Зависит от** | 05-01 (audit-fixup) |
| **Разблокирует** | 05-03 (audit-fixup) |

## Цель

Ручная правка саммари через `EditService` должна приводить текст и вектор в согласие
(критерий фазы 05 в `docs/INDEX.md`: «UI-редактор сохраняет правки с пересчётом эмбеддингов,
включая саммари»), а `content_hash` — совпадать с содержимым, иначе
`ArchiveProcessingService` плодит дубликаты.

## Что уже есть

- `SummaryService.applyEdit(String summaryId, String content)`:
  `findById` → `EmptyResultDataAccessException` при отсутствии; для L3 — `updateContentAndRevision`,
  для L1/L2 — `updateContent`; вектор не трогается; `content_hash` для L1/L2 не обновляется.
- `SummaryRepository`/`JdbcSummaryRepository`:
  `int updateContent(String, String)` → `UPDATE summaries SET content = ? WHERE summary_id = ?`;
  `int updateContentAndRevision(String, String, int, String)` → `UPDATE summaries SET content = ?, revision = ?, content_hash = ? WHERE summary_id = ?`.
- `EmbeddingIndexService.INDEXED_LEVELS = List.of("L1","L2")`;
  `JdbcSummaryRepository.findWithoutEmbedding()` фильтрует `level IN ('L1','L2')`;
  `verifyConsistency()` сравнивает `countByLevels(L1,L2)` с `countByScope("summary")`.
  **L3 индексировать нельзя** — счётчики рассогласуются навсегда.
- `SummaryService`: поля `(summaryRepository, topicRepository, concurrencyGuard, transactionTemplate, properties, @Lazy embeddingService)`;
  `LEVEL_L3 = "L3"`; package-private static `sha256Hex(String)`, `renderMarkdown(SummaryContent)`.
- `ArchiveProcessingService.createSummary` использует `summaryRepository.findBySessionAndHash(sessionId, hash)`
  для идемпотентности повторной обработки сессии.
- `EmbeddingService`: `embed(String)` (вне лока) + `@Transactional(MANDATORY)` `storeSummaryEmbedding(String, float[])`.
- `ralph/DECISIONS.md` § `05/09` п.5 утверждает, что расхождение индекса «лечится `/reindex`» —
  утверждение ложно: `backfill()` берёт только строки **без** вектора.

## Задачи

1. **`storage/SummaryRepository`** — удалить `updateContent(String, String)`; оставить единственный
   метод `int updateContentAndRevision(String summaryId, String content, int revision, String contentHash)`
   (javadoc: обновляет и `content`, и `revision`, и `content_hash`; триггер `summaries_au`
   синхронизирует `summaries_fts`, I-18).
2. **`storage/JdbcSummaryRepository`** — удалить реализацию `updateContent`, оставить
   `updateContentAndRevision`.
3. **`services/SummaryService.applyEdit`**:
   - `findById` → нет строки → `EmptyResultDataAccessException("Саммари не найдено: " + id, 1)`;
   - `String hash = sha256Hex(content)`;
   - **L3**: только `updateContentAndRevision(id, content, row.revision() + 1, hash)` — без вектора
     (L3 не индексируется, `INDEXED_LEVELS = L1,L2`);
   - **L1/L2**: `float[] vector = embeddingService.embed(content)` **до** `withWriteLock`;
     в локе+tx — `updateContentAndRevision(id, content, row.revision(), hash)` +
     `embeddingService.storeSummaryEmbedding(id, vector)`; ревизия **не** меняется;
   - `0` изменённых строк → `EmptyResultDataAccessException`; логи раздельные для L3 и L1/L2.
4. **`ralph/DECISIONS.md`** — исправить пункт 5 записи `05/09` (убрать ложное утверждение о
   `/reindex`), дописать запись `## 05-auditfix/02` (тип `deviated`): почему L3 не индексируется,
   почему `content_hash` обязателен для L1/L2, почему staleness вектора не обнаруживается без
   миграции.

## Ссылки

`docs/INDEX.md` (критерий фазы 05), `docs/INVARIANTS.md` I-16, I-17, I-18;
`docs/DATA_MODEL.md` §`summaries` (`content_hash` — SHA-256 от содержимого);
`docs/ARCHITECTURE.md` (EditService — единая точка правки);
`ralph/DECISIONS.md` D-CONCURRENCY, D-VEC-EMBEDDINGS-ONE-TABLE.

## Критерий завершения

```bash
./gradlew build   # SUCCESS
```

```bash
grep -rn "updateContent(" src/main/java/kavalex/remembrancer/storage/   # только updateContentAndRevision
```

Тесты:
- `SummaryServiceTest` — `applyEdit_l1Summary_recomputesEmbedding` (InOrder: `embed` → `withWriteLock`,
  затем `updateContentAndRevision` с текущей ревизией и новым хэшем + `storeSummaryEmbedding`);
  `applyEdit_l3Summary_doesNotTouchEmbedding` (`verify(embeddingService, never()).embed(any())`,
  ревизия +1, хэш изменился); `applyEdit_missingSummary_throws`.
- `SummaryServiceTest` — `applyEdit_embedFailure_doesNotWrite` (`embed` бросает → строки не меняются).
- `EditServiceIT` — после правки L1: `content` изменился, `revision` прежний, `content_hash` = SHA-256
  нового текста, ровно одна строка `vec_embeddings` с тем же `entity_id`; `summaries_fts` содержит
  новое слово (I-18).
- `ArchiveProcessingServiceTest` — правка L1 не ломает идемпотентность повторной обработки сессии
  (нет второй строки с тем же `content_hash`).

## Что НЕ делается

- Индексация L3 — Phase 8 (`08-04`).
- Миграция `vec_embeddings` под хэш текста (обнаружение устаревших векторов) — будущая фаза.
- Пересчёт вектора при `/knowledge`-правке, правке артефакта, души и профиля — уже сделано
  (05-08, 05-09) и не требует изменений.
