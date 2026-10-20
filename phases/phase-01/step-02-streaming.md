# 01-02. Стриминг ответов через `Platform.runLater`

## Мета

| Поле | Значение |
|---|---|
| Шаг | `01-02` |
| Фаза | Phase 1 — Диалог и raw-persist |
| Сложность | средняя |
| Обязательность | обязательный |
| Зависит от | `01-01` (история в `chat_memory`, активная сессия, `dialogChatClient` с `MessageChatMemoryAdvisor`), `00-06`/`00-07` (UI, `chatExecutor`) |
| Разблокирует | `01-03` (транзакционная запись пары), `01-04` (архив), `01-05` (статус-бар), Phase 2+ |

## Цель

Заменить синхронный вызов `dialogChatClient.prompt(...).call().content()` на потоковый `...stream().content()` (Reactor `Flux<String>`) и **инкрементально дописывать** приходящие фрагменты в `ChatView.historyArea` через `Platform.runLater` (FR-D-03). UI перестаёт ждать полный ответ: токены появляются по мере генерации, JavaFX Application Thread остаётся свободным.

**Границы:** `01-02` меняет только способ доставки ответа в UI и способ накопления полного текста. Запись пары «`chat_memory` + `messages`» остаётся раздельной (как в `01-01`): `user` — до вызова, `assistant` — после успешного завершения стрима. Сбой LLM по-прежнему `ERROR` без очереди (D-DIALOG-NO-QUEUE, I-22). Транзакционность пары и FAIL-FAST — `01-03`; завершение сессии/архив — `01-04`; статус-бар — `01-05`.

## Ссылки

**Требования:** FR-D-03 (ответы стримятся в UI), FR-D-01 (диалог в одном окне JavaFX), FR-D-15 (сбой LLM → ERROR в UI, без отложенного повтора; реплика пользователя сохранена — D-DIALOG-NO-QUEUE, I-22), NFR-U-01 (все действия в одном окне), NFR-U-03 (ошибки — читаемо в чате).

**Решения:** D-B1 (в `chat_memory` — только реплики), D-B2 (очистка `chat_memory` — примитив из `01-01`), D-B3 (`conversationId = session_id`), D-FAIL-FAST (функциональный сбой → ERROR + сообщение), D-DIALOG-NO-QUEUE (диалог не ставится в очередь), D-NO-TMP (без временных файлов), D-CHAT-MEMORY-SCHEMA-LOCK (версия Spring AI не меняется).

**Инварианты:** I-15 (`chat_memory` — только `user`/`assistant`), I-22 (диалог не попадает в `pending_operations`).

**Разделы:** `ARCHITECTURE.md §3` (`ChatView`; «Стриминг — инкрементальное обновление `TextArea` по мере генерации токенов»; обновление только через `Platform.runLater`), `ARCHITECTURE.md §4` (оркестратор: `dialogChatClient`), `ARCHITECTURE.md §21` (взаимодействие), `ARCHITECTURE.md §24` (логирование), `WORKFLOWS.md WF-1` (шаг 8 — «стриминг через `Platform.runLater`»; §3.3 — обработка ошибок), `REQUIREMENTS.md §2.1`, `REQUIREMENTS.md §2.2`.

**Вне области:** единая транзакция пары и FAIL-FAST (`01-03`), завершение сессии/архив/crash (`01-04`), статус-бар (`01-05`), `CommandHandler`/слэш-команды (`03-08`+), темы (`03-*`), `@Tool`-наборы и retrieval (Phase 2+), Markdown/`MessageRenderer`/`ImageMessage` (Phase 1+/16), `OverlayBlocker` (`06-06`).

---

## Содержание

### 1. Что уже есть (после `01-01`)

- `ChatController.send()` (`kavalex.remembrancer.ui`) выполняет в `chatExecutor`:
  `dialogChatClient.prompt().user(text).advisors(a -> a.param(ChatMemory.CONVERSATION_ID, sessionId)).call().content()`;
  результат отдаётся в UI через `Platform.runLater(() -> chatView.appendAssistant(...))`; ошибка — `chatView.showError(...)`. Блокировка — `chatView.setBusy(true/false)` (существующий `ChatView.setBusy`), управление — `ExecutorConfig.chatExecutor()` (single-thread, `chat-llm-`).
- `ChatView`: `appendUser(String)`, `appendAssistant(String)`, `showError(String)`, `clearError()`, `setBusy(boolean)`, ленивое построение контролов (`historyArea` — `TextArea`, `appendText`).
- `ChatClientConfig.dialogChatClient` содержит `MessageChatMemoryAdvisor` (из `01-01`); `chat_memory` наполняется автоматически advisor'ом (только реплики, I-15).
- `SessionService` (`getOrCreateActive`, `sessionId`, `incrementMessageCount`, `clearHistory`), `MessageRepository.append/findBySessionId` — из `01-01`. Реплика `user` пишется до вызова LLM; ответ `assistant` — после успешного ответа (два отдельных `INSERT`).
- Ключи i18n `chat.*` (`chat.send`, `chat.input.placeholder`, `chat.error.llm`, `chat.user.prefix`, `chat.assistant.prefix`) — есть.

### 2. Переход на потоковый API

**Расположение:** `src/main/java/kavalex/remembrancer/ui/ChatController.java`.

В `send()` заменить блок `.call().content()` на поток (`Flux<String>` из Reactor, транзитивно — через Spring AI):

```java
StringBuilder answer = new StringBuilder();

dialogChatClient.prompt()
    .user(text)
    .advisors(a -> a.param(ChatMemory.CONVERSATION_ID, sessionId))
    .stream()
    .content()
    .publishOn(Schedulers.fromExecutor(executor))   // обработка чанков в chat-llm-потоке
    .subscribe(
        chunk -> {
            answer.append(chunk);
            Platform.runLater(() -> chatView.appendAssistantChunk(chunk));
        },
        error   -> Platform.runLater(() -> onStreamError(error, answer.toString(), sessionId)),
        ()      -> Platform.runLater(() -> onStreamComplete(answer.toString(), sessionId))
    );
```

Точный набор операторов (`publishOn`/`subscribeOn`, тип executor-адаптера) сверить с зафиксированной версией Spring AI (2.0.1); цель — не блокировать JavaFX Application Thread и обновлять UI только через `Platform.runLater`. Сам `send()` по-прежнему выполняется в `chatExecutor` (как в `01-01`), подписка не должна блокировать вызывающий поток.

### 3. `ChatView` — инкрементальный вывод

**Расположение:** `src/main/java/kavalex/remembrancer/ui/ChatView.java`.

Добавить методы (сохранить существующие `appendUser`/`appendAssistant`/`showError`/`setBusy`):

1. `void appendAssistantChunk(String chunk)` — дописывает фрагмент ответа:
   - при первом чанке строки вывести префикс `i18n.get("chat.assistant.prefix") + " "`, затем фрагмент;
   - последующие чанки — просто добавляют текст;
   - после завершения потока (см. `endAssistant`) добавить перевод строки `"\n"`.
2. `void endAssistant()` — закрывает текущую строку ассистента (перевод строки), сбрасывает флаг «строка начата».

**Реализация (ориентир):** приватное поле-флаг `assistantLineStarted`; `appendAssistantChunk` при первом вызове пишет префикс и ставит флаг; `endAssistant` при необходимости закрывает строку. Всё через `historyArea.appendText(...)`. Стриминг — только дописывание; перерисовка целой строки (`setText`) не нужна.

**Правило:** `ChatView` не знает про Reactor/LLM. Он предоставляет имутабельные операции вывода; последовательность обновлений приходит уже через `Platform.runLater`.

### 4. Накопление полного текста и запись в БД

- В `ChatController` копить полный ответ в `StringBuilder answer` (см. §2).
- На `onComplete`:
  - `chatView.appendAssistantChunk` уже отрисовал всё; вызвать `chatView.endAssistant()`;
  - записать реплику ассистента: `messageRepository.append(sessionId, "assistant", answer.toString(), Instant.now())`;
  - `sessionService.incrementMessageCount(sessionId)`;
  - `chatView.setBusy(false)`.
- На `error` (WF-1 §3.3: «соединение разорвано → сохранить частичный ответ, ERROR + уведомление»):
  - если `answer` непустой — дописать остаток и `endAssistant()`, затем записать частичный ответ тем же `append(...)`;
  - `chatView.showError(...)` с текстом ошибки (ключ `chat.error.llm`);
  - `chatView.setBusy(false)`;
  - **в `pending_operations` не писать** (D-DIALOG-NO-QUEUE, I-22).

**Правило:** схема записи из `01-01` не меняется (два отдельных `INSERT`; `user` — до вызова LLM). Обёртка транзакции и FAIL-FAST — `01-03`.

### 5. Отмена и жизненный цикл

- Хранить `reactor.core.Disposable` (или иной дескриптор подписки) в `ChatController`; при завершении приложения (`ApplicationShutdownEvent`/закрытие окна) отменять активную подписку, чтобы оборвать поток к Ollama. Аудит фазы 01 (`ralph/DECISIONS.md` 01/xx): отмена активной подписки с сохранением частичного ответа выполняется для **любого** триггера закрытия сессии — через порт `DialogStreamControl` (реализация `ChatController`), вызываемый `SessionEndService` до снапшота `messages` (FR-RP-03).
- Во время активного стрима `sendButton`/`inputField` отключены (`setBusy(true)`) — повторный ввод исключён (как в `00-07`/`01-01`).
- `setBusy(false)` обязателен **в обоих** терминальных исходах (`onComplete` и `error`), иначе UI останется заблокированным.

### 6. i18n и логирование

- Новых ключей не требуется: используется существующий `chat.error.llm`.
- Логирование — `ARCHITECTURE §24`: INFO — старт/завершение генерации ответа; DEBUG — отдельные чанки (не логировать каждый токен на INFO); ERROR — сбой вызова LLM. Логи из фонового потока — без обращения к JavaFX.

### 7. Обработка ошибок

| Ситуация | Действие |
|---|---|
| LLM недоступна при подписке | `Flux` завершается ошибкой немедленно → `showError`; в очередь не ставить (I-22) |
| Ошибка в середине потока | Сохранить частичный ответ (если есть) в `messages`, `showError` |
| `Flux` завершился успешно | `endAssistant`, записать полный ответ, `incrementMessageCount`, `setBusy(false)` |
| Пустой ответ (нет ни одного чанка) | `endAssistant` без текста, `setBusy(false)`; пустую реплику не записывать |
| Закрытие окна во время стрима | Отменить подписку, поток оборвать |

### 8. Проверка в dev-режиме

```bash
./gradlew run
```

1. Запустить Ollama (`ollama serve`), окно открывается.
2. Отправить запрос, требующий длинного ответа (например, «Опиши из чего состоит этот проект, подробно»).
   **Ожидание:** текст ответа появляется в `historyArea` инкрементально (по мере генерации), UI не «замирает».
3. После завершения ответ полностью виден; строка ассистента закрыта.
4. Проверить БД:

   ```bash
   sqlite3 ~/.remembrancer/remembrancer.db \
     "SELECT session_id, role, length(content) FROM messages ORDER BY id;"
   sqlite3 ~/.remembrancer/remembrancer.db \
     "SELECT conversation_id, type FROM SPRING_AI_CHAT_MEMORY ORDER BY sequence_id;"
   ```

   Ожидание: реплики `user`/`assistant` присутствуют; длина `assistant.content` совпадает с отображённым текстом; `SPRING_AI_CHAT_MEMORY` — только `USER`/`ASSISTANT`.

**Негативный сценарий:** остановить Ollama, отправить сообщение → `ERROR` в UI; частичной записи `assistant` нет (или сохранён частичный ответ при обрыве в середине); записи в `pending_operations` нет (I-22).

---

## Критерий завершения

1. Ответ LLM появляется в `historyArea` **инкрементально** (`stream().content()`, не `.call().content()`).
2. JavaFX Application Thread не блокируется: во время генерации окно остаётся отзывчивым (обновления — только через `Platform.runLater`).
3. По завершении стрима полный ответ записан в `messages` (`role=assistant`) и присутствует в `chat_memory` (только `user`/`assistant`, I-15).
4. `sessionService.incrementMessageCount` вызывается после успешной реплики ассистента; `message_count` растёт.
5. При сбое LLM — `ERROR` в UI, `setBusy(false)`, **записи в `pending_operations` нет** (D-DIALOG-NO-QUEUE, I-22).
6. `sendButton`/`inputField` разблокированы (setBusy(false)) в обоих терминальных исходах.
7. `./gradlew build` — SUCCESS (включая `ChatMemoryIT` и `RemembrancerApplicationTests`).
8. При закрытии окна процесс завершается; активная подписка/поток отменяется.

---

## Что НЕ делается

- **Не вводится** единая транзакция пары (`chat_memory` + `messages`) и FAIL-FAST-обёртка — `01-03`.
- **Не создаётся** завершение сессии (`ended_at`, `end_reason`, `archive_path`, ZIP, crash) — `01-04`.
- **Не создаётся** статус-бар (`StatusBar`) — `01-05`.
- **Не создаётся** `CommandHandler` и слэш-команды — `03-08`+.
- **Не создаётся** тема, `topic_id` остаётся `NULL` — Phase 3.
- **Не создаются** `@Tool`-наборы и retrieval — Phase 2+.
- **Не создаётся** Markdown-разметка, `MessageRenderer`, `ImageMessage` — Phase 1+/16.
- **Не создаётся** `OverlayBlocker` — `06-06`.
- **Не создаётся** запись в `pending_operations` при сбое диалога — никогда (D-DIALOG-NO-QUEUE, I-22).
- **Не меняется** версия Spring AI и схема `chat_memory` (D-CHAT-MEMORY-SCHEMA-LOCK), `V1__init.sql` и прочие `docs/*.md`.

---

## Примечания и риски

**Риск 1. Блокировка JavaFX Application Thread.** Любой доступ к контролам — только через `Platform.runLater`. Не вызывать `historyArea.appendText` из потока Reactor.

**Риск 2. Порядок чанков.** Single-thread `chatExecutor` + `Platform.runLater` (FIFO) сохраняют порядок фрагментов. Не распараллеливать обновления UI.

**Риск 3. API стриминга Spring AI.** `stream().content()` и совместимость `MessageChatMemoryAdvisor` с потоковым режимом сверить с версией Spring AI (2.0.1, `D-CHAT-MEMORY-SCHEMA-LOCK`). При расхождении — временный fallback: собирать ответ вручную и обновлять UI крупными порциями (по-прежнему без блокировки UI).

**Риск 4. Ошибка в середине потока.** `Flux` может упасть после выдачи части текста. Обработать `error`-callback: закрыть строку, сохранить частичный ответ (WF-1 §3.3), показать `ERROR`. Не оставлять `setBusy(true)` «навсегда».

**Риск 5. Resource leak / поток к Ollama.** При закрытии окна отменить подписку; иначе поток продолжит работу и процесс может не завершиться.

**Риск 6. Двойная запись ассистента.** Запись выполняется ровно один раз — в терминальном callback (`onComplete` либо `error`), а не на каждом чанке.

**Риск 7. `chat_memory` и стриминг.** Advisor сохраняет реплику в `chat_memory` независимо от способа доставки (call/stream). Проверить, что после стрима `conversation_id` в `chat_memory` = `session_id` (I-15, D-B3).

---

## Связанные шаги

- **Предыдущий:** `01-01-chat-history.md` — история в `chat_memory`/`messages`, сессии, `MessageChatMemoryAdvisor`.
- **Следующий:** `01-03-raw-persist.md` — транзакционная запись реплик в `messages`, FAIL-FAST, без `.jsonl.tmp` (D-NO-TMP, I-22).
- **Далее:** `01-04-end-session.md` (архив/ZIP, crash), `01-05-status-bar.md`.
