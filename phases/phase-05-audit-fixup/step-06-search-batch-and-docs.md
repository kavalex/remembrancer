# Шаг 05-06: Пакетная загрузка саммари и документация модальности

## Мета

| | |
|---|---|
| **Шаг** | 05-06 (audit-fixup) |
| **Фаза** | Phase 5 — Audit Fixup |
| **Сложность** | низкая |
| **Обязательность** | обязательный |
| **Зависит от** | 05-05 (audit-fixup) |
| **Разблокирует** | закрытие итерации |

## Цель

Убрать N+1 в `SearchService` и задокументировать отклонение модальности редактора.

## Что уже есть

- `services/SearchService` (ctor `(SummaryRepository, ArtifactRepository, KnowledgeRepository, VectorSearchService)`,
  `RRF_K=60`, `RRF_DEPTH=50`): `rank(...)` строит `Map<String,Double> summaryScores` и затем в цикле
  вызывает `summaryRepository.findById(summaryId).orElse(null)` — до `2 × RRF_DEPTH = 100` запросов.
- Артефакты и знания уже грузятся пакетно: `artifactRepository.findByIds(ids)` /
  `knowledgeRepository.findByIds(ids)` → `Map<String, …>`.
- `storage/SummaryRepository` **не имеет** `findByIds`; есть `findById`, `findRecent`,
  `findByTopic`, `findBySession`, `findWithoutEmbedding`, `searchIds`, `countByLevels`,
  `updateContentAndRevision`, `deleteById`, `updateTopicId`, `markSuperseded`, `rebuildSearchIndex`.
- `JdbcSummaryRepository` — паттерн `findByIds` есть у соседей: `IN (?, …)` через
  `Collections.nCopies`, пустой/`null` список → `List.of()`.
- `ui/MarkdownEditorDialog:108` — `Modality.APPLICATION_MODAL`; спека `phases/phase-05/step-09-ui-editor.md`
  предписывала `WINDOW_MODAL`. Реализация строже (блокирует всё приложение), отклонение не
  задокументировано.

## Задачи

1. **`storage/SummaryRepository`** — добавить
   `List<SummaryRow> findByIds(List<String> summaryIds);` с javadoc в стиле соседей
   («пустой или `null` список → пустой результат»).
2. **`storage/JdbcSummaryRepository`** — реализовать через `readJdbcTemplate.query(...)` с
   `SELECT_PREFIX + " WHERE summary_id IN (" + placeholders + ")"`.
3. **`services/SearchService.rank`** — заменить цикл `findById` на один вызов
   `summaryRepository.findByIds(List.copyOf(summaryScores.keySet()))` + `Map<String, SummaryRow>`;
   отсутствующие строки по-прежнему отбрасываются. Порядок сортировки не меняется
   (`score desc` → `KIND_PRIORITY.indexOf(kind)` → `entityId`).
4. **`ralph/DECISIONS.md`** — запись `## 05-auditfix/06` (тип `deviated`): почему оставлен
   `APPLICATION_MODAL` (редактор — модальное окно поверх всего приложения; `WINDOW_MODAL` допускал бы
   открытие второго диалога из другой сцены и две одновременные правки одного документа).
5. **`phases/phase-05-audit-fixup/README.md`** — статус «ЗАВЕРШЕНО (дата)», отметки по шагам.

## Ссылки

`docs/ARCHITECTURE.md` (RRF-слияние), `docs/INVARIANTS.md` I-19;
`phases/phase-05/step-09-ui-editor.md` (исходная спека модальности);
`ralph/DECISIONS.md` D-VEC-EMBEDDINGS-ONE-TABLE.

## Критерий завершения

```bash
./gradlew build   # SUCCESS
```

```bash
grep -n "findById" src/main/java/kavalex/remembrancer/services/SearchService.java   # пусто
grep -n "findByIds" src/main/java/kavalex/remembrancer/storage/SummaryRepository.java   # есть
```

Тесты: `SearchServiceTest` — существующие тесты зелёные с новым батч-методом (в `setUp`/тестах
`findByIds` вместо `findById`); новый тест `search_missingSummaryRow_isSkipped`;
`SummaryRepositoryIT` (или `SummarySearchIT`) — `findByIds` возвращает только запрошенные строки,
пустой и `null` список → пусто. `SearchServiceTest.search_artifactAndKnowledgeStillBatch` —
проверка, что все три канала используют батч.

## Что НЕ делается

- Замена `SearchHit` на проекцию с уже выбранными полями.
- Кэш результатов поиска, пагинация выдачи.
