# 02-06. `@Tool listSummaries`, `@Tool readSummary` для `dialogChatClient`

## Мета

| Поле | Значение |
|---|---|
| Шаг | `02-06` |
| Фаза | Phase 2 — Суммаризация |
| Сложность | средняя |
| Обязательность | обязательный |
| Зависит от | `02-05` (DTO `SummaryRef`/`SummaryDetail`, read-методы `SummaryService`), `02-04` (`SummarySnippets`), `02-02` (`SessionEndOutcome`, `endActiveSession` в `ChatController`), `02-01` (`@Qualifier`), `02-03` (`lombok.config`), `00-06`/`01-01` (`ChatClientConfig`) |
| Разблокирует | Фаза 3 (темы), Фаза 4 (расширение retrieval) |

## Цель

Дать диалоговой LLM доступ к саммари через `@Tool listSummaries(...)` и `@Tool readSummary(summaryId)` в `dialogChatClient` (D-D4, FR-D-04). Инструменты — read-only.

**Регистрация инструментов** — через маркер `DialogToolProvider` (в `llm/`); `dialogChatClient` инжектит `List<DialogToolProvider>` и передаёт их в `.defaultTools(...)`. `RetrievalService implements DialogToolProvider` живёт в `core/`. Направление `core → llm` разрешено (`ENGINEERING §1`); `llm → core` не вводится. При появлении новых инструментов (Phase 4/5/8) их бины реализуют маркер — `ChatClientConfig` не трогается.

**Финальные сигнатуры Phase 2:**
- `public interface DialogToolProvider { }` (пустой маркер);
- `public List<SummaryRef> RetrievalService.listSummaries(Integer limit)`;
- `public SummaryDetail RetrievalService.readSummary(String summaryId)`;
- расширение `dialogChatClient(..., List<DialogToolProvider> toolProviders)` (обратносовместимо для существующей инъекции по `@Qualifier`).

## Ссылки

**Требования:** FR-D-04, FR-S-01, FR-D-01.
**Решения:** D-D4, D-D1, D-ALL-IN-SQLITE, D-A6.
**Инварианты:** I-15, I-16.
**Разделы:** `ARCHITECTURE §4`, `§6.1`, `§19.10`, `§20`; `ENGINEERING §1`, `§2`; `WORKFLOWS §3 WF-1`.

---

## Содержание

### 1. Что уже есть

- `llm/ChatClientConfig`: `dialogChatClient` вручную (D-A6) — `defaultSystem`, `MessageChatMemoryAdvisor`; `.defaultTools(...)` не используется. Там же — `summarizeChatClient` (без `@Tool`).
- `ChatModel`, `ChatMemory`, `WorkspaceInitializer` — Spring-бины.
- `02-05`: `SummaryService.recentSummaries(int) → List<SummaryRef>`, `SummaryService.findDetail(String) → Optional<SummaryDetail>`; `SummaryRef`/`SummaryDetail` — records в `services`.
- `02-04`: `SummarySnippets.snippet(String)`.
- `02-02`: `ChatController.requestSessionEnd(...)`/`onShutdown(...)` вызывают `sessionEndService.endActiveSession(...)` (возвращает `Optional<SessionEndOutcome>`).
- `02-01`: `ChatController` инжектит `ChatClient` с `@Qualifier("dialogChatClient")`.
- `lombok.config`: `copyableAnnotations += ...Qualifier`, `...Value`.
- `core/`, `RetrievalService`, маркер `DialogToolProvider` — отсутствуют.

### 2. Задачи

1. **`DialogToolProvider`** (`llm/DialogToolProvider.java`):
   ```java
   package kavalex.remembrancer.llm;
   public interface DialogToolProvider { }
   ```
   Пустой `public interface`; реализуется Spring-бинами; не переносится в `core/`.

2. **`RetrievalService`** (`core/RetrievalService.java`):
   ```java
   @Component
   @Slf4j
   @RequiredArgsConstructor
   public class RetrievalService implements DialogToolProvider {
       private static final int DEFAULT_LIMIT = 10;
       private static final int MAX_LIMIT = 50;
       private final SummaryService summaryService;

       @Tool(description = "Возвращает список последних саммари сессий (id, дата, краткий фрагмент).")
       public List<SummaryRef> listSummaries(
               @ToolParam(description = "Сколько записей вернуть", required = false) Integer limit) {
           int effective = (limit == null || limit <= 0) ? DEFAULT_LIMIT : Math.min(limit, MAX_LIMIT);
           return summaryService.recentSummaries(effective);
       }

       @Tool(description = "Возвращает полное содержимое саммари (Markdown) по его id.")
       public SummaryDetail readSummary(
               @ToolParam(description = "Идентификатор саммари (summary_id)") String summaryId) {
           return summaryService.findDetail(summaryId).orElse(null);
       }
   }
   ```
   Переиспользует `SummaryRef`/`SummaryDetail` из `services` — своих DTO в `core/` не создавать. `readSummary` для отсутствующего id возвращает `null` (не бросает). Логи INFO: `count`/`summary_id`; `content`/`snippet` — не логировать.

3. **`ChatClientConfig`** — добавить параметр и `.defaultTools(...)`:
   ```java
   @Bean
   @DependsOn("promptInitializer")
   public ChatClient dialogChatClient(ChatModel chatModel,
                                      ChatMemory chatMemory,
                                      WorkspaceInitializer workspaceInitializer,
                                      List<DialogToolProvider> toolProviders) {
       return ChatClient.builder(chatModel)
               .defaultSystem(buildSystemPrompt(workspaceInitializer))
               .defaultAdvisors(MessageChatMemoryAdvisor.builder(chatMemory).build())
               .defaultTools(toolProviders.toArray())
               .build();
   }
   ```
   Импортов из `core` нет. `buildSystemPrompt` остаётся `private static`. `summarizeChatClient` — без изменений и **без** `List<DialogToolProvider>` в параметрах.

### 3. Критерий завершения

```bash
./gradlew build
# SUCCESS: ArchitectureTest (llm ∤ core, ui ∤ storage), RetrievalServiceTest, smoke-тест контекста
```

```bash
grep -rn "implements DialogToolProvider" src/main/java/kavalex/remembrancer/core/RetrievalService.java
# совпадение

grep -rn "DialogToolProvider" src/main/java/kavalex/remembrancer/llm/ChatClientConfig.java
# List<DialogToolProvider> toolProviders

grep -rn "RetrievalService\|core\." src/main/java/kavalex/remembrancer/llm/
# пусто

grep -rn "storage" src/main/java/kavalex/remembrancer/core/RetrievalService.java
# пусто
```

**Ручная проверка (dev):** `ollama serve && ./gradlew run`; завершить непустую сессию; в чате «Покажи последнее саммари» — LLM вызывает `listSummaries` и `readSummary`; `SELECT COUNT(*) FROM summaries` до/после — одинаково.

**Тесты:**
- `RetrievalServiceTest` (unit, mock `SummaryService`): `listSummaries(null/0/-1)` → `recentSummaries(10)`; `listSummaries(100)` → `recentSummaries(50)`; `readSummary("existing")` → `detail`; `readSummary("missing")` → `null`.
- Smoke `@SpringBootTest`: контекст поднимается без `NoUniqueBeanDefinitionException`; `RetrievalService` — единственный `DialogToolProvider`; `summarizeChatClient` создан без `List<DialogToolProvider>`.

### 4. Что НЕ делается

- `listArtifacts`/`readArtifact`/`listKnowledge`/`readKnowledge`/`getProfile` — Phase 5; `searchMemory`/`searchTopicMemory` — Phase 4; `getL3` — Phase 8; фильтрация по теме, RRF/cosine.
- Свои DTO в `core/`; собственный `Snippet`-метод; `buildSystemPrompt` `public`.
- Перенос `dialogChatClient` в `core/DialogChatClientConfig`; инъекция `RetrievalService` в `llm/`.
- Изменение `ChatController` (уже готов: `@Qualifier("dialogChatClient")` — `02-01`; `endActiveSession(...)` — `02-02`; `formatGreeting(...)` — `02-04`).
- Изменение сигнатур `SummaryRef`/`SummaryDetail`, `SummaryService.recentSummaries`/`findDetail`, `SessionEndOutcome`, `endActiveSession`, `SummarySnippets.snippet`.

### 5. Примечания

- **`llm ∤ core`:** `ChatClientConfig` ссылается только на свой маркер; реализации — в `core/` (направление `core → llm`).
- **Размер контекста:** `listSummaries` возвращает только `snippet` (без `content`); содержимое — через `readSummary` (`ARCHITECTURE §19.10`).
- **Пустой список** `List<DialogToolProvider>` допустим — `.defaultTools(new Object[0])`.
- **Приватность:** не логировать `content`/`snippet` (`ARCHITECTURE §24`).
- **`@Tool`-описания** — на русском в аннотациях (не UI-строки, локализация не требуется).

---

## Связанные шаги

- **Предыдущий:** `02-05-summary-view.md`.
- **Следующий:** Фаза 3 — темы, greeting-router, GLiNER2.5-Decide setup (`03-01`).
- **Разблокирует:** `03-*`, `04-05` (расширение retrieval через `implements DialogToolProvider`).