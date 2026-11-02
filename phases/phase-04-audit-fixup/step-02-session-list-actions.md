# Шаг 04-02: Включение кнопок саммари в экране сессий

## Мета

| | |
|---|---|
| **Шаг** | 04-02 (audit-fixup) |
| **Фаза** | Phase 4 — Audit Fixup |
| **Сложность** | низкая |
| **Обязательность** | обязательный |
| **Зависит от** | 04-03 (`SessionListView`) |
| **Разблокирует** | 04-03 |

## Цель

Кнопки «Перегенерировать» и «Удалить» должны включаться сразу после выбора саммари и работать
с тем саммари, которое было выбрано в момент нажатия (`docs/ENGINEERING.md` §3.5).

## Что уже есть

`ui/SessionListView`: deps `I18n`, `SessionListService`, `ArchiveProcessingService`,
`@Qualifier("chatExecutor") TaskExecutor`. Поля `root`/`sessionList`/`summaryList`/`summaryStatus`/
`createButton`/`regenerateButton`/`deleteButton`/`built`; lazy `ensureBuilt()`.

Listener есть только у `sessionList`:
`sessionList.getSelectionModel().selectedItemProperty().addListener((obs, oldV, newV) -> loadSummaries(newV));`

`updateButtons()` = `createButton.setDisable(session == null); regenerateButton.setDisable(summary == null);
deleteButton.setDisable(summary == null);` — вызывался из `refresh()`, `loadSummaries()` и listener'а
списка сессий, то есть **выбор саммари не менял состояние кнопок**.

Эталон в проекте — `ui/SummaryView`:
`list.getSelectionModel().selectedItemProperty().addListener((obs, oldV, newV) -> { showDetail(newV); updateActionButtons(); });`

`onRegenerate()`/`onDelete()` перечитывали `sessionList.getSelectionModel().getSelectedItem()`
внутри `Platform.runLater` (то есть в FX-потоке — нарушения нет, но при переключении сессии
пользователем перезагружался чужой список).

## Задачи

1. После `summaryList.setCellFactory(...)` добавить:
   `summaryList.getSelectionModel().selectedItemProperty().addListener((obs, oldV, newV) -> updateButtons());`
2. `onRegenerate()` и `onDelete()`: захватывать **и** `SummaryRef summary`, **и** `SessionRef session`
   на FX-потоке до `executor.execute`; проверять `if (summary == null || session == null) return;`;
   в `Platform.runLater` вызывать `loadSummaries(session)` вместо повторного чтения селекции.
3. `SessionListViewTest` (новый): `Platform.startup` через `AtomicBoolean` + `CountDownLatch`
   (паттерн `ChatControllerTest`), `lenient().when(i18n.get(anyString())).thenAnswer(call -> call.getArgument(0))`,
   доступ к приватным полям через рефлексию. Тесты:
   - `selectingSummaryEnablesRegenerateAndDelete`: после `refresh()` кнопки disabled; выбор сессии →
     список саммари заполнен, кнопки всё ещё disabled; выбор саммари → обе enabled;
   - `createButtonRequiresSelectedSession`.

## Факты о DTO

- `SummaryRef` — record из **3** компонентов: `(String summaryId, Instant created, String snippet)`.
- `SessionRef` — record из **8** компонентов: `(String sessionId, Instant startedAt, Instant endedAt,
  String topicId, String topicDisplayName, int messageCount, String endReason, boolean processed)`.

## Критерий завершения

- В `SessionListView` у `summaryList` есть listener, вызывающий `updateButtons()`.
- `SessionListViewTest` — 2 теста, 0 провалов.
- `./gradlew build` зелёный.
