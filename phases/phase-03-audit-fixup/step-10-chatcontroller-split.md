# Шаг FX-10: Разделение `ChatController` («god object»)

> Фаза **phase-03-audit-fixup**, шаг `10`. Ручной запуск.

## Мета

| Поле | Значение |
|---|---|
| Шаг | `FX-10` |
| Фаза | Phase 03 — Audit Fixup |
| Сложность | высокая |
| Обязательность | обязательный |
| Зависит от | `FX-02`, `FX-03`, `FX-08`, `FX-09` (контроллер уже без мёртвых ветвей и `decision`-импортов) |
| Разблокирует | `FX-11` (тесты команд проще против выделенного обработчика) |

## Цель

`ui/ChatController` разросся до 578 строк и 14 зависимостей: разбор команд, маршрутизация темы, координация LLM-стрима, персист, guardrails, confidence, завершение сессии. Смешение ответственностей затрудняет тестирование и изменение. Разделить на узкие кооператоры (остаются в `ui`, т.к. это UI-координация по `ENGINEERING §1`) и оставить `ChatController` в роли связки/точки входов.

## Что уже сделано (честное состояние)

`ui/ChatController.java` (578 строк): поля `dialogChatClient`, `chatView`, `statusBar`, `sessionService`, `rawPersistService`, `sessionEndService`, `greetingService`, `topicRouter`, `guardrailService` (после `FX-03`), `i18n`, `properties`, `topicUiService`, `topicTreeView`, `chatExecutor`, `streamLock`, `activeSubscription`, `activeAnswer`, `activeSessionId`, `assistantPersisted`.

Методы (линии до правок): `handleCommand`(89), `handleTopicCommand`(124), `handleTopicsCommand`(167), `registerSendHandler`(@PostConstruct,187), `send`(227), `routeTopic`(287), `applyTopicDecision`(301), `runInputGuardrail`(342), `startStream`(390), `persistAssistantSafely`(441), `abortAndPersistPartial`(@Override,457), `onStreamComplete`(471), `applyConfidenceGating`(493), `onStreamError`(506), `requestSessionEnd`(526), `formatGreeting`(555), `onShutdown`(@EventListener,569).

`ChatController` реализует `services.DialogStreamControl` (`abortAndPersistPartial`), вызывается `SessionEndService` перед снапшотом. Это существующий **порт в `services`, реализация в `ui`** — сохранить.

## Задачи

Выделить кооператоры (имена рабочие, все в `ui/`):

1. **`ui.ChatCommandHandler`** — разбор и исполнение команд: `handleCommand(text) -> boolean`, `handleTopicCommand(parts)`, `handleTopicsCommand()`. Зависимости: `SessionService`, `TopicUiService`, `TopicRouter` (для «Без темы»? нет — только `TopicUiService`), `ChatView` (для показа опций/заголовка), `TopicTreeView`, `I18n`, `chatExecutor`. Перенести логику `handleTopicCommand`/`handleTopicsCommand` целиком.
   - `/end` и `/new` вызывают завершение сессии — координация с `requestSessionEnd`; вынести завершение в отдельный кооператор (п.3) и вызывать его отсюда.
   - Сохранить правило `03-08`: команды **не** персистятся (I-22), `command.unknown` — не ERROR.
2. **`ui.ChatStreamCoordinator`** — координация LLM-стрима и персиста: `startStream(...)`, `persistAssistantSafely(...)`, `onStreamComplete(...)`, `onStreamError(...)`, `abortAndPersistPartial()` (реализует `DialogStreamControl`), состояния `streamLock`/`activeSubscription`/`activeAnswer`/`activeSessionId`/`assistantPersisted`. Зависимости: `dialogChatClient`, `ChatView`, `StatusBar`, `RawPersistService`, `GuardrailService`, `I18n`, `chatExecutor`.
   - Guardrails (`runInputGuardrail`) и confidence gating (`applyConfidenceGating`) — часть координации стрима: перенести сюда, используя `GuardrailService` (`FX-03`).
   - `TopicRouter` в стриме не участвует (маршрутизация — отдельная задача), поэтому сюда не инжектится.
3. **`ui.SessionLifecycleCoordinator`** (или оставить в контроллере) — `requestSessionEnd(endReason)`, `onShutdown`, `formatGreeting`. Зависимости: `SessionEndService`, `GreetingService`, `ChatView`, `StatusBar`, `I18n`, `chatExecutor`. Если выделение раздувает число классов — допустимо оставить эти три метода в `ChatController`.
4. **`ui.TopicPresenter`** — применение `TopicDecision` к UI: `applyTopicDecision(decision)`, построение `List<TopicOption>` из `TopicChoice`, вызовы `chatView.showTopicChoice`/`setTopicHeader`/`hideTopicChoice`, `topicTreeView.refresh()`. Зависимости: `ChatView`, `TopicTreeView`, `TopicUiService`, `I18n`. Убирает `kavalex.remembrancer.services.*`-FQN из контроллера.
5. **`ui.ChatController`** после разделения — связка: поля `ChatView`, `StatusBar`, `SessionService`, `RawPersistService`, `ChatCommandHandler`, `ChatStreamCoordinator`, `TopicPresenter`, `chatExecutor`, `properties`. `send(text)`: очистка ввода, `commands.handleCommand(...)`→return, `sessionId=getOrCreateActiveAtomicId`, `touch`, обновление заголовка темы, `appendUser`, `setBusy(true)`, персист пользователя, постановка трёх задач (`routeTopic`, guardrail, stream) — либо делегирование. `routeTopic` — либо оставить в контроллере (он связывает `TopicRouter`+`TopicPresenter`), либо в `ChatCommandHandler`. Цель — контроллер ≤ ~150 строк и без «детальных» алгоритмов.
6. **Реализацию `DialogStreamControl`** оставить на `ChatController` (делегирует в `ChatStreamCoordinator.abortAndPersistPartial()`), чтобы не менять точку инжекции в `SessionEndService`. Либо перенести реализацию интерфейса целиком на `ChatStreamCoordinator` и инжектить его в `SessionEndService` — тогда выбор: `services` зависит от интерфейса `DialogStreamControl` (порт), реализация в `ui`; это допустимо (`services→ui` через интерфейс, объявленный в `services`). **Предпочтительно**: `ChatStreamCoordinator` реализует `DialogStreamControl`; `SessionEndService` инжектит по типу `DialogStreamControl` (как и сейчас), Spring найдёт единственную реализацию.
7. **Пустые `catch (Exception ignored)`** (были на :160, :198, :215, :318) — при переносе заменить на `log.warn`/`log.debug` с контекстом (`§8`: пустой catch — антипаттерн). `topicTreeView.refresh()` в try/catch — логировать причину.
8. **Тесты:** `ui/ChatControllerTest` адаптировать (моки кооператоров). Новые тесты для `ChatCommandHandler` (команды) — детали в `FX-11`. Для `TopicPresenter` — unit-тест маппинга `TopicDecision`→вызовы `ChatView`.

## Ссылки

- `ENGINEERING.md §1` (ui-слой, порты в потребляющем слое), `§3.2`, `§8` (god object), `§9`.
- `services/DialogStreamControl.java` (порт: объявлен в `services`, реализация в `ui`).
- Спеки `phases/phase-03/step-07-topic-ui.md`, `step-08-commands.md`, `step-06-guardrails-confidence.md`.
- `docs/DECISIONS.md`: `D-FAIL-FAST`, `D-DIALOG-NO-QUEUE`, `D-GLINER-PARALLEL-GUARDRAILS`.

## Критерий завершения

1. `./gradlew build` зелёный; все прежние тесты UI зелёные.
2. `ChatController` — координация (нет алгоритмов разбора команд, построения опций, деталей стрима); ориентир — ≤ ~150 строк.
3. Команды вынесены, поведение 03-08 сохранено (включая I-22 и `command.unknown` без ERROR).
4. Реализация `DialogStreamControl` сохранена и доступна `SessionEndService`.
5. Пустых `catch` не осталось.
6. Ни один из новых кооператоров не нарушает матрицу слоёв (`ui` не импортирует `storage`/`decision`).

## Что НЕ делается

- Перенос логики в `services` (это UI-координация; размещение — `ui` по `§1`).
- Пересмотр параллельного запуска guardrail (сохранить как есть).
- Введение новых портов-интерфейсов сверх `DialogStreamControl`.
- Изменение поведения стриминга/персиста по существу — только реорганизация.

## Выполнено (журнал)

`ChatController` разделён на кооператоры (все в `ui/`, FX-10):

- `ui/ChatCommandHandler` — разбор и исполнение `/end`, `/topic <id>`, `/topic`, `/topics`, `/new`, неизвестная команда. Зависимости: `SessionService`, `TopicUiService`, `SessionLifecycleCoordinator`, `TopicPresenter`, `ChatView`, `I18n`, `chatExecutor`. Команды не персистятся (I-22), `command.unknown` — не ERROR.
- `ui/ChatStreamCoordinator` (`implements DialogStreamControl`) — `startStream`, `runInputGuardrail`, `persistAssistantSafely`, `onStreamComplete`, `applyConfidenceGating`, `onStreamError`, `abortAndPersistPartial`; владеет `streamLock`/`activeSubscription`/`activeAnswer`/`activeSessionId`/`assistantPersisted`. Теперь это bean `DialogStreamControl`, который резолвит `SessionEndService` через `ObjectProvider` (точка инжекции не менялась).
- `ui/SessionLifecycleCoordinator` — `requestSessionEnd`, `onShutdown(@EventListener)`, `formatGreeting`.
- `ui/TopicPresenter` — `applyTopicDecision(sessionId, decision)`, `showTopicHeader(topicId)`, `refreshTree()`. Маппит `services.TopicChoice`→`ui.TopicOption`; `topicTreeView.refresh()` в try/catch логирует причину (`log.warn`) — пустых catch нет.
- `ui/ChatController` — связка (**154 строки**): `registerSendHandler` (@PostConstruct) и `send()` + `routeTopic`.

Правки тестов: `ui/ChatControllerTest` переписан под 11-аргументный конструктор (моки кооператоров; 3 теста), добавлен `ui/TopicPresenterTest` (5 тестов). JavaFX-toolkit инициализируется в `@BeforeAll` (нужен для `Platform.runLater` в `send`).

Проверка: `./gradlew build` — BUILD SUCCESSFUL, **tests=207 skipped=9 failures=0 errors=0**. `ui` не импортирует `decision`/`storage`; FQN `kavalex.remembrancer.services.*` в коде `ui` отсутствуют (только обычные `import`).
