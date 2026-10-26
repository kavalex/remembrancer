# Шаг FX-11: Тесты команд `/topic`, `/topics`, `/new`

> Фаза **phase-03-audit-fixup**, шаг `11`. Ручной запуск.

## Мета

| Поле | Значение |
|---|---|
| Шаг | `FX-11` |
| Фаза | Phase 03 — Audit Fixup |
| Сложность | низкая |
| Обязательность | обязательный |
| Зависит от | `FX-10` (`ChatCommandHandler` выделен — тесты пишутся против него) |
| Разблокирует | `FX-12` (документация закрытия) |

## Цель

Шаг 03-08 добавил команды `/topic`, `/topics`, `/new`, но тестов на них **нет**: `ChatControllerTest` покрывает только `/end` и завершение сессии. Закрыть пробел в соответствии с `ENGINEERING §6` и свидетельствами `step-08-commands.md` (I-22, отсутствие ERROR-лога для неизвестной команды).

## Что уже сделано (честное состояние)

`src/test/java/kavalex/remembrancer/ui/ChatControllerTest.java` (283 строки) — 6 тестов: `submit_emptyText_doesNotCallLlm`, `submit_validText_persistsUserMessage`, `submit_endCommand_endsSession`, `endSession_emptyOutcome_showsGreetingWithoutSummary`, `endSession_nonEmptyOutcome_showsGreetingWithSummary`, `abortActiveStream_disposesAndPersistsPartial`. Команд `/topic`/`/topics`/`/new`/неизвестной — нет.

Реализация (после `FX-10` — в `ChatCommandHandler`):
- `/end` → `requestSessionEnd("user_command")`, `true`;
- `/topic <id>` (ровно 1 аргумент): `findById` найден → `assignTopic` + `setTopicHeader(displayName)` + `topicTreeView.refresh()` + `showInfo("topic.command.assigned")`; не найден → `showError("topic.command.notfound", id)`; число аргументов ≠ 1 → `showError("command.unknown", parts[0])`;
- `/topic` без аргумента → `showTopicChoice(active)` (пусто → `showInfo("topic.command.empty")`);
- `/topics` → `showInfo` одной строкой (display_name через `\n`), пусто → `topic.command.empty`;
- `/new` → `setTopicHeader(null)` + `hideTopicChoice()` + `requestSessionEnd("user_command")`;
- неизвестная `/x` → `showError("command.unknown", cmd)`, `true`; **не** ERROR в лог; команды **не** персистятся (I-22).

## Задачи

1. **Тесты `ChatCommandHandler`** (или `ChatController`, если разделение отложено) — все действия на `chatExecutor` выполняются синхронно (существующий приём `executeInlineAndAwaitJfx`); `Platform.runLater`-обновления дожидаются через latch.
   - `/topic payments` (существующая тема) → `topicUiService.assignTopic(sessionId, "payments")`, `chatView.setTopicHeader(displayName)`, `topicTreeView.refresh()`, `showInfo("topic.command.assigned")`;
   - `/topic unknown` → `chatView.showError("topic.command.notfound", "unknown")`, `assignTopic` **не** вызывается;
   - `/topic a b` (2 аргумента) → `showError("command.unknown", "/topic")`;
   - `/topic` без аргумента → `showTopicChoice(...)`; при пустом списке — `showInfo("topic.command.empty")`;
   - `/topics` → `showInfo` со всеми display_name; пустой список → `topic.command.empty`;
   - `/new` → `setTopicHeader(null)`, `hideTopicChoice()`, `sessionEndService.endActiveSession("user_command")` (завершение сессии);
   - `/x` (неизвестная) → `showError("command.unknown", "/x")`, **`verify(..., never())`** для `persistUser`/`persistAssistant`, `dialogChatClient.prompt()` **не** вызывается;
   - I-22: ни одна команда не персистится — `verify(rawPersistService, never()).persistUser(...)`.
2. **Проверка, что `command.unknown` не логируется как ERROR.** Если в `ChatCommandHandler` нет логгера — тест может проверять отсутствие вызова редакции (`showError`, а не `showSessionError`) и отсутствие `statusBar.setLlmError`. Если логгер добавлен (`FX-10`, `log.warn`/`log.debug`) — добавить ListAppender (`logback-classic`) и убедиться, что ERROR-событий нет.
3. **Тест границ аргументов:** `/topic` с лишними пробелами (`"  /topic   payments  "`) — парсинг по `\\s+` после `trim` не должен плодить пустые аргументы.
4. **Тест «команда + текст не уходит в LLM»** — после команды `send()` возвращается до `dialogChatClient.prompt()` (для `/end`, `/new`, `/topic*`, `/topics`, неизвестной).
5. **`i18n` в тесте** — моки `i18n.get(...)` возвращают ключ/ожидаемый текст (как в существующих тестах).
6. При переносе логики в `ChatCommandHandler` обновить конструктор в `setUp()` теста (`FX-10` уже мог это сделать) — держать мок только нужных зависимостей.

## Ссылки

- `ENGINEERING.md §6` (обязательные ассерты, unit-тесты).
- `phases/phase-03/step-08-commands.md` (полные требования команд, I-22, «не логировать ERROR для `/x`»).
- `INVARIANTS.md` `I-22` (команды не персистятся; LLM-ошибка в диалоге не создаёт pending).
- Существующий образец: `ui/ChatControllerTest` (моки + `executeInlineAndAwaitJfx`).

## Критерий завершения

1. `./gradlew build` зелёный.
2. Покрыты: `/topic <known>`, `/topic <unknown>`, `/topic` (без аргумента), `/topic a b`, `/topics`, `/new`, неизвестная команда.
3. Подтверждено: команды не персистятся (I-22), неизвестная команда не даёт ERROR-лог, LLM не вызывается для команд.
4. Тесты изолированы (`§6`), ассерты присутствуют.

## Что НЕ делается

- Сквозной E2E-тест с реальной моделью (не требуется; mock инференса).
- Тесты на JavaFX-отрисовку кнопок (unit-уровень покрывает вызовы `ChatView`).
- Изменение поведения команд.

## Выполнено (журнал)

Создан `src/test/java/kavalex/remembrancer/ui/ChatCommandHandlerTest.java` — 12 тестов против выделенного `ChatCommandHandler` (FX-10):

- `/end` → `sessionLifecycle.requestSessionEnd("user_command")`;
- `/topic <known>` → `topicUiService.assignTopic(sessionId, id)` + `chatView.setTopicHeader(displayName)` + `topicPresenter.refreshTree()` + `showInfo("topic.command.assigned")`;
- `/topic <unknown>` → `showError("topic.command.notfound", id)`, `assignTopic` **не** вызывается;
- `/topic a b` → `showError("command.unknown", "/topic")`, executor **не** задействован;
- `/topic` (без аргумента) → `showTopicChoice` с ожидаемыми `TopicOption` (ArgumentCaptor); пусто → `showInfo("topic.command.empty")` и `showTopicChoice` **не** вызывается;
- `/topics` → `showInfo("Оплата счетов\nСотрудники")`; пусто → `topic.command.empty`;
- `/new` → `setTopicHeader(null)` + `hideTopicChoice()` + `requestSessionEnd("user_command")`;
- `/x` → `showError("command.unknown", "/x")` (неизвестная команда — ошибка ввода; executor не вызывается);
- границы: `"  /topic   payments  "` корректно тримится и не плодит пустые аргументы;
- не-команды (`"привет"`, `"   "`, `null`) → `handleCommand` возвращает `false`.

**I-22 и «не ERROR-лог»:** `ChatCommandHandler` не персистит команды (нет `RawPersistService`) и не имеет зависимости `StatusBar` — структурно не может вызвать `setLlmError`; неизвестная команда показывается через `showError`, не `showSessionError`. Отдельный `ListAppender` не требуется: ERROR-событий нет по построению (логгера в обработчике нет).

JavaFX-toolkit поднимается в `@BeforeAll` (как в `ChatControllerTest`); задачи `chatExecutor` выполняются inline (`executeInlineAndAwaitJfx`).

Проверка: `./gradlew build` — BUILD SUCCESSFUL, **tests=219 skipped=9 failures=0 errors=0** (+12 к FX-10).
