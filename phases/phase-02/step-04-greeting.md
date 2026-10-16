# 02-04. Приветственное сообщение после сессии

## Мета

| Поле | Значение |
|---|---|
| Шаг | `02-04` |
| Фаза | Phase 2 — Суммаризация |
| Сложность | низкая |
| Обязательность | обязательный |
| Зависит от | `02-02` (`SessionEndService.endActiveSession(String) → Optional<SessionEndOutcome>`, `SessionEndOutcome(sessionId, Optional<SummaryContent> summary)`), `01-01`/`01-04`/`01-05` (`ChatController`, `ChatView`, `I18n`) |
| Разблокирует | `02-05` (переиспользует `SummarySnippets`), `02-06` |

## Цель

После завершения сессии показывать **приветствие с фрагментом саммари** (WF-2 §4.2, шаг 14). Пустая сессия — прежнее «Сессия завершена.». Наличие брифа (`deferred=0` → бриф) — Phase 7; здесь точка расширения оставляется, ветка не реализуется.

**Принцип слоёв** (ENGINEERING §1): `services` не форматирует UI-строки. `GreetingService` возвращает структуру `GreetingAfterSession`; `ChatController` выбирает i18n-ключ.

**Финальные сигнатуры Phase 2 (не меняются downstream):**
- `SummarySnippets.snippet(String) → String` (статический утиль);
- `GreetingAfterSession(boolean withSummary, String summarySnippet)` + фабрики `withoutSummary()`, `withSummary(String)`;
- `GreetingService.greetingAfterSession(SessionEndOutcome) → GreetingAfterSession`;
- `ChatController.formatGreeting(GreetingAfterSession) → String` (приватный).

**Строка `sessionEndService.endActiveSession(...)`** введена в `02-02` §7.3; в `02-04` не меняется — только начинает использоваться результат `Optional<SessionEndOutcome>`.

## Ссылки

**Требования:** FR-G-01, AC-1, FR-S-01, FR-I18N-01.
**Решения:** D-E1, D-SESSION-WITHOUT-MESSAGES, D-FAIL-FAST.
**Инварианты:** I-15.
**Разделы:** `ENGINEERING §1`, `§4`; `WORKFLOWS §4.2 WF-2` (шаг 14); `ARCHITECTURE §11`.

---

## Содержание

### 1. Что уже есть

- `ChatController.requestSessionEnd(endReason)` (из `01-04`; в `02-02` §7.3 вызывает `sessionEndService.endActiveSession(endReason)`): в фоне `chatExecutor`, успех → `Platform.runLater(chatView.showInfo(i18n.get("session.end.done")))`, сбой → `chatView.showSessionError(i18n.get("session.end.error"))`. `onShutdown(...)` — аналогично. `ChatClient` — с `@Qualifier("dialogChatClient")` (из `02-01`).
- i18n-ключи есть (в `messages.properties`, `messages_ru.properties`, `messages_en.properties`): `session.end.button`, `session.end.done`, `session.end.error`.
- `ChatView` — `showInfo(String)`, `showSessionError(String)`.
- `02-02`: `SessionEndOutcome(sessionId, Optional<SummaryContent> summary)`; `SessionEndService.endActiveSession(String) → Optional<SessionEndOutcome>` (empty — активной сессии нет).
- `02-01`: `services/SummaryContent` (record).
- `I18n` — доступ к `ResourceBundle`; **проверить** наличие перегрузки `get(String, Object...)` (в `ChatView` параметризованные строки используются).

### 2. Задачи

1. **`SummarySnippets`** (`services/SummarySnippets.java`) — утилитный класс (не бин):
   ```java
   public final class SummarySnippets {
       private static final int MAX_LENGTH = 200;
       private SummarySnippets() { }
       public static String snippet(String text) { ... }
   }
   ```
   Первая непустая строка `text`, обрезка до 200 символов + `…`; для `null`/blank — `""`. Единственная точка вычисления сниппета (переиспользуется в `02-05`).

2. **`GreetingAfterSession`** (`services/GreetingAfterSession.java`):
   ```java
   public record GreetingAfterSession(boolean withSummary, String summarySnippet) {
       public static GreetingAfterSession withoutSummary() {
           return new GreetingAfterSession(false, "");
       }
       public static GreetingAfterSession withSummary(String snippet) {
           if (snippet == null || snippet.isEmpty()) {
               throw new IllegalArgumentException("summary snippet must not be empty; use withoutSummary()");
           }
           return new GreetingAfterSession(true, snippet);
       }
   }
   ```
   Инвариант: `withSummary=true ⟹ summarySnippet непуст` (формально невыразимо обратное).

3. **`GreetingService`** (`services/GreetingService.java`), без `I18n`:
   ```java
   @Service
   @Slf4j
   public class GreetingService {
       public GreetingAfterSession greetingAfterSession(SessionEndOutcome outcome) {
           return outcome.summary()
                   .map(SummaryContent::summary)
                   .map(SummarySnippets::snippet)
                   .filter(s -> !s.isEmpty())
                   .map(GreetingAfterSession::withSummary)
                   .orElseGet(GreetingAfterSession::withoutSummary);
       }
   }
   ```
   `@RequiredArgsConstructor` не нужен (нет `final`-полей).

4. **`ChatController`** — инжектировать `GreetingService` (конструктор расширится). В `requestSessionEnd(...)` использовать результат `endActiveSession`:
   ```java
   Optional<SessionEndOutcome> outcomeOpt = sessionEndService.endActiveSession(endReason);
   GreetingAfterSession greeting = outcomeOpt
           .map(greetingService::greetingAfterSession)
           .orElseGet(GreetingAfterSession::withoutSummary);
   Platform.runLater(() -> {
       chatView.endAssistant();
       chatView.setBusy(false);
       chatView.showInfo(formatGreeting(greeting));
   });
   ```
   Приватный метод:
   ```java
   private String formatGreeting(GreetingAfterSession greeting) {
       if (greeting.withSummary()) {
           return i18n.get("session.end.done.with.summary", greeting.summarySnippet());
       }
       return i18n.get("session.end.done");
   }
   ```
   Без проверки `!snippet.isEmpty()` — инвариант `GreetingAfterSession` это гарантирует. Ветка `catch` не меняется. `onShutdown(...)` — не трогаем (результат игнорируется).

5. **`I18n.get(String, Object...)`** — если перегрузки нет, добавить:
   ```java
   public String get(String key, Object... args) {
       return MessageFormat.format(bundle.getString(key), args);
   }
   ```

6. **i18n-ключ** (во все три файла):
   ```properties
   session.end.done.with.summary=Сессия завершена. Итог: {0}
   ```
   `session.end.done` — без изменений.

### 3. Критерий завершения

```bash
./gradlew build
# SUCCESS: ArchitectureTest, SummarySnippetsTest, GreetingAfterSessionTest, GreetingServiceTest, ChatControllerTest
```

```bash
grep -n "IllegalArgumentException" src/main/java/kavalex/remembrancer/services/GreetingAfterSession.java
# ровно одна ветка в withSummary(String)

grep -A2 "formatGreeting" src/main/java/kavalex/remembrancer/ui/ChatController.java
# if (greeting.withSummary()) без проверки snippet.isEmpty()

grep -n "public String get" src/main/java/kavalex/remembrancer/i18n/I18n.java
# get(String) и get(String, Object...)

grep -rn "I18n\|ResourceBundle\|MessageFormat" src/main/java/kavalex/remembrancer/services/GreetingService.java
# пусто
```

**Ручная проверка (dev):** завершить непустую сессию → «Сессия завершена. Итог: …»; пустую → «Сессия завершена.» (без итога). Приветствие **не** попадает в `messages` (I-15).

**Тесты:**
- `SummarySnippetsTest` (unit): `null`/`""`/`"   "` → `""`; `"first\nsecond"` → `"first"`; >200 символов → обрезка с `…`; ровно 200 → без обрезки.
- `GreetingAfterSessionTest`: фабрики; `withSummary("")` и `withSummary(null)` → `IllegalArgumentException`.
- `GreetingServiceTest`: `Optional.empty()` → `withoutSummary`; с непустым `summary` → `withSummary` + обрезка; пустой `summary` → `withoutSummary`.
- `ChatControllerTest` (если есть) — мок `endActiveSession` возвращает `Optional<SessionEndOutcome>`; проверка `showInfo` для обеих веток.

### 4. Что НЕ делается

- Ветка брифа (D-E1) — Phase 7; greeting-router и выбор темы — Phase 3; LLM в приветствии не участвует.
- `SummaryRef`/`SummaryDetail`/`SummaryView` — `02-05`; `RetrievalService`/`DialogToolProvider` — `02-06`.
- Персонализация приветствия (личное обращение) — Phase 7 (`soul.content`); `remembrancer.greeting.*`-ключи не вводить.
- `OverlayBlocker` — Phase 6; `I18n` в `services` не инжектить; `@Qualifier` в `ChatController` не трогать; строку `endActiveSession(...)` не менять.

### 5. Примечания

- **`I18n.get(String, Object...)`** — если отсутствует, добавить через `MessageFormat`; в `ChatView` параметризованные строки уже используются, интерфейс согласовать.
- **Приватность** — не логировать содержимое саммари (`ARCHITECTURE §24`).
- **Пустой итог** — если `summary` пуст/`null`, `GreetingService` вернёт `withoutSummary()`; состояние «`withSummary=true`, пустой `snippet`» недостижимо (`GreetingAfterSession` §2 п. 2).
- **`@RequiredArgsConstructor`** в `GreetingService` не нужен — нет зависимостей.

---

## Связанные шаги

- **Предыдущий:** `02-03-embedding-service.md`.
- **Следующий:** `02-05-summary-view.md` — переиспользует `SummarySnippets` в `SummaryService.toRef`.
- **Разблокирует:** `02-05`, `02-06`.