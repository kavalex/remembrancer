# Шаг 03-08: Команды чата — /topic, /topics, /new

## Мета

| Поле | Значение |
|---|---|
| Шаг | `03-08` |
| Фаза | Phase 3 — Определение темы (Topics, GLiNER) |
| Сложность | средняя |
| Обязательность | обязательный |
| Зависит от | `02-01` (end-обработчик сессии), `03-04` (TopicRepository), `03-05` (assignTopic contract), `03-07` (UI обновлёнья header/дерева), `01-01` (getOrCreateActiveAtomicId) |
| Разблокирует | Phase 4+ (поиск/позже — парсинг команд может быть отрефакторен под расширенный DSL), Phase 6+ (очередь/оффлайн) |

## Цель

Завершить чат-команды Phase 3 (ROADMAP §6, FR-G-04, FR-G-05):

1. **`/topic <id>`** — переключить тему текущей сессии на заданную (FR-G-04: «/topic переключает тему»).
2. **`/topics`** — вывести список активных тем в чат.
3. **`/new`** — завершить активную сессию (полный протокол close из `SessionEndService`); следующее сообщение откроет новую сессию.

Команды расширяют существующую обработку `/end` в `ChatController.send()` (ui/ChatController.java: `/end` → `requestSessionEnd("user_command")`).

## Что уже сделано

- `ChatController.send()`: input читается через `chatView.consumeInput()`; пустой ввод → return; `/end` перехватывается ДО LLM-пути (не попадает в `rawPersistService.persistUser` — команда не персистится как реплика, I-22). Новая обработка командных строк добавляется точно так же — сюда, до персиста и вызова executor.
- `SessionEndService.endActiveSession(endReason)` — полный цикл закрытия (A1 fix: под writer-lock; отсутствие активной сессии — no-op); это тот же путь, что кнопка «Завершить сессию».
- `SessionRepository.assignTopic(sessionId, topicId)` (03-05) — привязка темы; `topicRepository.findActive()/findById(topicId)` (03-04) — чтение тем.
- `ChatView`: `showInfo(String)` (зелёная строка без префикса ассистента), `appendUser` — использовать для показа списков/ответа на команду (см. п.2/3 задач: FORMAT в ui, не в services); `setTopicHeader`/`topicTreeView.refresh()` (03-07) — цепочка обновлений UI после привязки.
- Готовый контракт `DialogStreamControl.abortAndPersistPartial()` — не задействуется командами (стрим НЕ активен в момент ввода команды: команды обрабатываются в `send()` до старта стрима).
- LLM-стриминг/cancel-then-end не нужен: команды не создают LLM-вызовов.

## Задачи

1. **Парсинг команд в `ChatController.send()`** (до любых персист и executor-работы):
   - `String trimmed` после `consumeInput()`; ввести приватный метод `boolean handleCommand(String trimmed)`; роутинг:
     - `/end` — существующий путь (`requestSessionEnd("user_command")` — не трогаем);
     - `/topic <id>` (один обязательный аргумент; лишние токены — ошибка формата) — см. п.2;
     - `/topics` — см. п.3;
     - `/new` — см. п.4;
     - **неизвестная команда** (`/anything-else`) — `chatView.showError-стиль` (i18n `command.unknown`, ключ с аргументом — имя команды через placeholder %s); НЕ логировать как ERROR — это пользовательская ошибка ввода, UI-показ достаточен;
     - НЕ начинающиеся с `/` строки — обычное сообщение (persists как реплика).
   - Ответ команды-ошибки НЕ блокирует чат: пользователь может сразу ввести нормальное сообщение.
2. **`/topic <id>`**:
   - `topicRepository.findById(id)` → пусто → `showError(i18n "topic.command.notfound")` (аргумент id); не различать «активная/архивная» — неактивная тема для пользователя неотличима от отсутствующей (FR-G-04 UI-статус тем, без admin-UI);
   - найдено → `sessionRepository.assignTopic(sessionId, topic.topicId)` + `chatView.setTopicHeader(topic.displayName)` + `topicTreeView.refresh()` + `chatView.showInfo(i18n "topic.command.assigned")`; SQL-операция: assignTopic — быстрый UPDATE (<1 мс), но для единообразия с I/O-профилем выполнить цепочку в `chatExecutor.execute(...)` — UI-обновления только через `Platform.runLater` (тот же паттерн, что чат-конец сессии);
   - без аргумента (`/topic`) → показ выбора как при `NeedsSelection`: `topicRepository.findActive()` → `chatView.showTopicChoice(map)` (кнопки из 03-07; services не форматируют UI — ui самостоятельно строит кнопки из БД-данных). Это потокобезопасно: набор тем читается в executor-потоке, кнопки добавляются в `Platform.runLater`.
3. **`/topics`**: `topicRepository.findActive()` в executor → `Platform.runLater` → один `chatView.showInfo` со списком тем: `String.join("\n", displayNames)` (формат строки — в ui-слое; services не форматируют UI; каждая строка — просто `display_name` без префиксов). Один `showInfo`-вызов, НЕ построчный — чтобы не засорять историю; пустой список (нет тем) → `showInfo(i18n "topic.command.empty")`.
4. **`/new`**:
   - командная строка `/new` НЕ персистится как реплика; вызов `requestSessionEnd("user_command")` (тот же путь, что кнопка «Завершить»: processing-архив → closeSession → суммаризация);
   - после close: НОВАЯ сессия автоматически создаётся при следующем `send()` через `getOrCreateActiveAtomicId()`+touch (01-01 — существующее поведение); НИКАКОГО явного «создать новую» после close в этом шаге — так проще и не ломает ленивый lifecycle сессии (как в WF-1);
   - `chatView.showInfo(i18n "session.command.new")` + `setTopicHeader(null)` (новая сессия без темы; topic_id новой сессии NULL до следующего route).
5. **Контроль I-22**: сами команды `/topic`, `/topics`, `/new` не появляются ни в `messages`, ни в `chat_memory` (ввод не персистится; как и `/end` сегодня) — это же касается повторного вызова команды при активной сессии.
6. **i18n-ключи** (все три properties: ru/en/base): `command.unknown` («Неизвестная команда: %s»), `topic.command.notfound` («Тема не найдена: %s»), `topic.command.assigned` («Тема привязана»), `topic.command.empty` («Активных тем нет»), `session.command.new` («Сессия завершена; следующее сообщение начнёт новую»).
7. **Тесты** (`ChatControllerTest`, Mockito+JavaFX-паттерн):
   - `/topic <unknown>` → showError с «не найдена», assignTopic НЕ вызван;
   - `/topic <known>` → verify assignTopic + setTopicHeader + refresh, FX-обвязки не лезут на других потоках;
   - `/topic` без аргумента → showTopicChoice вызван с числом кнопок == активным темам + 2 спец;
   - `/topics` → одна showInfo со всеми display_name (`\n`-join), пустой DB → ключ `topic.command.empty`;
   - `/new` → verify `requestSessionEnd("user_command")`, РОВНО как сигнал «кнопка Завершить»; команды не персистятся (verify persistUser никогда);
   - неизвестная `/xyz` → показан `command.unknown`; убедиться, что ERROR-лог в этом случае НЕ пишется (это пользовательская ошибка ввода);
   - `/new` в пустом (без active) состоянии → no-op (`endActiveSession` уже no-op — сценарий покрыт SessionEndServiceIT, здесь просто проверка отсутствия NPE/показа ошибки).

## Ссылки

- ROADMAP §6 (Phase 3: «Команды /topic, /topics, /new»).
- REQUIREMENTS: FR-G-04 («/topic переключает тему текущей сессии»), FR-G-05 («Без темы» допускает работу без темы).
- WORKFLOWS: WF-1 (команда перехватывается до персиста — эталон поведения `/end`), WF-6 §8 шаг 7 («Без темы» — продолжение без привязки не блокирует).
- DECISIONS: D-DECISION-SCOPE (маршрутизация через TopicDecision, но КОМАНдный путь идёт мимо инференса — ручной выбор приоритетен над авто-Route); DECISIONS ≤253 (executor/UI-паттерн).
- ENGINEERING §1 (services не форматируют UI-строки — форматирование в ChatController/ChatView), D-FAIL-FAST (не найдено → чистый user-error показ, НЕ Throwable).
- INVARIANTS: I-22 (messages/chat_memory содержат только user/assistant реплики — команды не персистятся).
- Шаги 03-04/03-05/03-07 (assignTopic, TopicRepository, header/дерево/кнопки).

## Критерий завершения

- `./gradlew build` зелёный; новые + существующие тесты зелёные (`ChatControllerTest`, `SessionEndServiceIT`, `ChatMemoryIT`, `SummaryReadIT` и др. — ничего не сломано).
- Ручной прогон: ввести `/topics` — список тем в чате; `/topic <id>` — заголовок сменился, дерево слева обновилось, запрос в БД (`SELECT topic_id FROM sessions WHERE session_id=...`) отражает новую тему; `/topic` без аргумента — появились кнопки выбора; `/unknown` — сообщение об ошибке, ввод доступен; `/new` — сессия закрыта, заголовок «Без темы», следующее сообщение начинает новую сессию.
- I-22: `SELECT COUNT(*) FROM messages WHERE content LIKE '/%'` в контексте сессии, в которой только команды, → 0 (команды не персистятся).

## Что НЕ делается

- Автодополнение команд в поле ввода (подсказки `/`), подсветка команд — Phase 4/полировка.
- `/topic` с выбором темы из дерева кликом, drag&drop, admin-управление темами (архивировать/переименовать) — вне Phase 3.
- Конфигурируемый список админ-команд, алиасы (`/t`, `/s`) — не требуются.
- Очереди/оффлайн-обработка команд, персист команд в pending_operations — Phase 6.
- Привязка темы СЛЕДУЮЩЕЙ сессии при `/new` (тема сбрасывается — это описано в п.4).
- `/help` и список доступных команд — не в scope Phase 3 (не добавлять больше, чем ROADMAP закрепил).
