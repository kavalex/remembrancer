# Шаг 04-04: Клик по теме — список саммари

## Мета

| | |
|---|---|
| **Шаг** | 04-04 (audit-fixup) |
| **Фаза** | Phase 4 — Audit Fixup |
| **Сложность** | средняя |
| **Обязательность** | обязательный |
| **Зависит от** | 04-03 (`SessionListView`), 02-04 (`TopicTreeView`) |
| **Разблокирует** | 04-05 |

## Цель

Закрыть критерий фазы 4 (`docs/ROADMAP.md` §7: «клик на теме — список саммари»): дерево тем
становится навигацией по саммари, а не декоративной панелью.

## Что уже есть

`ui/TopicTreeView` — `@Slf4j @Component @RequiredArgsConstructor`, deps `I18n` + `TopicUiService`,
lazy `ensureBuilt()`, `refresh()` строит `TreeItem<String>` из `topicUiService.activeTopics()`.
**Обработчика выбора нет.**

`storage/SummaryRepository.findRecentByTopic` отсутствовал; `SessionRepository.findByTopic`
и `SessionListService.byTopic` существовали, но вызовов в main не имели (удалены в шаге 05 —
для списка сессий по теме UI-точки входа нет).

`ui/MainWindow` собирает `SplitPane(leftColumn: topicTreeView + summaryView, VERTICAL, 0.4)`.

## Решения

- `TreeView<TopicNode>` вместо `TreeView<String>` — нужен и `topicId`, и подпись. Вложенный
  `record TopicNode(String topicId, String label)`; наследовать record нельзя, попытка
  `class TopicSummaryAll extends TopicSummary` не компилируется.
- Первый узел — «Все темы» (`TopicNode(null, i18n.get("topic.tree.all"))`); выбор уходит как `null`.
- Связывание — в `MainWindow` (`topicTreeView.setTopicSelectedHandler(summaryView::showTopic)`),
  а не в `services`: направление зависимости `ui → services` сохраняется, `services` о `ui` не знает.
- Отдельный запрос `findRecentByTopic` (`level = 'L1' AND superseded_by IS NULL`), потому что
  `findByTopic` используется поиском и должен видеть все уровни и ревизии.

## Задачи

1. `storage/SummaryRepository`: `List<SummaryRow> findRecentByTopic(String topicId, int limit)`
   с javadoc о контракте списка (только актуальные L1).
2. `storage/JdbcSummaryRepository`:
   `SELECT_PREFIX + " WHERE topic_id = ? AND level = 'L1' AND superseded_by IS NULL
   ORDER BY created DESC, summary_id LIMIT ?"` на `readJdbcTemplate`.
3. `services/SummaryService`: `public List<SummaryRef> recentByTopic(String topicId, int limit)`
   (`findRecentByTopic` → `toRef`, DEBUG-лог с `topicId` и `limit`).
4. `ui/TopicTreeView`: `TreeView<TopicNode>`, `Consumer<String> topicSelectedHandler` +
   `setTopicSelectedHandler`, «Все темы» первым узлом, cell factory по `label()`, listener выделения
   вызывает handler (для «Все темы» — `null`). Javadoc: ссылка на шаг, FR-M-06, объяснение инверсии.
5. `ui/SummaryView`: поле `topicFilter`; `refresh()` выбирает `recentSummaries` или
   `recentByTopic`; `public void showTopic(String topicId)` сбрасывает выделение, чистит detail и
   вызывает `refresh()`.
6. `ui/MainWindow`: `topicTreeView.setTopicSelectedHandler(summaryView::showTopic);`
7. i18n: ключ `topic.tree.all` в три бандла (`Все темы` / `All topics`).
8. Тест `SummaryServiceTest.recentByTopic_usesFilteredRepositoryQuery`.

## Критерий завершения

- Клик по теме в дереве фильтрует список в `SummaryView`; «Все темы» возвращает полный список.
- `SummaryServiceTest` — 14 тестов, 0 провалов.
- `./gradlew build` зелёный (ArchUnit: `ui` не зависит от `storage`).
