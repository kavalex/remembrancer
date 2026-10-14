# 01-01. История в `chat_memory` и `messages`, сессии

## Мета

| Поле | Значение |
|---|---|
| Шаг | `01-01` |
| Фаза | Phase 1 — Диалог и raw-persist |
| Сложность | средняя |
| Обязательность | обязательный |
| Зависит от | `00-01` … `00-07` (каркас Phase 0), `00-08` (spike: `chat_memory` подтверждён) |
| Разблокирует | `01-02` (стриминг), `01-03` (транзакционная запись), `01-04` (завершение сессии), Phase 2+ |

## Цель

Ввести понятие **сессии** и подключить контекст диалога:

1. Активная сессия в таблице `sessions` (`session-<hex>`, `ended_at IS NULL`, `end_reason IS NULL`) — идентичность диалога.
2. История сессии в `chat_memory` (Spring AI `JdbcChatMemoryRepository`), `conversationId = session_id`; только реплики `user`/`assistant` (I-15).
3. Сырые реплики в `messages` (`user.content` / `assistant.content`).
4. Примитив очистки истории при завершении/новом чате.

После шага LLM помнит предыдущие реплики в рамках активной сессии; снаружи это видно по `sessions` (одна активная строка), `messages` (реплики) и `SPRING_AI_CHAT_MEMORY` (контекст модели).

**Границы:** `01-01` даёт базовую историю. Транзакционность пары (`chat_memory` + `messages`) и обработка сбоя LLM — `01-03`; завершение сессии и архив — `01-04`; стриминг — `01-02`; статус-бар — `01-05`.

## Ссылки

**Требования:** FR-D-01 (диалог в одном окне JavaFX), FR-D-02 (история сессии в `chat_memory`, доступна в течение сессии), FR-RP-01 (каждая реплика пишется в `messages`; `.jsonl.tmp` не используется — детали транзакции в `01-03`), FR-RP-06 (в архив и SQLite — только `user.content` / `assistant.content`, I-15), FR-RP-08 (активная сессия — `ended_at IS NULL` и `end_reason IS NULL`), NFR-U-01 (все действия в одном окне).

**Решения:** D-B1 (только реплики, без tool-calls), D-B2 (очистка `chat_memory` при `/end` и `/new`), D-B3 (`conversationId = session_id`), D-FLYWAY-CHAT-MEMORY (таблица `chat_memory` создаётся Flyway), D-CHAT-MEMORY-SCHEMA-LOCK (версия Spring AI зафиксирована), D-CONCURRENCY (writer-pool max=1, все записи — через `ConcurrencyGuard` — интеграция усиливается в `01-03`), D-NO-TMP (никаких временных файлов), D-SESSION-ACTIVE-NULLABLE (`end_reason` nullable + `CHECK`), D-DIALOG-NO-QUEUE (сбой LLM → ERROR, без очереди).

**Инварианты:** I-1, I-2 (активная сессия: `(ended_at IS NULL) = (end_reason IS NULL)`; значения `end_reason`), I-15 (`chat_memory` — только `user`/`assistant`), I-20 (FK-целостность через `PRAGMA foreign_keys=ON`).

**Разделы:** `ARCHITECTURE.md §3` (`ChatView`), `ARCHITECTURE.md §4` (оркестратор: `ChatClient` + `ChatMemory`), `ARCHITECTURE.md §17` (ChatMemory и архив — правило разделения), `ARCHITECTURE.md §24` (логирование), `DATA_MODEL.md §3.1` (`messages`), `DATA_MODEL.md §3.2` (`sessions`), `DATA_MODEL.md §3.16` (`chat_memory`), `WORKFLOWS.md WF-1` (обычный диалог, шаги 8–9), `REQUIREMENTS.md §2.1`, `REQUIREMENTS.md §2.2`.

**Вне области:** стриминг (`01-02`), транзакционная запись пары и обработка сбоя LLM (`01-03`), завершение сессии/архив/crash (`01-04`), статус-бар (`01-05`), слэш-команды `CommandHandler` (`03-08` и далее), темы (`03-*`), `@Tool`-наборы, retrieval, суммаризация (Phase 2), `OverlayBlocker` (`06-06`).

---

## Содержание

### 1. Что уже есть

- `sessions`, `messages`, `SPRING_AI_CHAT_MEMORY` созданы Flyway (`V1__init.sql`, шаг `00-04`). Схема `chat_memory` зафиксирована под Spring AI 2.0.1; `ChatMemoryIT` подтверждает запись/чтение и фильтрацию tool-сообщений.
- `spring.autoconfigure.exclude` содержит `JdbcChatMemoryRepositoryAutoConfiguration` — бин репозитория памяти создаём вручную.
- `spring.ai.chat.memory.repository.jdbc.initialize-schema=never` — Spring AI не трогает схему.
- `dialogChatClient` создан вручную без `ChatMemory` и `@Tool`. `ChatController` вызывает `dialogChatClient` без `conversationId` — контекст между репликами не сохраняется.
- `ConcurrencyGuard`, `writerDataSource` (`@Primary`, max=1), `readDataSource`, `ProcessingRepository` — есть.

### 2. `SessionRepository` и `JdbcSessionRepository`

**Расположение:** `src/main/java/kavalex/remembrancer/storage/SessionRepository.java` (интерфейс), `.../storage/JdbcSessionRepository.java` (реализация).

**Контракт (минимум):**

```java
public interface SessionRepository {
    void insert(SessionRow session);          // активная сессия
    Optional<SessionRow> findActive();        // ended_at IS NULL
    Optional<SessionRow> findById(String sessionId);
    void incrementMessageCount(String sessionId);
}
```

`SessionRow` — неизменяемый record: `sessionId`, `startedAt`, `endedAt`, `topicId`, `model`, `messageCount`, `endReason`, `archivePath`, `processed`.

**Реализация:**
- `@Repository`, `JdbcTemplate` (writer-pool через `@Primary`).
- `insert` пишет активную строку: `ended_at = NULL`, `end_reason = NULL`, `processed = 0`, `message_count = 0`.
- FK `topic_id → topics(topic_id)`: на этом шаге `topic_id = NULL` (темы — Phase 3).
- Соответствие I-1/I-2 обеспечивается `CHECK`-констрейнтами схемы; репозиторий не может записать рассогласованную пару.

**Правило:** завершение сессии (`ended_at`, `end_reason`, `archive_path`, `message_count`) — `01-04`; здесь только создание активной строки и чтение.

### 3. `SessionService`

**Расположение:** `src/main/java/kavalex/remembrancer/services/SessionService.java`.

**Ответственности:**

1. `@Service`.
2. `String sessionId()` / `SessionRow current()` — активная сессия текущего запуска.
3. `SessionRow getOrCreateActive()` — если есть активная строка (`ended_at IS NULL`), вернуть её; иначе создать новую:
   - `session_id = "session-" + <hex>` (hex из `SecureRandom`/`UUID` без дефисов, ≥ 12 символов);
   - `started_at = Instant.now()` в ISO-8601 UTC;
   - `model` — имя модели диалога из конфигурации;
   - `message_count = 0`.
4. `void incrementMessageCount(String sessionId)` — после успешной записи реплики.
5. `void clearHistory()` — очистка `chat_memory` для текущего `conversationId` (см. §5).

**Модель диалога:** `sessions.model NOT NULL`. Инжектить имя из `spring.ai.ollama.chat.options.model` (через `@Value`; при облачном провайдере — по тому же ключу в профиле) — источник единый с `dialogChatClient`.

**Замечание о crash-сессии:** если при старте найдена активная строка прошлого запуска, `01-01` переиспользует её. Закрытие `end_reason=crash` — `01-04`/`06-01`.

**Синглтон-состояние:** сервис хранит `currentSessionId` только как кэш; источник истины — таблица `sessions`.

### 4. `MessageRepository` и `JdbcMessageRepository`

**Расположение:** `src/main/java/kavalex/remembrancer/storage/MessageRepository.java`, `.../storage/JdbcMessageRepository.java`.

**Контракт:**

```java
public interface MessageRepository {
    void append(String sessionId, String role, String content, Instant ts);
    List<MessageRow> findBySessionId(String sessionId); // ORDER BY ts, id
}
```

- `role ∈ {user, assistant}` (схема `CHECK`).
- `ts` — ISO-8601 UTC.
- `findBySessionId` понадобится `01-04` (чтение `messages` для архива) и `01-03`.

**На этом шаге** запись — простой `INSERT` (без явной транзакции пары). Оборачивание пары «`chat_memory` + `messages`» в одну транзакцию через `ConcurrencyGuard` и FAIL-FAST — `01-03`.

### 5. Подключение `ChatMemory` к `dialogChatClient`

**Расположение:** `src/main/java/kavalex/remembrancer/llm/ChatMemoryConfig.java` (новые бины) + правка `ChatClientConfig`.

1. Бин `JdbcChatMemoryRepository`:

   ```java
   @Bean
   public JdbcChatMemoryRepository chatMemoryRepository(DataSource dataSource) {
       return JdbcChatMemoryRepository.builder().dataSource(dataSource).build();
   }
   ```

   `DataSource` — `@Primary` writer-pool. Автоконфигурация репозитория отключена в `application.yml` — бин создаём вручную.

2. Бин `ChatMemory`:

   ```java
   @Bean
   public ChatMemory chatMemory(JdbcChatMemoryRepository repository) {
       return MessageWindowChatMemory.builder()
               .chatMemoryRepository(repository)
               .maxMessages(/* окно, напр. 20–40 */)
               .build();
   }
   ```

   `JdbcChatMemoryRepository.saveAll` отфильтровывает `ToolResponseMessage` и `AssistantMessage` с tool-calls — в `chat_memory` попадают только реплики (I-15, подтверждено `ChatMemoryIT#toolMessagesAreNotPersisted`). Кастомный `ChatMemory` не требуется.

3. `dialogChatClient`: добавить `MessageChatMemoryAdvisor` (Spring AI) в `defaultAdvisors(...)`; в `ChatClientConfig` инжектить `ChatMemory`.

   ```java
   ChatClient.builder(chatModel)
       .defaultSystem(buildSystemPrompt(workspaceInitializer))
       .defaultAdvisors(MessageChatMemoryAdvisor.builder(chatMemory).build())
       .build();
   ```

4. `conversationId = session_id` (D-B3) — передаётся при вызове (см. §6), **не** хардкодится.

**Окно памяти:** `maxMessages` — верхняя граница контекста; при переполнении Spring AI оставляет последние N. Точное значение подобрать при отладке (ориентир 20–40). Персистентность в `chat_memory` от окна не зависит — усекается только подача в модель.

### 6. Изменения в `ChatController` (история в диалоге)

**Расположение:** `src/main/java/kavalex/remembrancer/ui/ChatController.java`.

На этом шаге:

1. Инжектить `SessionService` и `MessageRepository`.
2. При старте/первом сообщении — `sessionService.getOrCreateActive()`; получить `sessionId`.
3. В фоновом потоке вызвать `dialogChatClient` с параметром диалога:

   ```java
   dialogChatClient.prompt()
       .user(text)
       .advisors(a -> a.param(ChatMemory.CONVERSATION_ID, sessionId))
       .call()
       .content();
   ```

4. Записать реплику пользователя (`role=user`) и ответ ассистента (`role=assistant`) в `messages`, затем `sessionService.incrementMessageCount(sessionId)`.
   - Запись пользовательской реплики — до вызова LLM (чтобы при сбое LLM она осталась, I-22/WF-1 §3.3).
   - Ответ ассистента — после успешного ответа.
5. Обновление UI — по-прежнему только через `Platform.runLater`.

**Правило:** `chat_memory` наполняется автоматически advisor'ом; явных `saveAll` в `ChatController` не добавлять. В `messages` пишем явно через `MessageRepository`.

**Границы с `01-02`/`01-03`:** синхронный `call()` остаётся (стриминг — `01-02`); транзакционность пары и FAIL-FAST — `01-03`. Здесь допускается два отдельных `INSERT`.

### 7. Очистка истории (`/end`, `/new`)

**Примитив** (D-B2) — в `SessionService`:

```java
public void clearHistory() {
    chatMemory.clear(currentSessionId()); // chatMemory — Spring AI ChatMemory
}
```

- `/end`: очистка после архивации — вызывается из сценария завершения сессии (`01-04`).
- `/new`: очистка при старте нового чата — вызывается из обработчика `/new` (`03-08`).

**На этом шаге** реализуется только сам метод и его проверка; слэш-команды `CommandHandler` здесь **не** создаются. После `clear` следующий диалог начинается с пустого контекста.

**Важно:** очистка `chat_memory` не удаляет `messages` — сырой диалог остаётся для архивации (`DATA_MODEL §4`, `ARCHITECTURE §17`).

### 8. i18n

Новых ключей не требуется. Использовать существующий `chat.error.llm`. Логирование — `ARCHITECTURE §24`: INFO на старт сессии (`session_id`), WARN — только ресурсы, ERROR — функциональные сбои.

### 9. Порядок инициализации

1. Flyway применяет схему (есть).
2. `ChatMemoryConfig` создаёт `JdbcChatMemoryRepository` и `ChatMemory`.
3. `ChatClientConfig` собирает `dialogChatClient` с `MessageChatMemoryAdvisor` (**зависит от `ChatMemory`**; `@DependsOn("promptInitializer")` сохраняется).
4. `SessionService.getOrCreateActive()` вызывается лениво при первом сообщении (или из `StartupInitializer`) — активная строка появляется до записи реплик.

**Правило:** бин `dialogChatClient` не должен зависеть от состояния сессии (сессия — рантайм, а не конфигурация).

### 10. Проверка в dev-режиме

```bash
./gradlew run
```

Вручную:

1. Запустить Ollama (`ollama serve`), `./gradlew run`.
2. Отправить «Меня зовут Алекс».
3. Отправить «Как меня зовут?» — ответ должен использовать имя (контекст `chat_memory` работает).
4. Проверить БД:

   ```bash
   sqlite3 ~/.remembrancer/remembrancer.db \
     "SELECT session_id, role, substr(content,1,30) FROM messages ORDER BY id;"
   sqlite3 ~/.remembrancer/remembrancer.db \
     "SELECT conversation_id, type, substr(content,1,30) FROM SPRING_AI_CHAT_MEMORY ORDER BY sequence_id;"
   sqlite3 ~/.remembrancer/remembrancer.db \
     "SELECT session_id, ended_at, end_reason, message_count FROM sessions;"
   ```

   Ожидание:
   - в `messages` — 4 реплики (`user`, `assistant`, `user`, `assistant`);
   - в `SPRING_AI_CHAT_MEMORY` — только `USER`/`ASSISTANT`, `conversation_id = session_id` из `sessions`;
   - в `sessions` — одна строка: `ended_at IS NULL`, `end_reason IS NULL`, `message_count = 4`.

5. Проверка очистки (временный criteria-тест или вызов метода из REPL/теста): после `SessionService.clearHistory()` в `SPRING_AI_CHAT_MEMORY` нет строк для этого `conversation_id`, а `messages` сохраняются.

**Негативный сценарий:** остановить Ollama, отправить сообщение — ERROR в UI; реплика пользователя в `messages` присутствует; записи в `pending_operations` нет (I-22).

---

## Критерий завершения

1. При первом сообщении создаётся активная сессия `session-<hex>` (`ended_at IS NULL`, `end_reason IS NULL`, `message_count` растёт) — проверяется по `sessions`.
2. `dialogChatClient` использует `ChatMemory` с `conversationId = session_id`; LLM помнит предыдущие реплики в рамках сессии (тест «имя» выше).
3. `chat_memory` содержит только `user`/`assistant` (I-15) — `SELECT DISTINCT type` не выходит за `{USER, ASSISTANT}`.
4. `messages` содержит реплики с `role ∈ {user, assistant}` и `session_id` = `conversation_id`.
5. `SessionService.clearHistory()` очищает `chat_memory` для текущего `conversation_id`, не удаляя `messages`.
6. Схема `chat_memory` не изменялась (`initialize-schema=never`); Flyway-миграций в этом шаге не добавлялось.
7. `./gradlew build` — SUCCESS (включая `ChatMemoryIT` 4/4 и `RemembrancerApplicationTests`).
8. При закрытии окна процесс завершается.

---

## Что НЕ делается

- **Не реализуется** стриминг — `01-02`.
- **Не вводится** единая транзакция пары (`chat_memory` + `messages`) и FAIL-FAST-обёртка — `01-03`.
- **Не создаётся** завершение сессии: `ended_at`, `end_reason`, `archive_path`, ZIP, crash-сценарий, сессия без реплик — `01-04`.
- **Не создаётся** статус-бар — `01-05`.
- **Не создаётся** `CommandHandler` и слэш-команды `/end`, `/new` — `/end` в `01-04`, `/new` в `03-08`; здесь только примитив очистки.
- **Не создаётся** тема, `topic_id` остаётся `NULL` — Phase 3.
- **Не создаются** `@Tool`-наборы и retrieval — Phase 2+.
- **Не создаётся** суммаризация — Phase 2.
- **Не создаётся** `OverlayBlocker` — `06-06`.
- **Не создаётся** запись в `pending_operations` при сбое диалога — никогда (D-DIALOG-NO-QUEUE, I-22).
- **Не изменяется** `V1__init.sql` и другие `docs/*.md`.

---

## Примечания и риски

**Риск 1. Автоконфигурация `JdbcChatMemoryRepository` отключена.** Бин создаётся вручную. Если имя/пакет класса репозитория изменится при обновлении Spring AI — падение на старте. Не обновлять Spring AI без проверки миграций `chat_memory` (D-CHAT-MEMORY-SCHEMA-LOCK, `12-01`).

**Риск 2. API advisor.** Классы `MessageChatMemoryAdvisor`, константа `ChatMemory.CONVERSATION_ID` и билдеры `MessageWindowChatMemory` сверять с зафиксированной версией Spring AI (2.0.1). При расхождении — временный fallback: передавать историю вручную через `chatMemory.get(conversationId)` (также гарантирует I-15).

**Риск 3. `conversationId` не передан.** Если `advisors(a -> a.param(...))` не сработает, `MessageChatMemoryAdvisor` использует дефолтный id — история «смешается» между сессиями. Проверка: `conversation_id` в `chat_memory` = `session_id` из `sessions`.

**Риск 4. Рост контекста.** Без окна `maxMessages` контекст растёт до `num-ctx`. Задать окно; усечение затрагивает только подачу в модель, не `chat_memory`.

**Риск 5. Запись реплик вне транзакции.** На этом шаге возможен промежуточный сбой между `chat_memory` и `messages`. Это осознанно: целостность пары — `01-03` (I-27, FAIL-FAST).

**Риск 6. Активная сессия прошлого запуска.** Если предыдущий процесс упал, `ended_at IS NULL` — `getOrCreate` переиспользует строку. Корректное закрытие `end_reason=crash` — `01-04`/`06-01`; до этого диалог просто продолжается.

**Риск 7. Модель в `sessions.model`.** Источник — `spring.ai.ollama.chat.options.model`; при смене провайдера ключ должен быть согласован с профилем (`ARCHITECTURE §18`).

---

## Связанные шаги

- **Предыдущий:** `00-08-spike-external-deps.md` — spike (в т.ч. подтверждение схемы `chat_memory`).
- **Следующий:** `01-02-streaming.md` — стриминг ответов через `Platform.runLater`.
- **Разблокирует:** `01-02`, `01-03`, `01-04`, `01-05`, Phase 2+.
