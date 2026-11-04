# Шаг 05-04: Редактор из `/knowledge` и чистка мёртвого кода

## Мета

| | |
|---|---|
| **Шаг** | 05-04 (audit-fixup) |
| **Фаза** | Phase 5 — Audit Fixup |
| **Сложность** | низкая |
| **Обязательность** | обязательный |
| **Зависит от** | 05-03 (audit-fixup) |
| **Разблокирует** | 05-05 (audit-fixup) |

## Цель

Вернуть соответствие WF-17: после `/knowledge add` и по `/knowledge open` открывается
`MarkdownEditorDialog`; убрать мёртвый код, накопившийся в фазе 05.

## Что уже есть

- `ui/KnowledgeCommandHandler` (ctor `(KnowledgeService, KnowledgeInitializer, ChatView, I18n, @Qualifier("chatExecutor") TaskExecutor)`;
  константы `CATALOG_LIMIT=20`, `STALE_LIMIT=20`, `SELF`, `ALL`; `handle(String[])`, `hints()`).
  - `handleAdd` (≈117-137): `createRef(category, "global", displayName, "", null, "user")`,
    затем `showInfo(knowledge.added + "\n" + knowledge.hint.open)`.
  - `handleOpen` (≈139-158): печатает `displayName [category]` + тело + `knowledge.hint.open`.
- `ui/EditCoordinator.open(EditEntity, String)` — открывает диалог асинхронно (загрузка на
  `chatExecutor`, показ на FX).
- WF-17 (`docs/WORKFLOWS.md` §19): `add` → INSERT (`review_after = now + 3 мес`, без `verified_at`) →
  **открытие в `MarkdownEditorDialog`** → сохранение через `EditService` (WF-23).
  `docs/README.md`: «`/knowledge open <id>` — открыть знание во внешнем редакторе».
- Мёртвый код:
  - `KnowledgeService.promoteFromArtifact` (≈141-145) — недостижимая проверка
    `if (display == null || display.isBlank())`, т.к. `name` уже вычислен из непустого `artifact.title()`;
  - `KnowledgeInitializer.refresh` (≈207-209) — `.filter(row -> SOURCE_TEMPLATE.equals(row.source()))`
    сразу после `findBySource(SOURCE_TEMPLATE)`;
  - `KnowledgeCommandHandler.hints()` → `KnowledgeService.commandHints()` — вызов только в
    `KnowledgeCommandHandlerTest`; автодополнения в `ChatView` нет (обычный `TextField`).
- `docs/INDEX.md:164` (строка шага 05-05) содержит «автодополнение `/knowledge`», которого нет.
- **Оставить как есть:** `KnowledgeService.delete(String)` (javadoc: контракт порта для Phase 6+,
  покрыт `KnowledgeVectorIT`), `ArtifactRow.SOURCE_USER`/`SOURCE_WEB_SEARCH` (значения CHECK-схемы).

## Задачи

1. **`ui/KnowledgeCommandHandler`** — добавить `EditCoordinator editCoordinator` в конструктор
   **последним перед** `@Qualifier("chatExecutor") TaskExecutor`.
   - `handleAdd`: после успешного `createRef(...)` показать `knowledge.added`, затем
     `Platform.runLater(() -> editCoordinator.open(EditEntity.KNOWLEDGE, created.knowledgeId()))`.
     Подсказку `knowledge.hint.open` в `add` больше не печатать.
   - `handleOpen`: вместо печати тела — `Platform.runLater(() -> editCoordinator.open(EditEntity.KNOWLEDGE, id))`;
     при отсутствии записи — `knowledge.notFound`.
   - Javadoc класса: сослаться на WF-17.
2. **Удалить мёртвый код**:
   - `KnowledgeService.promoteFromArtifact` — убрать недостижимую проверку;
   - `KnowledgeInitializer.refresh` — убрать избыточный `.filter(...)`;
   - `KnowledgeCommandHandler.hints()` и `KnowledgeService.commandHints()` — удалить вместе с
     тестом `KnowledgeCommandHandlerTest.hints_returnsSubcommands` (или эквивалентным).
3. **`docs/INDEX.md:164`** — убрать упоминание «автодополнение `/knowledge`» (шаг 05-05 выполнен
   без него).
4. **`ui/ChatCommandHandlerTest`** / `KnowledgeCommandHandlerTest` — обновить конструирование
   хендлера (новый аргумент `EditCoordinator`), добавить проверки:
   `add` открывает редактор; `open` открывает редактор; `open` для отсутствующего id — `knowledge.notFound`.

## Ссылки

`docs/WORKFLOWS.md` WF-17, WF-23; `docs/REQUIREMENTS.md` FR-K-09, FR-EDIT-01;
`docs/README.md` (команды `/knowledge`); `docs/ENGINEERING.md` §8 (мёртвый код).

## Критерий завершения

```bash
./gradlew build   # SUCCESS
```

```bash
grep -rn "commandHints\|knowledge.hint.open" src/main/java/kavalex/remembrancer/   # пусто
grep -n "автодополнение" docs/INDEX.md   # только строка фазы 14
```

Тесты: `KnowledgeCommandHandlerTest` — `add_createsSkeletonKnowledge` (проверяет
`verify(editCoordinator).open(KNOWLEDGE, "kn-new")`), `open_existing_opensEditor`,
`open_missing_showsNotFound` (`verify(editCoordinator, never()).open(any(), any())`);
`KnowledgeServiceTest` — тесты `promoteFromArtifact` остаются зелёными после удаления
недостижимой ветки, `commandHints_containsAllSubcommands` удалён;
`KnowledgeInitializerTest` — `refreshTemplates_readsOnlyTemplateRows` (порт `findBySource`
возвращает только `source='template'`; защита от пользовательских строк лежит в SQL и
покрыта `KnowledgeInitializerIT.refreshTemplates_restoresDeletedRowAndKeepsUserRows`).

## Что НЕ делается

- Удаление знания из UI — FR-K не требует, `KnowledgeService.delete` остаётся как контракт порта.
- Tab-автодополнение `/knowledge` — не реализуется (нет в требованиях).
