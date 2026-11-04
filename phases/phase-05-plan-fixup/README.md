# Phase 05 — Plan Fixup

**Статус: ЗАВЕРШЕНО (2026-11-04).** Правки внесены только в спецификации шагов
(`phases/phase-05/step-03..09`); код фазы 05 ещё не написан.

Каталог **вне нумерации фаз** (`phase-NN`), в [`docs/INDEX.md`](../../docs/INDEX.md) как фаза
ralph **не регистрируется** и ralph-loop **не запускает** его автоматически. Это превентивная
правка плана, а не реализация: ralph-цикл стартует с `05-01` уже по исправленным спецификациям.

## Зачем

Проверка готовности фазы 05 (2026-11-04) выявила четыре дефекта спецификаций. Все они —
**межшаговые контракты**, поэтому чинить их по ходу реализации (три независимых решения в
`05-03`, `05-06`, `05-08`) означало бы получить три несовместимых варианта.

1. **Противоречие про пустой `content`.** `step-03` требовал непустой `content` в `create`
   (и тест «пустой `content` → `IllegalArgumentException»), а `step-06` создаёт запись
   `/knowledge add` именно с `content=""` — иначе нарушается WF-17 (`add` сразу открывает
   редактор). Требование непустого содержимого есть только у `updateContent`.
2. **`embed()` падает на каркасе знания.** `EmbeddingService.embed` бросает
   `IllegalArgumentException` на пустой текст. При `content=""` индексный текст
   `displayName + "\n\n"` — `isBlank()`, поэтому `/knowledge add` падал бы внутри транзакции,
   а `backfillKnowledge()` — на каждом `/reindex` и каждом старте через `EmbeddingBackfillRunner`.
3. **`/knowledge refresh all` нечем читать.** `step-06` требует перебрать строки с
   `source='template'`, но порт `KnowledgeRepository` из `step-03` такого метода не объявляет.
4. **`KnowledgeCategory` объявлен в `storage/`.** ArchUnit запрещает `ui → storage` и
   `core → storage`, а `ui` (парсинг категории в `KnowledgeCommandHandler`, рендер в
   `KnowledgeListView`) и `core` (`listKnowledge`) категорию используют. Одновременно
   `storage` не может зависеть от `services`, поэтому `KnowledgeRow` не может держать enum.

## Что изменено

Правки внесены в файлы шагов (они остаются единственным источником истины):

| Файл | Изменения |
|---|---|
| [`step-03-knowledge-model.md`](../phase-05/step-03-knowledge-model.md) | `KnowledgeCategory` → `services/`; `KnowledgeRow.category` → `String`; `findByCategory(String)`; добавлены `findBySource(String)` и `findByIds(List<String>)`; `create` разрешает пустой `content`; правила `slugFor` (понятная ошибка на нетранслитерируемое имя, обрезка до 50 с учётом суффикса коллизии); тесты и примечания |
| [`step-04-knowledge-initializer.md`](../phase-05/step-04-knowledge-initializer.md) | `readTemplate(KnowledgeCategory)` как единственная точка разрешения шаблона; `refreshTemplates()` для `/knowledge refresh all`; `refreshSelf()` — частный случай; H1 шаблона = `display_name`; семантика Phase 5 (без сети) |
| [`step-05-knowledge-tools.md`](../phase-05/step-05-knowledge-tools.md) | Уточнение: `KnowledgeCategory` живёт в `services`, поэтому `core` импортирует его напрямую |
| [`step-06-knowledge-commands.md`](../phase-05/step-06-knowledge-commands.md) | Таблица команд `refresh self|all|<id>` переписана на `refreshSelf`/`refreshTemplates`/перечитывание шаблона; семантика без сети; тесты и `KnowledgeCommandsIT`; требование `I18nBundleParityTest` |
| [`step-08-knowledge-vector.md`](../phase-05/step-08-knowledge-vector.md) | `indexText(row)` индексирует каркас по `display_name`; snippet канала знаний падает обратно на `displayName`; тесты на пустой `content` |
| [`step-09-ui-editor.md`](../phase-05/step-09-ui-editor.md) | `SessionEndService.STEP_*` расширяются до `public static final`, добавляется `STEP_PERSIST`; `EditService.isEditingBlocked()` переиспользует их |
| [`ralph/DECISIONS.md`](../../ralph/DECISIONS.md) | Запись `fixup/05` с причинами, отклонёнными альтернативами и проверкой |

## Ключевые решения

- **Каркас знания индексируется по имени.** `indexText(row) = content.isBlank() ? displayName
  : displayName + "\n\n" + content`. Тогда `embed()` никогда не получает пустой текст, каждая
  строка знания имеет ровно один вектор (I-17 держится буквально), а `verifyKnowledge()`
  и `backfillKnowledge()` не нуждаются в спецслучаях.
  Отклонено: «не индексировать до первой правки» — даёт постоянный WARN
  (`countAll()` vs `countByScope("knowledge")`), костыль `TRIM(content) <> ''` в
  `findWithoutEmbedding()` и исключение из инварианта, сформулированного универсально.
- **`refresh` в Phase 5 работает по шаблонам, без сети.** `refresh all` перечитывает
  `workspace/knowledge/<cat>.md` → classpath `knowledge-templates/<cat>.md` и обновляет только
  строки с `source='template'`; отсутствующая шаблонная строка восстанавливается. Строки
  `source='user'` и `source='artifact:<id>'` не трогаются никогда. HTTP-обновление по `sources`
  (FR-K-15 в полном объёме) добавляет Phase 11 (`11-02`, `UrlFetchService`).
- **`KnowledgeCategory` → `services/`.** Прецедент — `services/CheckCategory`/`CheckStatus`,
  которые потребляет `ui/DiagnosticScreen`. В `storage` категория остаётся строкой БД, как
  `SummaryRow.level`/`status`; конвертация — только в `KnowledgeService`.

## Критерий завершения

1. `grep -rn "storage/KnowledgeCategory" phases/phase-05/` — пусто (сам этот каталог
   упоминает строку в описании дефекта, поэтому проверка сужена до спецификаций шагов).
2. `step-03` и `step-06` согласованы: пустой `content` допустим при `create`, запрещён при
   `updateContent`.
3. `refresh all` в `step-06` имеет реализуемый путь чтения (`findBySource`) и исполнителя
   (`refreshTemplates`).
4. `indexText` в `step-08` не может вернуть пустую строку.
5. Отклонения зафиксированы в `ralph/DECISIONS.md`.

## Что НЕ делается

- Код фазы 05 — это работа ralph-цикла (`05-01` … `05-09`).
- HTTP-обновление знаний по `sources` — Phase 11 (`11-02`).
- `docs/INDEX.md` не правится: там фаза 05 остаётся в статусе ⬜, правки касаются только
  спецификаций шагов.
- `phases/phase-04-embedding-router/` — отдельный нереализованный задел, к этой правке
  не относится.
