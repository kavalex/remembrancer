# Шаг 05-01: Эмбеддинг вне writer-лока

## Мета

| | |
|---|---|
| **Шаг** | 05-01 (audit-fixup) |
| **Фаза** | Phase 5 — Audit Fixup |
| **Сложность** | средняя |
| **Обязательность** | обязательный |
| **Зависит от** | 05-02, 05-09 (`ArtifactService`, `SummaryService`, `SummaryRegenerationService`) |
| **Разблокирует** | 05-02 (audit-fixup) |

## Цель

Убрать HTTP-вызов модели эмбеддинга (`EmbeddingService.embed`) из-под `withWriteLock` + транзакции
во всех точках записи (`docs/ENGINEERING.md` §3.5, D-CONCURRENCY: writer-pool = 1 соединение).

## Что уже есть

- `services/EmbeddingService`: `embed(String)` (HTTP Ollama, IAE на blank/размер ≠ 768) и
  «комбайны» `indexSummary`, `indexArtifact`, `indexKnowledge`, которые делают embed+store одним
  вызовом. Все store/delete — `@Transactional(propagation = MANDATORY)`.
  Javadoc `storeArtifactEmbedding` уже требует: «вызов модели не должен выполняться под блокировкой
  writer'а (D-CONCURRENCY)» — код это требование нарушал.
- `services/ArtifactService.save`: `withWriteLock(() -> tx.execute(... insert; embeddingService.indexArtifact(...) ...))`.
- `services/SummaryService.persistSessionSummary`: то же через `indexSummary`.
- `services/SummaryService.persistRevision(SummaryRow old, SummaryContent content)` —
  `@Transactional(MANDATORY)`, `insert` + `indexSummary`, вызывается из
  `SummaryRegenerationService.regenerate` **внутри** лока вызывающего.
- Правильные образцы: `services/KnowledgeService` (шаг 05-08), `ArtifactService.updateContent`,
  `KnowledgeInitializer`, `EmbeddingIndexService.backfill*` — embed считается до лока, в транзакции
  только `store*Embedding`.

## Задачи

1. **`services/EmbeddingService`** — удалить `indexSummary`, `indexArtifact`, `indexKnowledge`.
   Оставить `embed` + `store*Embedding` + `delete*Embedding`. Переписать javadoc класса: три scope,
   разделение «вычислить» (вне лока) / «записать» (в транзакции).
2. **`services/ArtifactService.save`** — после построения `ArtifactRow` вычислить
   `float[] vector = embeddingService.embed(indexText(row));`, внутри `withWriteLock`+tx —
   `insert(row)` + `storeArtifactEmbedding(row.artifactId(), vector)`.
3. **`services/SummaryService.persistSessionSummary`** — `embed(row.content())` до лока, в tx —
   `insert` + `storeSummaryEmbedding(row.summaryId(), vector)`.
4. **`services/SummaryService.persistRevision`** — разделить:
   - `public SummaryRow prepareRevision(SummaryRow old, SummaryContent content)` — чистая сборка
     строки (markdown, hash, `revision = old.revision() + 1`, `supersedes`), без IO;
   - `@Transactional(propagation = MANDATORY) public void persistRevision(SummaryRow row, float[] vector)` —
     `insert` + `storeSummaryEmbedding` + log.
5. **`services/SummaryRegenerationService`** — добавить поле `EmbeddingService embeddingService`
   (между `messageRepository` и `concurrencyGuard`); в `regenerate`:
   `revision = summaryService.prepareRevision(old, content)`,
   `vector = embeddingService.embed(revision.content())` до лока, в локе+tx —
   `persistRevision(revision, vector)` + `markSuperseded(old.summaryId(), revision.summaryId())`.
6. **`services/EmbeddingIndexService`** — javadoc: ссылки `indexSummary`/`indexArtifact` заменить на
   `storeSummaryEmbedding`/`storeArtifactEmbedding`.

## Ссылки

`docs/ENGINEERING.md` §3.5 (пулы потоков и writer-лок), §3.4 (диагностика не валит старт);
`docs/INVARIANTS.md` I-16, I-17; `ralph/DECISIONS.md` D-CONCURRENCY, D-VEC-EMBEDDINGS-ONE-TABLE.

## Критерий завершения

```bash
./gradlew build   # SUCCESS; ArchUnit зелёный
```

```bash
grep -rn "indexSummary\|indexArtifact\|indexKnowledge" src/main src/test   # пусто
```

```bash
# ни одного embed( внутри withWriteLock
grep -n "withWriteLock" -A12 src/main/java/kavalex/remembrancer/services/*.java | grep "embed("   # пусто
```

Тесты: `SummaryServiceIT` — `persistSessionSummary_vectorStoreFailure_rollsBack` (падение
`storeSummaryEmbedding` откатывает `summaries` и `summaries_fts`) и
`persistSessionSummary_embedFailure_writesNothing` (падение `embed` до транзакции ничего не пишет);
`ArtifactVectorIT.storeArtifactEmbedding_repeatedForSameId_keepsSingleVector`;
`SummaryRegenerationServiceTest.regenerate_embedFailure_propagatesAndDoesNotMark`;
`ArtifactServiceTest.save_computesVectorBeforeTakingWriteLock`;
`SummaryServiceTest.persistRevision_incrementsRevisionAndInheritsFields`.

## Что НЕ делается

- Пересчёт вектора при правке саммари и `content_hash` для L1/L2 — шаг 05-02 (audit-fixup).
- Асинхронный бэкфилл, миграция `vec_embeddings` под хэш текста.

## Итог

Выполнено. `./gradlew build` — SUCCESS, **553 теста** (было 550), 0 провалов. Ни одного `embed(`
внутри `withWriteLock`; `index*`-методы удалены.
