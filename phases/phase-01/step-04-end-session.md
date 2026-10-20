# 01-04. Завершение сессии: чтение `messages` → ZIP, crash-сценарий, сессия без реплик

## Мета

| Поле | Значение |
|---|---|
| Шаг | `01-04` |
| Фаза | Phase 1 — Диалог и raw-persist |
| Сложность | средняя |
| Обязательность | обязательный |
| Зависит от | `01-01` (сессии, `SessionRepository`/`SessionService`, `MessageRepository`), `01-02` (стриминг), `01-03` (`RawPersistService`, транзакционная запись) |
| Разблокирует | `01-05` (статус-бар), Phase 2 (`02-01` — суммаризация после завершения сессии), `06-01` (интеграция crash-recovery в полный pre-flight) |

## Цель

Реализовать завершение сессии по WF-2 (шаги 1–2, 11–13; шаги 4–10 — Phase 2):

1. Триггеры: кнопка «Завершить сессию», примитивная команда `/end`, shutdown hook, простой таймаут неактивности (1 час, WF-2 §4.1); crash-сценарий — при следующем старте.
2. `SessionArchiveService`: чтение `messages` по `session_id` → `messages.json` + `metadata.json` → `.zip.tmp` → атомарное переименование в `archives/YYYY-MM-DD/session-<id>.zip` → `UPDATE sessions` (`ended_at`, `end_reason`, `archive_path`, `message_count`).
3. Сессия без реплик закрывается **без архива** (D-SESSION-WITHOUT-MESSAGES); активная сессия — `ended_at IS NULL` и `end_reason IS NULL`, завершённая — оба заполнены (D-SESSION-ACTIVE-NULLABLE, I-1, I-2).

**Границы:** `01-04` закрывает сессию и создаёт ZIP. Суммаризация, приветствие, бриф — Phase 2 (`02-*`). Полноценный `CommandHandler` со слэш-командами — `03-08`. `OverlayBlocker` — `06-06`. Восстановление после сбоя архивации из очереди — `06-03`/`06-04`. Статус-бар — `01-05`.

## Ссылки

**Требования:** FR-RP-02 (`messages.json` + `metadata.json` → `archives/YYYY-MM-DD/session-<id>.zip`), FR-RP-03 (архив содержит полный диалог и метаданные), FR-RP-04 (архивы иммутабельны), FR-RP-05 (crash-сессия при старте → `end_reason = crash`, архивация), FR-RP-06 (в архив — только `user.content`/`assistant.content`, I-15), FR-RP-07 (сессия без реплик → закрытие без архива), FR-RP-08 (активная/завершённая сессия — nullable `end_reason`), FR-D-09 (fail-fast: сбой архивации → ERROR), FR-D-02 (очистка истории при завершении — D-B2), NFR-U-03 (ошибки читаемо в UI).

**Решения:** D-SESSION-WITHOUT-MESSAGES (сессия без реплик: `ended_at`, `end_reason`, `message_count=0`, без архива), D-SESSION-ACTIVE-NULLABLE (`end_reason` nullable + `CHECK ((ended_at IS NULL) = (end_reason IS NULL))`; значения `user_command|timeout|crash|shutdown`), D-NO-TMP (сырые реплики — только `messages`; промежуточный `.jsonl.tmp` не создаётся — `.zip.tmp` предписан WF-2 §4.2), D-B2 (очистка `chat_memory` после завершения), D-B3 (`conversationId = session_id`), D-CONCURRENCY (записи — через `ConcurrencyGuard`), D-ALL-IN-SQLITE (метаданные сессии — в `sessions`), D-FAIL-FAST / D-ERROR-NOT-WARN (сбой → ERROR, не WARN).

**Инварианты:** I-1 (`(ended_at IS NULL) ⇔ (end_reason IS NULL)`), I-2 (`end_reason ∈ {user_command, timeout, crash, shutdown} ∪ {NULL}`), I-15 (в архив — только реплики `user`/`assistant`), I-20 (FK-целостность), I-3 (`processing` — одна строка; запись через существующий `ProcessingRepository`).

**Разделы:** `DATA_MODEL.md §3.2` (`sessions`: `end_reason`, `archive_path`, `processed`, `CHECK`), `DATA_MODEL.md §4` (архив: состав ZIP, `messages.json`, `metadata.json`), `WORKFLOWS.md WF-2` (§4.1 триггеры, §4.2 шаги 1–2 и 11–13, §4.3 сбои, §4.5 crash при старте), `ARCHITECTURE.md §17` (архив читается из `messages`, не из `chat_memory`), `ARCHITECTURE.md §21` (сервисы → репозитории → SQLite), `ARCHITECTURE.md §24` (логирование), `REQUIREMENTS.md §2.2`.

**Вне области:** суммаризация и приветствие (Phase 2), `CommandHandler` и остальные слэш-команды (`03-08`), `OverlayBlocker` (`06-06`), запись в `pending_operations` (для диалога — никогда, D-DIALOG-NO-QUEUE; для `summarize` — Phase 2/`06-03`), интеграция crash-recovery в цепочку `StartupChecker` (`06-01`), статус-бар (`01-05`), темы (`topic_id` остаётся `NULL` — Phase 3), схема БД и `V1__init.sql`.

---

## Содержание

### 1. Что уже есть (после `01-01` … `01-03`)

- `SessionRepository` / `JdbcSessionRepository` (`storage/`): `insert`, `findActive()` (`ended_at IS NULL`), `findById`, `incrementMessageCount`. **Метода закрытия сессии ещё нет.**
- `SessionService` (`services/`): `getOrCreateActive()`, `sessionId()`, `incrementMessageCount(...)`, `clearHistory()` (очистка `chat_memory` по `conversationId`, D-B2).
- `MessageRepository.findBySessionId(sessionId)` (`storage/`) — чтение реплик `ORDER BY ts, id` (понадобится именно здесь, см. `01-01` §4).
- `RawPersistService` (`services/`): `persistUser`/`persistAssistant` — единственная точка записи в `messages` (`01-03`).
- `ChatController` (`ui/`): стриминг (`01-02`), запись через `RawPersistService`, `chatView.setBusy(...)`, фоновый поток `chat-llm-`.
- `ChatView` (`ui/`): `historyArea`, `appendUser`/`appendAssistant`/`showError`/`setBusy`; панель с `inputField` и `sendButton` — **кнопки «Завершить сессию» нет**.
- `ApplicationShutdownEvent` (`ui/`) — публикуется в `MainWindow` при закрытии окна; слушателей, завершающих сессию, нет.
- `StartupChecker` + `CheckItem`/`CheckResult` (`services/`) — pre-flight из `00-06`; **crash-проверки сессий нет**. `config/StartupInitializer` — точка старта инициализации.
- `ProcessingRepository` (`storage/`): `setActive(step, sessionId)`, `clear()`, `clearStaleProcessing()` — есть с `00-05`; на сессии ещё не применяется.
- `ConcurrencyGuard.withWriteLock(...)`, writer-pool (`@Primary`, max=1), `PlatformTransactionManager`/`TransactionTemplate` (из `01-03`).
- Схема `sessions` (Flyway `V1__init.sql`, `00-04`): `session_id`, `started_at`, `ended_at`, `topic_id`, `model`, `message_count`, `end_reason`, `archive_path`, `processed`; `CHECK` I-1/I-2.
- Workspace: `~/.remembrancer/` (`WorkspaceInitializer`); каталог `archives/` создаётся при необходимости — его ещё нет.
- i18n: `messages_ru.properties` / `messages_en.properties`, префикс ключей `chat.*`; **ключей для завершения сессии нет**.

### 2. `SessionRepository.closeSession` — закрытие строки

**Расположение:** существующие `storage/SessionRepository.java` / `storage/JdbcSessionRepository.java` — **дополнить, не пересоздавать**.

```java
void closeSession(String sessionId, Instant endedAt, String endReason,
                  String archivePath, int messageCount);
```

- `UPDATE sessions SET ended_at=?, end_reason=?, archive_path=?, message_count=? WHERE session_id=? AND ended_at IS NULL` — условие `ended_at IS NULL` гарантирует однократное закрытие (иммутабельность, FR-RP-04).
- `endReason` ∈ `user_command|timeout|crash|shutdown` (I-2); `archivePath` — `NULL`, если архива нет (сессия без реплик, D-SESSION-WITHOUT-MESSAGES).
- `message_count` — фактическое число реплик из `messages` (для пустой сессии — `0`).
- `UPDATE` идёт под `ConcurrencyGuard.withWriteLock(...)` в транзакции writer-pool (D-CONCURRENCY) — как в `RawPersistService`.
- Нарушение `CHECK` (рассогласованная пара) ловится схемой → исключение → ERROR (D-FAIL-FAST).

### 3. `SessionArchiveService` — чтение `messages` → ZIP

**Расположение:** `src/main/java/kavalex/remembrancer/services/SessionArchiveService.java`.

**Контракт:**

```java
@Service
@RequiredArgsConstructor
public class SessionArchiveService {

    /** @return относительный путь к архиву, напр. "archives/2026-10-09/session-a1b2c3.zip". */
    String archive(SessionRow session, String endReason);
}
```

**Алгоритм (WF-2 §4.2 шаг 2, DATA_MODEL §4):**

1. `messageRepository.findBySessionId(sessionId)` — реплики **из таблицы `messages`**, не из `chat_memory` (ARCHITECTURE §17).
2. Пусто (`D-SESSION-WITHOUT-MESSAGES`) — `archive()` не вызывается; закрытие выполняет вызывающий код (§4), без `archive_path`.
3. Дата каталога — по `session.getStartedAt()` (`YYYY-MM-DD`), путь: `<workspace>/archives/<date>/session-<id>.zip`.
4. Собрать в памяти (Jackson — транзитивно со Spring Boot; `ObjectMapper` — бин или `new ObjectMapper()`; даты ISO-8601, `WRITE_DATES_AS_TIMESTAMPS = false`):
   - `messages.json`: `{ "session_id": ..., "messages": [ {"ts", "role", "content"}, ... ] }` — **без `schema_version`** (DATA_MODEL §4.1, D-B11); только `user.content`/`assistant.content` (FR-RP-06, I-15) — ровно то, что лежит в `messages`.
   - `metadata.json`: `schema_version` (константа `ARCHIVE_SCHEMA_VERSION = 1`), `session_id`, `started_at`, `ended_at` (значение `now()` этого завершения), `topic_id` (`NULL`), `model`, `message_count`, `end_reason` (DATA_MODEL §4.2).
5. Записать в `archives/<date>/session-<id>.zip.tmp` (ZipOutputStream, UTF-8), затем **атомарно** перенести в `session-<id>.zip` (`Files.move(..., StandardCopyOption.REPLACE_EXISTING, ATOMIC_MOVE)`).
6. Вернуть относительный путь — его в `closeSession` пишет вызывающий код.

**Правила:**

- `.zip.tmp` допустим — его предписывает WF-2 §4.2. Запрещён `.jsonl.tmp`/буферы реплик (D-NO-TMP): на всём пути реплики существуют только в `messages` (`01-03` §3).
- Архив **иммутабелен** (FR-RP-04): повторное создание файла для уже закрытой сессии не происходит — `closeSession` обновляет только строки с `ended_at IS NULL`; если файл существует — `REPLACE_EXISTING` в рамках первой (и единственной) архивации.
- Каталоги `archives/<date>/` создаются `Files.createDirectories`.
- Содержимое реплик в лог не писать (ARCHITECTURE §24): INFO — `session_id`, число реплик, путь к ZIP.

### 4. `SessionEndService` — оркестратор завершения

**Расположение:** `src/main/java/kavalex/remembrancer/services/SessionEndService.java`.

**Контракт:**

```java
@Service
@RequiredArgsConstructor
public class SessionEndService {

    /** Завершает активную сессию. Нет активной сессии — no-op. */
    void endSession(String endReason); // user_command | timeout | shutdown | crash
}
```

**Алгоритм (WF-2 §4.2, шаги 1–2, 11–13; без суммаризации):**

1. Активная сессия: `sessionService.getOrCreateActive()` → если реплик нет и сессия только что создана — закрыть без архива; практичнее: `sessionRepository.findActive()` — нет активной → no-op (повторный вызов триггера безопасен).
2. `processingRepository.setActive("archive", sessionId)` (I-3, существующий репозиторий). **UI-оверлея нет** — `OverlayBlocker` создаётся в `06-06`; здесь запись в `processing` информационная (нужна в т.ч. для `WF-2 §4.5` и `06-01`).
3. `archiveService.archive(session, endReason)` — если в `messages` есть реплики; иначе пропуск (D-SESSION-WITHOUT-MESSAGES).
4. `sessionRepository.closeSession(sessionId, endedAt=now, endReason, archivePath, messageCount)` — одной транзакцией под writer-lock.
5. `sessionService.clearHistory()` — очистка `chat_memory` по `conversationId = sessionId` (D-B2). `messages` **не удаляются** (ARCHITECTURE §17).
6. `processingRepository.clear()`.
7. UI (через `Platform.runLater`): сессия завершена; следующий `getOrCreateActive()` создаст новую. Новых LLM-вызовов нет.

**Порядок закрытия:** сначала ZIP, потом `closeSession`. Если `closeSession` не удался — ZIP существует, но сессия активна: ERROR; при следующем старте crash-recovery закроет сессию (`crash`), архив уже существует → `archive_path` перезаписывается путём (файл тот же); расхождение `end_reason` (user_command → crash) — допустимо и описано в «Риски».

### 5. Триггеры

**а) Кнопка «Завершить сессию»** (ROADMAP §4):

- `ChatView`: кнопка `endSessionButton` рядом с `sendButton` (паттерн ленивого построения контролов — как `sendButton`).
- `ChatController`: `endSessionButton.setOnAction(...)` → в отдельном потоке `chat-llm-` (не в JavaFX Thread) → `sessionEndService.endSession("user_command")`.
- i18n: ключи `session.end.button`, `session.end.done` в `messages_ru.properties` / `messages_en.properties`.

**б) Примитив `/end`** (D-B2; `01-01` §7 отнёс очистку сюда):

- В `ChatController.send()`: если ввод равен `/end` (trim) — не отправлять в LLM, вызвать `endSession("user_command")` в фоновом потоке, показать `session.end.done`.
- Это **не** `CommandHandler`: парсится только одна команда. Полноценный обработчик слэш-команд — `03-08`.

**в) Shutdown hook:**

- Слушатель `ApplicationShutdownEvent` (существующий, публикуется в `MainWindow`): `sessionEndService.endSession("shutdown")`.
- Выполнять синхронно в shutdown-пути; допустимо в `Platform.runLater` с ожиданием (shutdown в JavaFX — `Platform.exit()` из `MainWindow`, процесс жив ещё момент). Если сессия уже закрыта кнопкой — no-op (шаг 1).

**г) Таймаут неактивности (1 час, WF-2 §4.1):**

- В `SessionService` (или `SessionEndService`): поле `lastActivityAt`, обновляется при каждой отправленной реплике; `ScheduledExecutorService` (daemon) раз в минуту проверяет: активная сессия есть, `now - lastActivityAt > 1h` → `endSession("timeout")`.
- Ориентир — WF-2; точное значение — `remembrancer.session.idle-timeout` в `application.yml` (namespace `remembrancer.*` уже есть, `00-06`), дефолт `PT1H`.

**д) Crash-сценарий при старте** (FR-RP-05, WF-2 §4.5):

- Метод `recoverCrashedSession()` в `SessionEndService` (или отдельный `CrashRecovery` — по паттерну проекта): вызывается при старте **до** создания новой сессии (точка — `config/StartupInitializer` или как отдельная проверка в существующем `StartupChecker`).
- Если `sessionRepository.findActive()` находит строку: на момент старта новой сессии ещё нет → строка принадлежит прошлому запуску → `endSession("crash")`: архивация (если есть реплики), `closeSession(..., "crash", ...)`, `clearHistory()` по её `conversationId`.
- `processing` при этом: `ProcessingRepository.clearStaleProcessing()` (уже есть, `00-05`) + `clear()` (WF-2 §4.5).
- **Граница с `06-01`:** здесь — сам механизм; включение в расширенную цепочку pre-flight (GLiNER, NLI, seed-строки, критичность) — шаг `06-01`.

### 6. Обработка ошибок (WF-2 §4.3)

| Ситуация | Действие |
|---|---|
| Сбой на архивации (ошибка записи ZIP) | `ERROR` + сообщение в UI (`session.end.error`, читаемо — NFR-U-03); `processing` **не** очищается; сессия остаётся активной (`ended_at IS NULL`); `messages` не тронуты; UI разблокируется (`setBusy(false)`). Повторная попытка — при следующем завершении или при старте (crash-recovery). Очередь — `06-03`/`06-04`, здесь не создаётся |
| Сбой в `closeSession` (нарушение CHECK и т.п.) | `ERROR`; ZIP может существовать; сессия активна; сценарий как выше |
| Сессия уже закрыта (повторный триггер) | no-op (условие `ended_at IS NULL` в `UPDATE`) |
| Нет активной сессии | no-op |
| Сессия без реплик | Закрытие без архива: `ended_at`, `end_reason`, `message_count=0`, `archive_path=NULL` (FR-RP-07) — **не ошибка** |
| Ошибка очистки `chat_memory` | `WARN`/`ERROR`, не блокирует закрытие: сессия уже закрыта, `messages` целы |

### 7. Проверка в dev-режиме

```bash
./gradlew run
```

1. **Обычное завершение:** отправить 2 реплики → нажать «Завершить сессию».

   ```bash
   sqlite3 ~/.remembrancer/remembrancer.db \
     "SELECT session_id, ended_at, end_reason, archive_path, message_count FROM sessions ORDER BY started_at;"
   ls ~/.remembrancer/archives/*/
   ```

   Ожидание: строка закрыта (`ended_at`/`end_reason` заполнены, `end_reason='user_command'`), `archive_path` указывает на ZIP, `message_count=4` (или по числу реплик); в `archives/YYYY-MM-DD/` — `session-<id>.zip`.

2. **Состав архива:**

   ```bash
   unzip -p ~/.remembrancer/archives/<дата>/session-<id>.zip metadata.json
   unzip -p ~/.remembrancer/archives/<дата>/session-<id>.zip messages.json
   ```

   Ожидание: `metadata.json` — все поля DATA_MODEL §4.2; `messages.json` — `session_id` + массив реплик `ts`/`role`/`content` без `schema_version`; только `user`/`assistant` (I-15).

3. **`chat_memory` очищен, `messages` целы:**

   ```bash
   sqlite3 ~/.remembrancer/remembrancer.db \
     "SELECT COUNT(*) FROM SPRING_AI_CHAT_MEMORY WHERE conversation_id='<закрытый session_id>';"
   sqlite3 ~/.remembrancer/remembrancer.db \
     "SELECT COUNT(*) FROM messages WHERE session_id='<закрытый session_id>';"
   ```

   Ожидание: `0` и ненулевое число соответственно (D-B2, ARCHITECTURE §17).

4. **Сессия без реплик:** завершить сразу после старта (не отправляя сообщений) → `end_reason` заполнен, `archive_path IS NULL`, в `archives/` файла нет (D-SESSION-WITHOUT-MESSAGES). *Примечание:* если активная сессия создалась только в этом шаге — допустим no-op; проверять на сессии, у которой `message_count=0`, но строка уже создана (`getOrCreateActive` при первом вводе) — фактический путь: отправить `/end` без реплик.

5. **Crash-сценарий:** во время диалога `kill -9 <pid>` → перезапуск → строка прошлой сессии закрыта с `end_reason='crash'`, архив создан (FR-RP-05):

   ```bash
   sqlite3 ~/.remembrancer/remembrancer.db \
     "SELECT session_id, end_reason, archive_path FROM sessions WHERE end_reason='crash';"
   ```

6. **`/end`:** ввести `/end` → сообщение не уходит в LLM (в `messages` нет реплики `user` со значением `/end`), сессия закрыта.

7. **Негативный сценарий (WF-2 §4.3):** сделать каталог `~/.remembrancer/archives` только для чтения (`chmod 500`), завершить сессию → `ERROR` в UI, сессия активна, `processing` не пуст; вернуть права, повторить → успех. Убрать `chmod`.

8. **Сборка:** `./gradlew build` — SUCCESS (включая `ChatMemoryIT` 4/4 и `RemembrancerApplicationTests`).

---

## Критерий завершения

1. По кнопке «Завершить сессию» (и по `/end`) создаётся `archives/YYYY-MM-DD/session-<id>.zip` **атомарно** (без видимого `.tmp`-файла после успеха) — FR-RP-02.
2. ZIP содержит `messages.json` и `metadata.json` с полями по `DATA_MODEL §4.1`/`§4.2`; только `user.content`/`assistant.content` — FR-RP-03, FR-RP-06, I-15.
3. `sessions`: `ended_at` и `end_reason` заполнены одновременно, `archive_path`, `message_count` обновлены — I-1, I-2 (проверка `CHECK` проходит, запрос из §7.1 не даёт ошибок).
4. Повторное завершение той же сессии — no-op; архив не перезаписывается второй раз — FR-RP-04.
5. Сессия без реплик: `end_reason` заполнен, `message_count=0`, `archive_path IS NULL`, ZIP не создан — FR-RP-07, D-SESSION-WITHOUT-MESSAGES.
6. `kill -9` → перезапуск: активная сессия прошлого запуска закрыта с `end_reason='crash'` и заархивирована — FR-RP-05, WF-2 §4.5.
7. После завершения `chat_memory` по `conversationId` пуст, `messages` не тронуты — D-B2, ARCHITECTURE §17.
8. Сбой архивации: `ERROR` в UI, сессия остаётся активной, `processing` не очищен — WF-2 §4.3; в `pending_operations` записей не появляется.
9. Shutdown окна при открытой сессии: сессия закрыта с `end_reason='shutdown'` (или корректно закрыта при следующем старте как `crash` — допустимо, фиксируется в `ralph/DECISIONS.md`).
10. `./gradlew build` — SUCCESS; схема БД и `V1__init.sql` не изменялись.

---

## Что НЕ делается

- **Не реализуется** суммаризация, приветствие, бриф — Phase 2 (`02-01`…`02-04`); шаги WF-2 4–10 не выполняются.
- **Не создаётся** `CommandHandler` и остальные слэш-команды (`/new`, `/topic`…) — `03-08`; здесь только примитивный разбор строки `/end`.
- **Не создаётся** `OverlayBlocker` и UI-оверлей «Идёт обработка…» — `06-06`; блокировки UI на шаге `archive` в этом шаге нет (запись в `processing` есть).
- **Не создаётся** `PendingOperationsService` и запись в `pending_operations` при сбое архивации — `06-03`/`06-04`; для диалога очередь не используется никогда (D-DIALOG-NO-QUEUE, I-22).
- **Не интегрируется** crash-recovery в полную цепочку pre-flight (критичность, seed-строки, `schema_version`) — `06-01`; здесь — только механизм восстановления.
- **Не создаётся** статус-бар с состоянием LLM — `01-05`.
- **Не реализуются** темы: `topic_id` в `metadata.json` — всегда `NULL` (Phase 3).
- **Не создаются** `@Tool`-наборы, retrieval, `EmbeddingService` — Phase 2+.
- **Не реализуется** `OverlayBlocker`/`ResourceMonitor`, retry по событию — Phase 6.
- **Не изменяется** схема БД, `V1__init.sql`, `docs/*.md`, версия Spring AI (D-CHAT-MEMORY-SCHEMA-LOCK).
- **Не пишется** в `messages`/`chat_memory` кодом этого шага — запись остаётся в `RawPersistService`/advisor'е (`01-03`, `01-01`).

---

## Примечания и риски

**Риск 1. `.zip.tmp` vs D-NO-TMP.** D-NO-TMP запрещает промежуточные файлы **реплик** (`.jsonl.tmp`). `.zip.tmp` предписан самим WF-2 §4.2 («`.zip.tmp` → атомарное переименование»). При проверке `find -name "*.tmp"` учитывать: допустим краткоживущий `*.zip.tmp` в `archives/`, недопустимы `.jsonl`/буферы рядом с `messages`.

**Риск 2. Сессия из прошлого запуска и `getOrCreateActive`.** `01-01` намеренно переиспользует активную строку прошлого запуска. Crash-recovery закрывает её при старте **до** первого вызова `getOrCreateActive` — иначе диалог продолжится в «мёртвой» сессии и `end_reason=crash` будет смешан с новыми репликами. Порядок инициализации: recovery → далее `MainWindow`.

**Риск 3. `UPDATE` только с `ended_at IS NULL`.** Если гонка (кнопка + таймаут одновременно) —
оба вызова в `SessionEndService` сериализуются writer-lock; **весь поток `doEndActiveSession`
целиком под локом** (архивация → closeSession → суммаризация → очистка; аудит фазы 01,
`ralph/DECISIONS.md` 01/xx). Сессия повторно выбирается под локом — второй триггер получает
`findActive()=empty` → no-op (не ошибка).

**Риск 4. Атомарность `Files.move`.** `ATOMIC_MOVE` не поддержан на некоторых ФС — fallback `REPLACE_EXISTING` без `ATOMIC_MOVE` допустим только с логом `WARN`; на целевом workspace (APFS/ext4/NTFS) атомарность есть.

**Риск 5. Shutdown и живой поток.** **Любой** триггер закрытия сессии сначала отменяет активный
стрим и сохраняет частичный ответ ассистента — до снапшота `messages` (порт
`DialogStreamControl`, реализация `ChatController`; см. `ralph/DECISIONS.md` 01/xx, FR-RP-03).
Если процесс убит — закрытие произойдёт как `crash` при следующем старте (I-2).

**Риск 6. `end_reason` «не тот».** Сбой архивации при `user_command` → сессия остаётся активной → при следующем старте закроется как `crash`. Это соответствует FR-RP-05 (источник неизвестен на старте) и не нарушает I-1/I-2; в `metadata.json` попадёт фактический `end_reason`.

**Риск 7. Дата каталога по `started_at`.** Сессия, начатая вчера и завершённая сегодня, кладётся в `archives/<дата по started_at>/` (DATA_MODEL §4: «`<date>` — по `started_at`») — не по дате завершения.

**Риск 8. Часовой пояс.** Все `Instant` — ISO-8601 UTC; `YYYY-MM-DD` для каталога — в UTC (согласовать с `started_at`, иначе «сегодняшние» архивы разъедутся). При расхождении — описать в `ralph/DECISIONS.md`.

---

## Связанные шаги

- **Предыдущий:** `01-03-raw-persist.md` — транзакционная запись реплик в `messages` (источник данных для архива).
- **Следующий:** `01-05-status-bar.md` — статус-бар с состоянием LLM.
- **Далее:** Phase 2 (`02-01-summarize-task.md`) — суммаризация после завершения сессии (WF-2 шаги 4–10).
- **Связано:** `06-01-startup-checker.md` (crash-recovery в полном pre-flight), `06-06-overlay-blocker.md` (блокировка UI на `archive`), `03-08-commands.md` (полноценный `/end` в `CommandHandler`).
