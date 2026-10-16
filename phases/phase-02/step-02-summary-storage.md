# 02-02. Запись саммари в `summaries` + FTS5-триггеры + `SessionEndOutcome`

## Мета

| Поле | Значение |
|---|---|
| Шаг | `02-02` |
| Фаза | Phase 2 — Суммаризация |
| Сложность | средняя |
| Обязательность | обязательный |
| Зависит от | `02-01` (`SummaryContent`, `SummarizationService`, `@Qualifier` в `ChatController`), `01-04` (текущие `SessionEndService`, `SessionArchiveService`, `ChatController`), `00-04` (схема `summaries`/`summaries_fts`), `00-05` (`ConcurrencyGuard`, writer-pool, `TransactionTemplate`) |
| Разблокирует | `02-03` (эмбеддинг в той же транзакции), `02-04` (приветствие), `02-05` (просмотр саммари), `02-06` (retrieval-инструменты) |

## Цель

1. Ввести `SessionEndOutcome` — `record (String sessionId, Optional<SummaryContent> summary)` (финальная форма сразу).
2. Переименовать `SessionEndService.endSession(String) → void` в `endActiveSession(String) → Optional<SessionEndOutcome>` (no-op без активной сессии → `Optional.empty()`).
3. Переименовать приватный `endActiveSession(SessionRow, String) → void` в `doEndActiveSession(SessionRow, String) → SessionEndOutcome`.
4. Встроить суммаризацию в `doEndActiveSession(...)` — между `closeSession` и `clearHistory`.
5. Обновить `checkIdleTimeout` и `recoverCrashedSession`, а также `ChatController`.
6. Записать L1-саммари в `summaries`: `revision=1`, `content_hash`, `status='on_clarification'`, `topic_id=NULL`, `level='L1'` — транзакционно через `ConcurrencyGuard`; FTS5 — триггерами (I-18).

**Финальные сигнатуры Phase 2** (не меняются downstream): `SessionEndOutcome`, `endActiveSession(String) → Optional<SessionEndOutcome>`, `doEndActiveSession(SessionRow, String) → SessionEndOutcome`, `SummaryService.persistSessionSummary(String, SummaryContent)`, `SummaryRow`, `SummaryRepository.insert(SummaryRow)`. Точка расширения `02-03` в `persistSessionSummary` фиксирует `embeddingService.indexSummary(row.summaryId(), row.content())` — без `model`.

## Ссылки

**Требования:** FR-S-01, FR-S-04, FR-S-05 (`topic_id = NULL` до Phase 3), FR-S-06, FR-S-08 (сбой → ERROR; очередь — Phase 6), FR-IDX-02 (индексация — `02-03`).
**Решения:** D-L3-REVISION-HISTORY, D-ALL-IN-SQLITE, D-CONCURRENCY, D-FAIL-FAST, D-ERROR-NOT-WARN, D-SESSION-WITHOUT-MESSAGES, D-DIALOG-NO-QUEUE, D-D4.
**Инварианты:** I-18, I-6, I-5.
**Разделы:** `DATA_MODEL §3.3`, `§3.4`, `§2`; `WORKFLOWS §4.2 WF-2` (шаги 2, 6–7, 11–13), `§4.3`; `ARCHITECTURE §5`, `§18`, `§21`, `§24`; `ENGINEERING §1`, `§4`.

---

## Содержание

### 1. Что уже есть

- `V1__init.sql` создаёт `summaries` (с `CHECK`-констрейнтами, индексами, `summaries_fts` + триггеры `summaries_ai`/`summaries_ad`/`summaries_au`). **Схему не меняем.**
- `02-01`: `services/SummaryContent`, `services/SummarizationService.summarize(List<MessageRow>) → SummaryContent` (инжектит `@Qualifier("summarizeChatClient")`), бин `summarizeChatClient`, шаблон `prompts-templates/summarize.md`, `RemembrancerProperties.Tasks.Summarize` + `remembrancer.tasks.summarize` в `application.yml`. `ChatController` инжектит `ChatClient` с `@Qualifier("dialogChatClient")`.
- **`01-04` фактически:**
  - `SessionEndService`: `public endSession(String) → void` (no-op при отсутствии активной сессии), приватный `endActiveSession(SessionRow, String) → void`; `checkIdleTimeout` → `endSession("timeout")`; `recoverCrashedSession` → `endActiveSession(session, "crash")`.
  - `SessionArchiveService.archive(SessionRow session, List<MessageRow> messages, String endReason, Instant endedAt) → String` — читает реплики снаружи (параметр), возвращает относительный путь.
  - `ChatController.requestSessionEnd(...)` и `onShutdown(...)` вызывают `sessionEndService.endSession(...)`.
- `SessionEndOutcome` **не существует** — вводится здесь.
- `ConcurrencyGuard`, writer-pool (`@Primary`), `TransactionTemplate` (из `01-03`).
- `MessageRepository.findBySessionId(sessionId) → List<MessageRow>` (используется в `SessionEndService`).
- `SessionEndServiceIT` — `@SpringBootTest`, содержит ручное `new SessionEndService(...)`.
- `SummaryRow`/`SummaryRepository`/`JdbcSummaryRepository`/`SummaryService` **нет**.

### 2. Задачи

1. **`SessionEndOutcome`** (`services/SessionEndOutcome.java`):
   ```java
   public record SessionEndOutcome(
           String sessionId,
           Optional<SummaryContent> summary
   ) { }
   ```
   `sessionId` — не `null`. `summary = Optional.empty()` для пустой сессии; `Optional.of(content)` после записи в `summaries`. Сбой суммаризации — исключение, не `Outcome`.

2. **`SummaryRow`** (`storage/SummaryRow.java`): `record` по 16 колонкам `DATA_MODEL §3.3`; JSON-поля — `String`; `created` — `Instant` (в БД — ISO-8601 UTC).

3. **`SummaryRepository`** (`storage/SummaryRepository.java`, `JdbcSummaryRepository.java`):
   ```java
   public interface SummaryRepository {
       void insert(SummaryRow summary);
   }
   ```
   `@Repository` + `@RequiredArgsConstructor`; `INSERT` всех 16 колонок; `summary_id` приходит готовым.

4. **`SummaryService`** (`services/SummaryService.java`):
   ```java
   @Service
   @Slf4j
   @RequiredArgsConstructor
   public class SummaryService {
       private final SummaryRepository summaryRepository;
       private final ConcurrencyGuard concurrencyGuard;
       private final TransactionTemplate transactionTemplate;
       private final RemembrancerProperties properties;

       static String renderMarkdown(SummaryContent content);
       static String sha256Hex(String content);
       public String persistSessionSummary(String sessionId, SummaryContent content);
   }
   ```
   `persistSessionSummary`: `markdown = renderMarkdown(content)`, `hash = sha256Hex(markdown)`, `model = properties.getTasks().getSummarize().getModel()`. `SummaryRow`: `summaryId` — 8 hex; `topicId = null`; `level = "L1"`; `status = "on_clarification"`; `revision = 1`; `contentHash = hash`; `created = Instant.now()`; JSON-поля — `null`. Запись:
   ```java
   return concurrencyGuard.withWriteLock(() -> transactionTemplate.execute(status -> {
       summaryRepository.insert(row);
       // 02-03: embeddingService.indexSummary(row.summaryId(), row.content());
       return row.summaryId();
   }));
   ```
   Комментарий — финальная сигнатура `indexSummary(summaryId, content)`, **без `row.model()`**.

5. **`renderMarkdown`** (`static`, детерминированная схема):
   ```markdown
   ## Суть

   <summary>

   ## Факты
   - <факт>

   ## Решения
   - <решение>

   ## Открытые вопросы
   - <вопрос>
   ```
   Секция `## Суть` — всегда; остальные — только если список непуст. `content_hash = sha256Hex(renderMarkdown(content))` — SHA-256 от строки `content`; вычисляем всегда.

6. **`summary_id`** — 8 hex (`SecureRandom`, 4 байта → 8 hex lowercase); `private static` в `SummaryService`.

7. **`SessionEndService`** — изменения контракта и тела:

   **Публичный:**
   ```java
   public Optional<SessionEndOutcome> endActiveSession(String endReason) {
       Optional<SessionRow> active = sessionRepository.findActive();
       if (active.isEmpty()) {
           log.info("Завершение сессии: активной сессии нет (endReason={}) — no-op", endReason);
           return Optional.empty();
       }
       return Optional.of(doEndActiveSession(active.get(), endReason));
   }
   ```

   **Приватный** `doEndActiveSession(SessionRow session, String endReason) → SessionEndOutcome`:
   1. `processingRepository.setActive("archive", sessionId)`.
   2. `messages = messageRepository.findBySessionId(sessionId)`.
   3. `archivePath = messages.isEmpty() ? null : archiveService.archive(session, messages, endReason, endedAt)`; `endedAt = Instant.now()`.
   4. `closeSession(...)` в транзакции под writer-lock (как сейчас).
   5. `try { if (!messages.isEmpty()) { processingRepository.setActive("summarize", sessionId); SummaryContent c = summarizationService.summarize(messages); String id = summaryService.persistSessionSummary(sessionId, c); summaryOpt = Optional.of(c); log.info("Саммари сессии {} создано (summaryId={})", sessionId, id); } else { log.info("Сессия {} без реплик — саммари не создаётся", sessionId); } } finally { try { sessionService.clearHistory(sessionId); } catch (RuntimeException ex) { log.error(...); } sessionService.resetAfterSessionEnd(); processingRepository.clear(); }`
   6. `log.info("Сессия {} завершена (endReason={}, реплик={}, archivePath={})", ...)`.
   7. `return new SessionEndOutcome(sessionId, summaryOpt);`

   **Обновить вызовы:** `checkIdleTimeout` → `endActiveSession("timeout")`; `recoverCrashedSession` → `doEndActiveSession(session, "crash")`. Добавить поля `SummarizationService summarizationService` и `SummaryService summaryService` (`@RequiredArgsConstructor`).

   **Порядок и атомарность:** ZIP → `closeSession` → суммаризация. Сбой суммаризации **не ломает закрытие сессии**: очистка — в `finally`; исключение пробрасывается наружу. Сбой на архивации/`closeSession` — `processing` **не** очищается (маркер для crash-recovery).

8. **`ChatController`** — заменить `sessionEndService.endSession(...)` → `sessionEndService.endActiveSession(...)` в `requestSessionEnd(...)` и `onShutdown(...)` (результат пока игнорируется; обработка — `02-04`). Инъекцию `@Qualifier("dialogChatClient")` и имя поля `dialogChatClient` — не трогать.

### 3. Критерий завершения

```bash
./gradlew build
# SUCCESS; включая ArchitectureTest, обновлённый SessionEndServiceIT, новый SummaryServiceIT
```

```bash
grep -n "endSession\|endActiveSession\|doEndActiveSession" src/main/java/kavalex/remembrancer/services/SessionEndService.java
# endActiveSession(String) → Optional<SessionEndOutcome> (публичный)
# doEndActiveSession(SessionRow, String) → SessionEndOutcome (приватный)
# endSession — отсутствует

grep -n "endSession\|endActiveSession" src/main/java/kavalex/remembrancer/ui/ChatController.java
# только endActiveSession (2 совпадения: requestSessionEnd + onShutdown)

grep -n "embeddingService.indexSummary" src/main/java/kavalex/remembrancer/services/SummaryService.java
# // 02-03: embeddingService.indexSummary(row.summaryId(), row.content());

grep -rn "INSERT INTO summaries" src/main/java
# только JdbcSummaryRepository
```

**Ручная проверка (dev, реальная LLM):**
- Завершить непустую сессию → в `summaries` ровно одна строка: `level='L1'`, `status='on_clarification'`, `revision=1`, `topic_id IS NULL`, `content_hash = sha256(content)`; `summaries_fts` синхронизирован (I-18).
- Пустая сессия → строки нет; `endActiveSession(...)` → `Optional.of(outcome)`, `outcome.summary() = Optional.empty()`.
- Повторный триггер (сессия уже закрыта) → `Optional.empty()`.
- Ollama остановлена, непустая сессия: ERROR; сессия закрыта; строки в `summaries` нет; `pending_operations` пуст.

**Тесты:**
- `SessionEndServiceIT` — обновить: `@MockitoBean SummarizationService`; вызовы `endSession(...)` → `endActiveSession(...)`; ручное `new SessionEndService(...)` — дополнить `summarizationService`, `summaryService`.
- `SummaryServiceIT` — непустая сессия → 1 строка в `summaries`, 1 в `summaries_fts`; пустая → 0.
- `ChatControllerTest` (если есть) — моки `endSession` → `endActiveSession`.

**Отсутствие i18n в `services`:**
```bash
grep -rn "I18n\|ResourceBundle" src/main/java/kavalex/remembrancer/services/SummaryService.java \
                                       src/main/java/kavalex/remembrancer/services/SessionEndService.java \
                                       src/main/java/kavalex/remembrancer/services/SessionEndOutcome.java
# пусто
```

### 4. Что НЕ делается

- `EmbeddingService`, `vec_embeddings`, `nomic-embed-text`, `lombok.copyableAnnotations += ...Value` — **`02-03`** (в `persistSessionSummary` только комментарий-точка-расширения).
- `SummarySnippets`, приветствие, i18n-ключ `session.end.done.with.summary`, обработка `SessionEndOutcome` в `ChatController` — **`02-04`**.
- `SummaryRef`/`SummaryDetail`, read-методы репозитория, `SummaryView` — **`02-05`**.
- `RetrievalService`, маркер `DialogToolProvider`, `defaultTools(...)` — **`02-06`**.
- `topic_id`, рефлексия/L1-L2-L3, RRF, `pending_operations`, `OverlayBlocker`, управление саммари (Phase 4).
- Не меняются сигнатуры `SummaryContent`/`SummarizationService` (`02-01`), `SessionArchiveService.archive(...)`, `SessionRepository.closeSession(...)`, `SessionService.clearHistory(String)`/`resetAfterSessionEnd()` (`01-04`).

### 5. Примечания

- **`Optional<SessionEndOutcome>`** — no-op без активной сессии, а не исключение: гонки `checkIdleTimeout`/shutdown/кнопки безопасны. `02-04` использует `.map(greetingService::greetingAfterSession).orElseGet(GreetingAfterSession::withoutSummary)`.
- **Сбой суммаризации** не должен ломать закрытие сессии: очистка — в `finally`, исключение пробрасывается.
- **Формат `content`** (Markdown из `SummaryContent`) — решение реализации; влияет на `content_hash`. Зафиксировать в `ralph/DECISIONS.md`; `renderMarkdown` держать `static`.
- **Приватность логов** — не логировать `content`/`summary`; только `session_id`, `summary_id`, число реплик, тип ошибки.

---

## Связанные шаги

- **Предыдущий:** `02-01-summarize-task.md`.
- **Следующий:** `02-03-embedding-service.md` — `EmbeddingService`, `upsert` в `vec_embeddings` (`scope='summary'`) **в той же транзакции** `persistSessionSummary` (заменяет комментарий-точку-расширения фактическим вызовом без правки сигнатуры).
- **Далее:** `02-04` (`Optional<SessionEndOutcome>.map(...)`), `02-05`, `02-06`.