# 02-01. Задача `summarize` со structured output (JSON Schema)

## Мета

| Поле | Значение |
|---|---|
| Шаг | `02-01` |
| Фаза | Phase 2 — Суммаризация |
| Сложность | средняя |
| Обязательность | обязательный |
| Зависит от | `01-05` (диалог, стриминг, raw-persist, завершение сессии), `00-06` (промпты и `ChatClient`) |
| Разблокирует | `02-02` (запись в `summaries`), `02-03` (эмбеддинг), `02-04` (приветствие) |

## Цель

Реализовать задачу суммаризации: `summarizeChatClient` (без `@Tool`, D-D4) + `SummarizationService`, который принимает транскрипт завершённой сессии и возвращает типизированный `SummaryContent` через structured output Spring AI (`.entity(...)`, `BeanOutputConverter`) — FR-S-07.

Вводятся две финальные сигнатуры Phase 2:
- `public SummaryContent SummarizationService.summarize(List<MessageRow> messages)`;
- `static String SummarizationService.renderTranscript(List<MessageRow> messages)`.

Плюс два стандарта фазы:
1. Все инъекции `ChatClient` — с `@Qualifier` (в контексте два бина типа `ChatClient`: `dialogChatClient`, `summarizeChatClient`).
2. Сервисы возвращают структуру; UI форматирует (`ENGINEERING §1`).

## Ссылки

**Требования:** FR-S-01, FR-S-07, FR-S-08 (сбой → ERROR, очередь — Phase 6).
**Решения:** D-D4, D-FAIL-FAST, D-ERROR-NOT-WARN, D-A6, D-ALL-IN-SQLITE.
**Инварианты:** I-5, I-16 (эмбеддинг — `02-03`).
**Разделы:** `ARCHITECTURE §4`, `§5`, `§18`; `DATA_MODEL §3.3`, `§5`; `WORKFLOWS §4.2 WF-2`; `ENGINEERING §1`, `§4`.

---

## Содержание

### 1. Что уже есть

- `MessageService.findBySessionId(sessionId)` (из `01-01`), `MessageRow` (`id`, `sessionId`, `role`, `content`, `ts`), `role ∈ {user, assistant}`.
- `llm/ChatClientConfig` создаёт `dialogChatClient` вручную (D-A6) с `MessageChatMemoryAdvisor`. `summarizeChatClient` ещё нет.
- `ui/ChatController` инжектит `ChatClient` как `private final ChatClient dialogChatClient;` — **без `@Qualifier`** (при единственном бине типа `ChatClient` работает).
- `PromptInitializer` копирует `classpath:prompts-templates/<task>.md` → `workspace/prompts/`; в списке задач — только `dialog`.
- `ChatModel` — Spring AI Ollama starter; `spring.ai.ollama.chat.options.model=qwen2.5:14b-instruct`.
- `RemembrancerProperties` (`remembrancer.*`, `@Validated`); Jackson databind; Spring AI BOM `2.0.1`.
- `lombok.config` — **проверить:** содержит ли `copyableAnnotations += ...Qualifier` (косвенный признак — `SessionEndService` уже использует `@Qualifier("sessionTimeoutScheduler")` на `final`-поле и собирается; значит, строка, скорее всего, есть).

### 2. Задачи

1. **`lombok.config`:** убедиться, что есть строка
   ```properties
   lombok.copyableAnnotations += org.springframework.beans.factory.annotation.Qualifier
   ```
   Если нет — добавить. Без неё `@RequiredArgsConstructor` не перенесёт `@Qualifier` с поля в параметр конструктора.

2. **`SummaryContent`** (`services/`):
   ```java
   public record SummaryContent(
           @JsonProperty("summary") String summary,
           @JsonProperty("facts") List<String> facts,
           @JsonProperty("decisions") List<String> decisions,
           @JsonProperty("open_questions") List<String> openQuestions
   ) { }
   ```
   Списки нормализовать в конструкторе до `List.of()`. `@JsonProperty` — источник JSON Schema для `BeanOutputConverter` (имена: `summary`, `facts`, `decisions`, `open_questions`).

3. **Шаблон `prompts-templates/summarize.md`** (по образцу `dialog.md`): роль суммаризатора, инструкция выделить `summary` (1 абзац), `facts`, `decisions`, `open_questions`; если раздела нет — пустой список. JSON-схему не встраивать (её добавляет `BeanOutputConverter`). Добавить `"summarize"` в `PromptInitializer.TASKS`.

4. **`RemembrancerProperties.Tasks.Summarize`** (`model: String`, `temperature: double`; дефолты — `qwen2.5:7b-instruct`, `0.1`). Значения — в `application.yml`:
   ```yaml
   remembrancer:
     tasks:
       summarize:
         model: qwen2.5:7b-instruct
         temperature: 0.1
   ```

5. **Бин `summarizeChatClient`** в `llm/ChatClientConfig` (рядом с `dialogChatClient`):
   ```java
   @Bean
   public ChatClient summarizeChatClient(ChatModel chatModel,
                                         WorkspaceInitializer workspaceInitializer,
                                         RemembrancerProperties properties) {
       var s = properties.getTasks().getSummarize();
       return ChatClient.builder(chatModel)
               .defaultSystem(buildSummarizePrompt(workspaceInitializer))
               .defaultOptions(OllamaOptions.builder()
                       .model(s.getModel()).temperature(s.getTemperature()).build())
               .build();
   }
   ```
   Без `@Tool` и `ChatMemory`. `buildSummarizePrompt` — `private static` (читает `workspace/prompts/summarize.md`; при отсутствии/ошибке чтения — `log.warn` + fallback на строку в коде: такой fallback предписан нормой `00-06`, который здесь уточняет поведение; аудит фазы 00 выровнял формулировку). Имя бина — `summarizeChatClient`.

6. **`SummarizationService`** (`services/`):
   ```java
   @Service
   @Slf4j
   @RequiredArgsConstructor
   public class SummarizationService {
       @Qualifier("summarizeChatClient")
       private final ChatClient summarizeChatClient;

       public SummaryContent summarize(List<MessageRow> messages) { ... }
       // Бюджет символов для LLM (remembrancer.tasks.summarize.transcript-max-chars, дефолт 12000;
       // аудит фазы 02, DECISIONS 02/xx): при превышении — самые поздние реплики (recent-first),
       // усечённая строка начинается с «(Ранние реплики опущены.)» (строка промпт-слоя,
       // к UI-i18n не относится); реплика длиннее бюджета срезается с головы.
       static String renderTranscript(List<MessageRow> messages, int maxChars) { ... }
   }
   ```
   - пустой список → `IllegalArgumentException`;
   - вызов: `summarizeChatClient.prompt().user(transcript).call().entity(SummaryContent.class)`;
   - `result == null` или `result.summary()` пуст → исключение (лог ERROR с числом реплик; без содержимого);
   - ошибки LLM пробрасываются (D-FAIL-FAST, D-ERROR-NOT-WARN);
   - БД не трогает.

7. **Правка `ChatController`:** добавить `@Qualifier("dialogChatClient")` на поле `ChatClient` (имя поля `dialogChatClient` — не менять):
   ```java
   @Qualifier("dialogChatClient")
   private final ChatClient dialogChatClient;
   ```

### 3. Критерий завершения

```bash
./gradlew build
# SUCCESS; контекст поднимается без NoUniqueBeanDefinitionException
```

```bash
grep -n "copyableAnnotations" lombok.config
# Строка ...Qualifier присутствует

grep -n "Qualifier" src/main/java/kavalex/remembrancer/services/SummarizationService.java
# @Qualifier("summarizeChatClient")

grep -n "Qualifier" src/main/java/kavalex/remembrancer/ui/ChatController.java
# @Qualifier("dialogChatClient"), @Qualifier("chatExecutor")
```

**Ручная проверка (dev, реальная LLM):**
```bash
ollama serve && ollama pull qwen2.5:7b-instruct && ./gradlew run
```
- в `workspace/prompts/` появился `summarize.md`, `dialog.md` не перезаписан;
- `SummarizationService.summarize(messages)` на 2–3 репликах возвращает `SummaryContent` с непустым `summary`; списки — возможно пустые; исключений нет;
- негативный: Ollama остановлена → `summarize(...)` бросает исключение (ERROR в логе); в `summaries`/`pending_operations` — пусто.

**Юнит-тест `SummarizationServiceTest` (без LLM):**
- `BeanOutputConverter<>(SummaryContent.class).getFormat()` содержит `summary`, `facts`, `decisions`, `open_questions`;
- парсинг образца JSON: `open_questions → openQuestions`, `null`-списки → `List.of()`;
- `renderTranscript(...)` даёт ожидаемый текст.

**Проверка отсутствия i18n в сервисе:**
```bash
grep -rn "I18n\|ResourceBundle" src/main/java/kavalex/remembrancer/services/SummarizationService.java
# пусто
```

### 4. Что НЕ делается

- `SessionEndOutcome`, `SessionEndService.endActiveSession(...)`, правка строки `endSession` в `ChatController`, оркестрация суммаризации при завершении сессии — **`02-02`**.
- `SummaryRow`/`SummaryRepository`/`JdbcSummaryRepository`/`SummaryService`, запись в `summaries`, `content_hash`, `revision=1`, FTS5 — **`02-02`**.
- `EmbeddingService`, `vec_embeddings`, `nomic-embed-text`, строка `copyableAnnotations += ...Value` — **`02-03`**.
- `SummarySnippets`, приветствие, i18n-ключ `session.end.done.with.summary`, обработка `SessionEndOutcome` в `ChatController` — **`02-04`**.
- `SummaryRef`/`SummaryDetail`, `SummaryView`, read-методы репозитория — **`02-05`**.
- `RetrievalService`, маркер `DialogToolProvider`, `defaultTools(...)` — **`02-06`**.
- Определение темы (`topic_id = NULL` до Phase 3), рефлексия, L3, RRF, `pending_operations`, `OverlayBlocker`.

### 5. Примечания

- **`NoUniqueBeanDefinitionException`** — главный риск: два бина `ChatClient` без `@Primary`. Решается правками §2 п. 1 и §2 п. 7.
- **Structured output и модель.** Если `qwen2.5:7b-instruct` «плывёт» по схеме — усилить промпт `summarize.md`, но не парсить текст вручную (FR-S-07).
- **`OllamaOptions`** жёстко привязывает задачу к Ollama — осознанно для Phase 2; выбор провайдера per-task — Phase 19.
- **`buildSummarizePrompt`** — `private static`; не делать публичным.
- **`@ConfigurationProperties`-модель** — `record`/constructor binding; Lombok `@Data` не использовать (ENGINEERING §4).

---

## Связанные шаги

- **Предыдущий:** `01-05-status-bar.md`.
- **Следующий:** `02-02-summary-storage.md` — `SessionEndOutcome`, `endActiveSession(String) → Optional<SessionEndOutcome>`, вызов `summarize(...)` из `SessionEndService`, запись в `summaries`, FTS5.