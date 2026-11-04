# Phase 05 — Audit Fixup

**Статус: ЗАВЕРШЕНО (2026-11-05).** Аудит реализации фазы 05 выявил 10 дефектов; все закрыты
шестью шагами. `./gradlew build` после каждого шага — SUCCESS, итог — **565 тестов, 0 провалов**.

Каталог **вне нумерации фаз** (`phase-NN`), в [`docs/INDEX.md`](../../docs/INDEX.md) как фаза
ralph **не регистрируется** и ralph-loop **не запускает** его автоматически. Шаги выполняются
**вручную**, последовательно, с прогоном `./gradlew build` после каждого шага.

## Зачем

1. **`embed()` под writer-локом** (`docs/ENGINEERING.md` §3.5, D-CONCURRENCY). `ArtifactService.save`,
   `SummaryService.persistSessionSummary` и `SummaryService.persistRevision` вызывали
   `indexArtifact`/`indexSummary` внутри `withWriteLock` + транзакции, а те выполняют HTTP-вызов
   Ollama (`EmbeddingService.embed`). Единственный writer-коннект блокировался на время сетевого
   вызова, а по таймауту откатывалась вся транзакция. При этом javadoc `storeArtifactEmbedding`
   прямо требует обратного. Знания и `ArtifactService.updateContent` были сделаны правильно.
2. **Правка саммари не пересчитывала эмбеддинг, и `/reindex` это не лечил.**
   `SummaryService.applyEdit` менял только `content` (и `revision`/`content_hash` для L3), а
   `EmbeddingIndexService.backfill()` берёт `SummaryRepository.findWithoutEmbedding()` — строки
   **без** вектора. Устаревший вектор в выборку не попадает, `verifyConsistency()` сравнивает
   только счётчики. Критерий фазы 05 в `docs/INDEX.md` («пересчёт эмбеддингов, включая саммари»)
   для саммари не выполнялся, а запись `ralph/DECISIONS.md` §05/09 п.5 утверждала обратное.
   Побочно: L1/L2-правка не обновляла `content_hash`, из-за чего
   `ArchiveProcessingService.createSummary` (`findBySessionAndHash`) создавал дубликат.
3. **`/knowledge add` и `/knowledge open` не открывали редактор** (WF-17, `docs/README.md`):
   выводили текст и подсказку `/edit knowledge <id>` вместо `MarkdownEditorDialog`.
4. **Блокирующие SQL-чтения в FX-потоке** во всех трёх списках (`KnowledgeListView`,
   `ArtifactListView`, `SummaryView`): `refresh()` и `showDetail()` ходили в БД синхронно, тогда
   как удаление/перепривязка уже использовали `executor.execute` + `Platform.runLater`.
5. **Сообщения валидатора не локализованы**: `EditorValidator` бросал русские литералы, ключи
   `edit.validation.soul`/`edit.validation.profile` лежали в бандлах без единого обращения; в
   en-локали пользователь видел русский текст.
6. **javadoc `KnowledgeService.catalog(...)` врёт**: обещает «последние `limit` знаний», а
   `JdbcKnowledgeRepository.findAll/findByCategory` сортируют по `display_name`.
7. **Мёртвый код** (`docs/ENGINEERING.md` §8): недостижимая проверка в `promoteFromArtifact`,
   избыточный `.filter(source='template')` после `findBySource("template")`, нигде не вызываемый
   `KnowledgeCommandHandler.hints()`/`KnowledgeService.commandHints()`.
8. **`MarkdownEditorDialog` — `APPLICATION_MODAL`** вместо `WINDOW_MODAL` из спеки 05-09;
   отклонение не задокументировано.
9. **N+1 в `SearchService.rank`**: `summaryRepository.findById` в цикле (до 100 запросов), тогда
   как артефакты и знания грузятся пакетно через `findByIds`.
10. **`KnowledgeListView` без теста** — единственный новый UI-класс фазы без regression-guard на
    кнопку «Редактировать».

## Ключевые ограничения, выясненные при аудите

- **L3 нельзя индексировать.** `EmbeddingIndexService.INDEXED_LEVELS = List.of("L1","L2")`,
  `findWithoutEmbedding()` фильтрует `level IN ('L1','L2')`, `verifyConsistency()` сравнивает
  `countByLevels(L1,L2)` с `countByScope('summary')`. Индексация L3 рассогласовала бы счётчики
  навсегда → вечный WARN в `EmbeddingBackfillRunner`.
- **Staleness вектора не обнаружить** без миграции: `vec_embeddings` не хранит хэш текста, а
  `updated_at` — auxiliary-колонка `+`, которая не годится в KNN-`WHERE`. Исправляется только
  пересчётом при записи; остаточные расхождения — известное ограничение.

## Шаги

Шаги строго последовательны. Формат файлов — как в `phases/phase-NN/step-MM-*.md`.

| Шаг | Файл | Содержание |
|---|---|---|
| 01 | [`step-01-embedding-outside-lock.md`](step-01-embedding-outside-lock.md) | `embed()` вынесен из writer-лока: `index*` удалены, `prepareRevision` + `persistRevision(row, vector)` |
| 02 | [`step-02-summary-edit-reindex.md`](step-02-summary-edit-reindex.md) | `applyEdit` пересчитывает вектор L1/L2 и обновляет `content_hash`; слияние `updateContent`/`updateContentAndRevision` |
| 03 | [`step-03-validation-i18n.md`](step-03-validation-i18n.md) | `ValidationException` с `messageKey`, локализация `EditorValidator`, javadoc `catalog` |
| 04 | [`step-04-knowledge-editor-and-cleanup.md`](step-04-knowledge-editor-and-cleanup.md) | `/knowledge add|open` открывают редактор; мёртвый код; `docs/INDEX.md` |
| 05 | [`step-05-fx-threading-and-tests.md`](step-05-fx-threading-and-tests.md) | `ui/FxTasks`, асинхронные чтения в трёх панелях, `KnowledgeListViewTest` |
| 06 | [`step-06-search-batch-and-docs.md`](step-06-search-batch-and-docs.md) | `SummaryRepository.findByIds` + батч в `SearchService`; модальность в DECISIONS |

Все шесть шагов выполнены; коммиты `5ad8325`, `9f75bbf`, `918be43`, `ec68e08`, `d4cd7cf`
и финальный по шагу 06.

## Критерий завершения итерации

1. `./gradlew build` зелёный после каждого шага; ArchUnit без замечаний.
2. Ни одного `embed(` внутри `withWriteLock` в `src/main`.
3. Правка L1/L2-саммари пересчитывает вектор и `content_hash`; L3 — только `revision`/`content_hash`.
4. `ralph/DECISIONS.md` не содержит ложного утверждения «расхождение индекса лечится `/reindex`».
5. `grep -rn "Repository\|JdbcTemplate\|vec_embeddings" src/main/java/kavalex/remembrancer/ui/` — пусто.
6. В `src/main` не осталось мёртвого кода из списка шага 04.
7. Бандлы `messages*.properties` остаются key-identical.

## Что НЕ делается в этой итерации

- Миграция `vec_embeddings` под хэш текста (обнаружение устаревших векторов) — будущая фаза.
- Перевод `SessionListView`, `TopicTreeView`, `ChatCommandHandler` на `ui/FxTasks` — follow-up.
- Индексация L3-саммари — Phase 8 (`08-04`).
- HTTP-обновление знаний по `sources` — Phase 11 (`11-02`).
- Tab-автодополнение `/knowledge` — не реализовано и не планировалось в фазе 05.
