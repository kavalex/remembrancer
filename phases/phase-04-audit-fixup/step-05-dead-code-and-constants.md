# Шаг 04-05: Мёртвый код и дублирование констант

## Мета

| | |
|---|---|
| **Шаг** | 04-05 (audit-fixup) |
| **Фаза** | Phase 4 — Audit Fixup |
| **Сложность** | низкая |
| **Обязательность** | желательный |
| **Зависит от** | 04-04 |
| **Разблокирует** | 04-06 |

## Цель

Убрать код без потребителей и свести повторяющиеся константы в одно место
(`docs/ENGINEERING.md` §8, §3.3).

## Что удаляется и почему

| Артефакт | Обоснование |
|---|---|
| `EmbeddingRepository.indexedEntityIds(String)` + реализация + IT-тест | 0 вызовов в main; `countByScope` покрывает диагностику |
| `ReindexService.ReindexReport.total()` | 0 вызовов; `ReindexReport` остаётся 2-компонентным |
| `SessionListService.byTopic` + `SessionRepository.findByTopic` + реализация + 2 IT-теста | UI-точки входа для списка сессий по теме нет; фильтрация саммари по теме реализована в шаге 04 |
| Ключи i18n `summary.delete.done`, `summary.reassign.done` | 0 вызовов `i18n.get` — представления обновляются молча |

`SessionRepositoryIT`: тесты `findByTopic_filtersAndOrders` и `findByTopic_unknownTopicReturnsEmptyList`
удалены; `findByTopic_doesNotSeeUncommittedRowsFromAnotherTemplate` переименован в
`readPoolSeesRowsWrittenByWriterPool` и проверяет то же свойство через `findRecent(10)`.

## Константы

1. `services/EmbeddingService`: `public static final String SUMMARY_SCOPE = "summary";` с javadoc
   (D-VEC-EMBEDDINGS-ONE-TABLE); три литерала `"summary"` → константа.
2. `services/EmbeddingIndexService`, `services/VectorSearchService`: локальные `SUMMARY_SCOPE`
   удалены, использования → `EmbeddingService.SUMMARY_SCOPE`.
3. `ui/UiFormats` (новый, package-private `final class`, приватный конструктор):
   `static final DateTimeFormatter LIST_DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ROOT)`
   и `static String formatDateTime(Instant)` через `LocalDateTime.ofInstant(instant, ZoneId.systemDefault())`.
   Javadoc: `DateTimeFormatter` неизменяем и потокобезопасен, пересоздавать не нужно.
4. `ui/SessionListView.formatDate`, `ui/SummaryView.formatDate`, `ui/ChatCommandHandler`
   (константа `DATE_FORMAT` удалена) делегируют в `UiFormats.formatDateTime`.

## Критерий завершения

- `grep -rn "indexedEntityIds\|ReindexReport.total\|summary.delete.done\|summary.reassign.done"
  src/` → пусто.
- `grep -rn "DateTimeFormatter.ofPattern" src/main/java/kavalex/remembrancer/ui/` → только `UiFormats`.
- `grep -rn '"summary"' src/main/java/kavalex/remembrancer/services/` → только объявление константы.
- `./gradlew build` зелёный.
