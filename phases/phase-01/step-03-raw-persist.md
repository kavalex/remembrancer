# 01-03. Транзакционная запись реплик в `messages` (raw-persist)

## Мета

| Поле | Значение                                                                                                          |
| ---- | ----------------------------------------------------------------------------------------------------------------- |
| Шаг  | `01-03`                                                                                                           |
| Фаза | Phase 1 — Диалог и raw-persist                                                                                    |
| Слож | низкая                                                                                                            |
| ност |                                                                                                                   |
| ь    |                                                                                                                   |
| Обяз | обязательный                                                                                                      |
| ател |                                                                                                                   |
| ьнос |                                                                                                                   |
| ть   |                                                                                                                   |
| Зави | `01-01` (сессия, `MessageRepository` , `SessionService` , `chat_memory` ), `01-02` (стриминг; `ChatController`    |
| сит  | накапливает полный ответ)                                                                                         |
| от   |                                                                                                                   |
| Разб | `01-04` (чтение `messages` для архива), `01-05` (статус-бар), Phase 2+                                            |
| локи |                                                                                                                   |
| рует |                                                                                                                   |

## Цель

Сделать запись сырых реплик **транзакционной и атомарной** и зафиксировать **FAIL-FAST**-семантику диалога:

1. Ввести `RawPersistService` — единственную точку записи реплик в `messages`: каждый `INSERT` идёт под `ConcurrencyGuard.withWriteLock(...)` внутри транзакции на writer-pool (`maximumPoolSize=1`, `@Primary`).
2. Зафиксировать запрет промежуточных файлов: `messages` — **единственное** сырое хранилище вплоть до архивации (`01-04`); `.jsonl.tmp` и иные буферы реплик не создаются (**D-NO-TMP**)
3. Зафиксировать обработку сбоев: ошибка записи → откат транзакции + `ERROR` в UI; сбой LLM → `ERROR`, реплика пользователя сохранена, **в `pending_operations` записи нет** (D-DIALOG-NO-QUEUE, I-22).

**Границы:** `01-03` не меняет способ генерации/доставки ответа (стриминг — `01-02`) и не реализует архивацию (ZIP, crash, сессия без реплик — `01-04`). Тема (`topic_id`) по-прежнему `NULL`. Статус-бар — `01-05`. Слэш-команды — `03-08`+.

## Ссылки

**Требования:** FR-RP-01 (каждая реплика пишется в `messages` транзакционно; `.jsonl.tmp` не используется), FR-RP-06 (в SQLite — только `user.content` / `assistant.content`, I-15), FR-D-09 (соблюдение принципа fail-fast — функциональные сбои → ERROR), FR-D-15 (сбой LLM → ERROR, без отложенного повтора; реплика пользователя сохранена), NFR-U-03 (ошибки читаемо в чате).

**Решения:** D-NO-TMP (реплики — только в `messages`, транзакционно; никаких `.jsonl.tmp`), D-DIALOG-NO-QUEUE (диалог не ставится в очередь), D-FAIL-FAST (функциональные сбои → ERROR + сообщение), D-CONCURRENCY (writer-pool max=1; все записи через `ConcurrencyGuard`), D-B1 (в `messages`/`chat_memory` — только реплики), D-B3 (`conversationId = session_id`), D-ERROR-NOT-WARN (ошибки записи → ERROR).

**Инварианты:** I-22 (диалог не попадает в `pending_operations` при сбое LLM), I-15 (`chat_memory` — только `user`/`assistant`), I-20 (FK-целостность; `messages.session_id` ссылается на существующую сессию), I-1/I-2 (активная сессия остаётся `ended_at IS NULL` / `end_reason IS NULL` — завершение не в этом шаге).

**Разделы:** `ARCHITECTURE.md §5` (задача `raw-persist` — «Запись в `messages`»), `ARCHITECTURE.md §21` («Сервисы → Репозитории → SQLite: транзакционное взаимодействие через `ConcurrencyGuard`»), `ARCHITECTURE.md §24` (логирование), `DATA_MODEL.md §3.1` (`messages`), `DATA_MODEL.md §2` (конкурентность: writer-pool + PRAGMA), `DATA_MODEL.md §4` (архив читается из `messages`; `.jsonl.tmp` не используется), `WORKFLOWS.md WF-1 §3.1` (шаг 9 — «каждая реплика сразу в одной транзакции через writer-pool»), `WORKFLOWS.md WF-1 §3.3` (таблица обработки ошибок, строка «Ошибка записи в `messages` → ERROR. Транзакция откатывается»), `REQUIREMENTS.md §2.2`.

**Вне области:** архивация (ZIP, `messages.json`/`metadata.json`, `archive_path`, crash, сессия без реплик — `01-04`), статус-бар (`01-05`), `CommandHandler`/слэш-команды (`03-08`+), темы (`03-*`), суммаризация (Phase 2), `@Tool`-наборы и retrieval (Phase 2+), `OverlayBlocker` (`06-06`), `PendingOperationsService` (`06-03`).

---

## Содержание

### 1. Что уже есть (после `01-01` и `01-02`)

- `MessageRepository.append(String sessionId, String role, String content, Instant ts)` и `findBySessionId(...)` (`storage/`) — простой `INSERT` через `JdbcTemplate` без явной транзакции.
- `SessionService` (`services/`): `getOrCreateActive()`, `sessionId()`, `incrementMessageCount(sessionId)`, `clearHistory()`.
- `ChatController.send()` (`ui/`) в `chat-llm-`-потоке: пишет реплику `user` до вызова LLM, после успешного стрима — реплику `assistant`, затем `sessionService.incrementMessageCount(sessionId)`; `chat_memory` наполняется `MessageChatMemoryAdvisor` автоматически (только `user`/`assistant`, I-15). Ошибка — `chatView.showError(...)`, `setBusy(false)`.
- `ConcurrencyGuard.withWriteLock(...)` (`services/`) — fair `ReentrantLock`.
- Writer-pool — `@Primary` `HikariDataSource` (`WriterDataSourceConfig`, max=1); PRAGMA (`WAL`, `busy_timeout=5000`, `synchronous=NORMAL`, `foreign_keys=ON`) на соединение.
- Схема `messages` создана Flyway (`V1__init.sql`, `00-04`): `id`, `session_id`, `role CHECK (role IN ('user','assistant'))`, `content`, `ts`; индексы `idx_messages_session_ts`, `idx_messages_role`.
- Идентификатор сессии — `conversationId = session_id` (D-B3).

### 2. `RawPersistService` — транзакционная запись

**Расположение:** `src/main/java/kavalex/remembrancer/services/RawPersistService.java`.

**Назначение:** единственная точка записи диалоговых реплик. Инкапсулирует `ConcurrencyGuard` + транзакцию writer-pool. `ChatController` и последующие потребители (`01-04`) зависят от этого сервиса, а не пишут в `messages` напрямую.

**Контракт:**

```java
@Service
@RequiredArgsConstructor
public class RawPersistService {

    /** Реплика пользователя (вызывается ДО обращения к LLM, I-22). */
    void persistUser(String sessionId, String content, Instant ts);

    /** Реплика ассистента (после успешного ответа). */
    void persistAssistant(String sessionId, String content, Instant ts);
}
```

**Реализация (обе операции — одинаковый шаблон):**

```java
private void persist(String sessionId, String role, String content, Instant ts) {
    concurrencyGuard.withWriteLock(() ->
        transactionTemplate.executeWithoutResult(status -> {
            messageRepository.append(sessionId, role, content, ts);
            sessionRepository.incrementMessageCount(sessionId);
        }));
}
```

**Правила:**

- Атомарность на уровне приложения: запись реплики и инкремент `sessions.message_count` — **в одной транзакции**. При исключении — откат обеих операций (FR-RP-01, WF-1 §3.3).
- Запись под writer-lock: сериализует логическую операцию (D-CONCURRENCY). Writer-pool сам по себе сериализует соединения, но не логические транзакции — см. javadoc `ConcurrencyGuard`.
- `role` — только `user`/`assistant`; иные значения отвергаются схемой (`CHECK`) и не генерируются кодом.
- `ts` — `Instant.now()`, в БД пишется ISO-8601 UTC (как в `01-01`).
- FAIL-FAST: исключение не глотается (`D-ERROR-NOT-WARN`); наверх — `IllegalStateException`/исходное runtime-исключение, лог `ERROR` с `session_id` и `role` (без содержимого реплики).

**Транзакционный менеджер.** Транзакция — только на writer-pool (`@Primary`). Проверить, что в контексте есть однозначный `PlatformTransactionManager` для writer-`DataSource`:
- если Spring Boot предоставляет `DataSourceTransactionManager` для `@Primary`-`DataSource` — переиспользовать его (verify, don't recreate);
- иначе — определить явные бины в `WriterDataSourceConfig` (или выделенном `TransactionConfig`):

  ```java
  @Bean
  public PlatformTransactionManager writerTransactionManager(DataSource writerDataSource) {
      return new DataSourceTransactionManager(writerDataSource);
  }

  @Bean
  public TransactionTemplate transactionTemplate(PlatformTransactionManager tm) {
      return new TransactionTemplate(tm);
  }
  ```

  Параметр `DataSource writerDataSource` — именно `@Primary` writer-pool, не read-pool.

### 3. Запрет временных файлов (D-NO-TMP)

- Сырые реплики существуют **только** в `messages`. Ни `.jsonl`, ни `.jsonl.tmp`, ни буферных файлов в workspace не создаётся.
- Архив (`01-04`) формируется **из таблицы `messages`** по `session_id` (DATA_MODEL §4); до момента архивации файлов на диске нет.
- Проверка: `grep -rn "jsonl\|\.tmp" src/main/java` не находит создания файлов в пути диалога (исключение — не относится к `messages`).

### 4. Интеграция в `ChatController`

**Расположение:** `src/main/java/kavalex/remembrancer/ui/ChatController.java`.

Заменить прямые вызовы `messageRepository.append(...)` + `sessionService.incrementMessageCount(...)` на `rawPersistService`:

1. Перед вызовом LLM (в `chat-llm-`-потоке, до старта стрима):
   `rawPersistService.persistUser(sessionId, text, Instant.now())` — реплика пользователя сохраняется **до** обращения к модели (I-22, WF-1 §3.3).
2. В терминальном callback'е (`onComplete`):
   `rawPersistService.persistAssistant(sessionId, answer.toString(), Instant.now())` (только если ответ непустой).
3. В `error`-callback'е при обрыве стрима с непустым частичным ответом:
   `rawPersistService.persistAssistant(sessionId, partial, Instant.now())` (WF-1 §3.3 — «сохранить частичный ответ»).
4. Любое исключение из `RawPersistService` → `chatView.showError(...)` (`chat.error.llm`/читаемый текст), `chatView.setBusy(false)`; **в очередь не писать** (I-22).

**Правило:** `chat_memory` продолжает наполняться `MessageChatMemoryAdvisor` внутри `dialogChatClient` (как в `01-01`); `RawPersistService` не трогает `chat_memory` — он отвечает только за транзакционную запись `messages` + `message_count`.

### 5. Обработка ошибок (WF-1 §3.3)

| Ситуация | Действие |
|---|---|
| LLM недоступна при отправке | `ERROR` + сообщение; реплика пользователя сохранена (`persistUser` уже выполнен); **в `pending_operations` не пишется** (I-22) |
| LLM вернула ошибку / стрим упал | `ERROR` + сообщение (при частичном ответе — сохранить его); без отложенного повтора |
| Ошибка записи в `messages` | `ERROR`; транзакция **откатывается** (ни реплики, ни инкремента `message_count`); `setBusy(false)` |
| Пустой ответ ассистента | `persistAssistant` не вызывается; `message_count` не инкрементируется этим ходом |

### 6. Логирование и i18n

- Новых i18n-ключей не требуется: используется существующий `chat.error.llm`.
- Логирование (`ARCHITECTURE §24`): INFO — успешная запись реплики (`session_id`, `role`); ERROR — сбой записи или вызова LLM. **Содержимое реплик в лог не писать.** Логи из фонового потока — без обращения к JavaFX.

### 7. Проверка в dev-режиме

```bash
./gradlew run
```

1. Запустить Ollama (`ollama serve`); отправить сообщение, получить ответ.
2. Проверить транзакционную запись:

   ```bash
   sqlite3 ~/.remembrancer/remembrancer.db \
     "SELECT session_id, role, length(content) FROM messages ORDER BY id;"
   sqlite3 ~/.remembrancer/remembrancer.db \
     "SELECT session_id, message_count FROM sessions;"
   ```

   Ожидание: `messages` содержит пару `user`/`assistant`; `sessions.message_count` = числу реплик.

3. Проверить отсутствие временных файлов:

   ```bash
   find ~/.remembrancer -name "*.jsonl*" -o -name "*.tmp" 2>/dev/null
   ```

   Ожидание: пустой вывод в пути диалога.

4. **Негативный сценарий (I-22):** остановить Ollama, отправить сообщение → `ERROR` в UI (`setBusy(false)`); реплика `user` в `messages` есть; ответа `assistant` нет; очередь пуста:

   ```bash
   sqlite3 ~/.remembrancer/remembrancer.db \
     "SELECT COUNT(*) FROM pending_operations WHERE type = 'dialog';"
   ```

   Ожидание: `0` (в Phase 1 таблица `pending_operations` ещё не используется диалогом).

5. **Сценарий записи (rollback):** временный criteria-тест, бросающий исключение между `append` и инкрементом, должен показать, что в `messages` и `sessions.message_count` ничего не изменилось.

---

## Критерий завершения

1. Каждая реплика пишется в `messages` **в транзакции** через `ConcurrencyGuard` (+ writer-pool); `MessageRepository`/`SessionService` не вызываются из `ChatController` напрямую.
2. Инкремент `sessions.message_count` происходит **в той же транзакции**, что и `INSERT` в `messages`: после сбоя записи расхождения нет.
3. `.jsonl.tmp` и иные временные файлы в пути диалога **не создаются** (D-NO-TMP); сырое хранилище — только `messages`.
4. Сбой LLM во время диалога: `ERROR` в UI, `setBusy(false)`, реплика `user` в `messages`, **нулевое число записей `type='dialog'` в `pending_operations`** (D-DIALOG-NO-QUEUE, I-22).
5. Ошибка записи в `messages` → `ERROR`, транзакция откатывается (WF-1 §3.3).
6. Проверка по коду: в диалоговом пути нет создания файлов `.jsonl`/`.tmp` (см. §3).
7. `./gradlew build` — SUCCESS (включая `ChatMemoryIT` и `RemembrancerApplicationTests`).
8. Схема `messages`/`chat_memory` не изменялась; новые Flyway-миграции не добавлялись.

---

## Что НЕ делается

- **Не создаётся** архивация сессии: чтение `messages` для архива, `messages.json`/`metadata.json`, ZIP, `archive_path`, `ended_at`/`end_reason`, crash-сценарий, сессия без реплик — `01-04`.
- **Не создаётся** статус-бар (`StatusBar`) — `01-05`.
- **Не создаётся** `PendingOperationsService` и запись в `pending_operations` при сбое диалога — никогда для `dialog` (D-DIALOG-NO-QUEUE, I-22); сервис очереди — `06-03`.
- **Не меняется** стриминг и способ доставки ответа — `01-02` (готово).
- **Не создаются** `CommandHandler` и слэш-команды — `03-08`+.
- **Не создаётся** тема, `topic_id` остаётся `NULL` — Phase 3.
- **Не создаются** `@Tool`-наборы, retrieval, суммаризация — Phase 2+.
- **Не создаётся** `OverlayBlocker` — `06-06`.
- **Не меняется** схема `messages`/`chat_memory`, версия Spring AI (D-CHAT-MEMORY-SCHEMA-LOCK), `V1__init.sql` и `docs/*.md`.

---

## Примечания и риски

**Риск 1. Двойной инкремент `message_count`.** После `01-01` инкремент уже вызывался из `ChatController`. При переносе в `RawPersistService` убедиться, что старый вызов удалён — иначе `message_count` удвоится.

**Риск 2. Транзакционный менеджер не на writer-pool.** Если в контексте появится второй `PlatformTransactionManager` (например, для read-пула), `@Transactional`/`TransactionTemplate` может взять не тот. Явно привязать `DataSourceTransactionManager` к `@Primary` writer-`DataSource`.

**Риск 3. Рекурсивный writer-lock.** `ConcurrencyGuard` — `ReentrantLock`, повторный вход в том же потоке допустим, но нельзя вызывать `RawPersistService` внутри уже удерживаемого writer-lock другой операции, которая сама пишет `messages` — на этом шаге таких вызовов нет.

**Риск 4. Долгая транзакция.** Транзакция не должна охватывать вызов LLM: `persistUser` и `persistAssistant` — короткие отдельные транзакции до/после генерации. Только так соблюдается I-22 (реплика пользователя сохраняется даже при падении LLM).

**Риск 5. Соответствие `chat_memory` и `messages`.** `chat_memory` пишет advisor во время вызова; `messages` — `RawPersistService`. Полная атомарность пары «`chat_memory` + `messages`» на уровне одной БД-транзакции здесь не достигается (advisor пишет в процессе генерации) — это принято: `messages` — источник истины для архива (`01-04`), `chat_memory` — только контекст модели. Если потребуется строгая согласованность — рассмотреть отказ от авто-сохранения advisor'ом с явным `JdbcChatMemoryRepository.saveAll` внутри той же транзакции (проверить `saveAll` = delete+insert, `ralph/DECISIONS.md` 00/08).

**Риск 6. Содержимое реплик в логах.** Не логировать `content` (приватность) — только `session_id` и `role`.

---

## Связанные шаги

- **Предыдущий:** `01-02-streaming.md` — стриминг ответов через `Platform.runLater` (накопление полного текста в `ChatController`).
- **Следующий:** `01-04-end-session.md` — завершение сессии: чтение `messages` → ZIP (`raw-persist`), crash-сценарий, сессия без реплик.
- **Далее:** `01-05-status-bar.md` — статус-бар с состоянием LLM.
