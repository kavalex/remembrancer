# Шаг 05-05: Асинхронные чтения в UI и тест списка знаний

## Мета

| | |
|---|---|
| **Шаг** | 05-05 (audit-fixup) |
| **Фаза** | Phase 5 — Audit Fixup |
| **Сложность** | средняя |
| **Обязательность** | обязательный |
| **Зависит от** | 05-04 (audit-fixup) |
| **Разблокирует** | 05-06 (audit-fixup) |

## Цель

Убрать блокирующие SQL-чтения из JavaFX Application Thread в трёх панелях и закрыть
regression-guard на кнопку «Редактировать» в `KnowledgeListView`.

## Что уже есть

- `ui/KnowledgeListView` (`CATALOG_LIMIT=200`; ctor `(I18n, KnowledgeService, EditCoordinator)`):
  `refresh()` синхронно вызывает `knowledgeService.catalog(200)`; `showDetail(KnowledgeRef)` —
  `knowledgeService.findDetail(...)` из слушателя `selectedItemProperty`.
- `ui/ArtifactListView` (`RECENT_LIMIT=200`; ctor `(I18n, ArtifactService, TopicUiService, EditCoordinator, TaskExecutor)`):
  `refresh()` → `artifactService.recent(...)`; `showDetail` → `artifactService.findDetail(...)`;
  `onReassign` → `topicUiService.activeTopics()`. Удаление/перепривязка уже идут через
  `executor.execute` + `Platform.runLater`.
- `ui/SummaryView` (`RECENT_LIMIT=50`): `refresh()` → `summaryService.recentSummaries/recentByTopic`;
  `showDetail` → `summaryService.findDetail(...)`; `onReassign` → `topicUiService.activeTopics()`.
- `config/ExecutorConfig`: `chatExecutor` (`chat-llm-`) и `preFlightExecutor` (`pre-flight-`) —
  `ThreadPoolTaskExecutor`, core=max=1, daemon.
- `ChatView.showError/showInfo` **не** оборачивают в `Platform.runLater` — вызывающий обязан быть на FX.
- `ArchitectureTest.noNewExecutors` запрещает только `Executors.new*`; `javafx.concurrent.Task`
  безопасен.
- Образец правильного паттерна: `SessionListView.onCreate/onRegenerate/onDelete` —
  `executor.execute(...)` + `Platform.runLater(...)` + `log.error` + `showError`.
- `KnowledgeListViewTest` отсутствует (единственный новый UI-класс фазы 05 без теста);
  `ArtifactListViewTest` — образец (JavaFX `Platform.startup` в `@BeforeAll`, `lenient()` i18n-стаб,
  доступ к приватным полям через reflection).

## Задачи

1. **`ui/FxTasks`** — новый `final`-класс-утилита (не бин):
   ```java
   public static <T> void run(TaskExecutor executor, Supplier<T> work,
                              Consumer<T> onSuccess, Consumer<Throwable> onError)
   ```
   Внутри — `javafx.concurrent.Task<T>`: `call()` → `work.get()`; `setOnSucceeded` →
   `Platform.runLater(() -> onSuccess.accept(getValue()))`; `setOnFailed` →
   `Platform.runLater(() -> onError.accept(getException()))`. Ошибки `work.get()` ловятся самим
   `Task` (переходят в `onFailed`). Javadoc: почему `Task`, а не `CompletableFuture`
   (`Task` уже маршалит в FX-поток и не требует своего executor'а).
2. **`ui/KnowledgeListView`** — `refresh()` и `showDetail(...)` через `FxTasks.run(executor, ...)`;
   `executor` добавить в конструктор (`@Qualifier("chatExecutor") TaskExecutor` последним).
   Выбор элемента снимать на FX-потоке **до** отправки задачи; по завершении — `updateButtons()`.
3. **`ui/ArtifactListView`** — `refresh()`, `showDetail(...)`, `onReassign` (загрузка тем) через
   `FxTasks`; поля, изменяемые из фонового потока, трогать только внутри `onSuccess`.
4. **`ui/SummaryView`** — `refresh()`, `showDetail(...)`, `onReassign` — то же.
5. **`KnowledgeListViewTest`** (новый, JavaFX): моки `I18n`, `KnowledgeService`, `EditCoordinator`,
   inline-`TaskExecutor`; тесты:
   - `selectingKnowledge_enablesEditButton` (regression-guard: disabled → enabled);
   - `emptyCatalog_keepsEditButtonDisabled`;
   - `editButton_opensEditorWithSelectedId`;
   - `refresh_showsCountFromService`.
6. **`ArtifactListViewTest`** — обновить под новый ctor (inline-`TaskExecutor`) и прокачивать
   очередь FX после `refresh()`/выбора, т.к. результат приходит через `onSuccess`.

## Ссылки

`docs/ENGINEERING.md` §3.5 (пулы потоков), §3.4 (диагностика не валит старт);
`docs/ARCHITECTURE.md` (UI-слой поверх сервисов); `ralph/DECISIONS.md` D-CONCURRENCY.

## Критерий завершения

```bash
./gradlew build   # SUCCESS
```

```bash
grep -n "knowledgeService\.\|artifactService\.\|summaryService\." src/main/java/kavalex/remembrancer/ui/KnowledgeListView.java
# только внутри лямбд, переданных в FxTasks.run
```

Тесты: `KnowledgeListViewTest` (6 тестов), обновлённый `ArtifactListViewTest` (inline-executor
плюс прокачка FX-очереди), `ArchitectureTest` зелёный (`noNewExecutors`).
Отдельного `SummaryViewTest` в проекте нет и не заводится в этом шаге: `SummaryView` — самая
старая панель, её покрытие остаётся на уровне `SummaryService`-тестов (см. «Что НЕ делается»).

## Что НЕ делается

- Перевод `SessionListView`, `TopicTreeView`, `ChatCommandHandler`, `TopicPresenter` — follow-up
  (тот же дефект, но вне рамок аудита фазы 05).
- Виртуализация списков, пагинация, кэширование каталога знаний.
- `SummaryViewTest` — панель не имеет UI-теста ни до, ни после шага; дефект threading
  в ней закрыт тем же `FxTasks`, проверка — ручная.
