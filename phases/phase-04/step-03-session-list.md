# 04-03. Экран списка сессий и экран обработки архива

## Мета

| Поле | Значение |
|---|---|
| Шаг | `04-03` |
| Фаза | Phase 4 — Управление саммари и векторный поиск |
| Сложность | высокая |
| Обязательность | обязательный |
| Зависит от | `04-01` (операции с саммари), `04-02` (перегенерация), `01-01` (`SessionRow`, `sessions`), `02-05` (`SummaryView`) |
| Разблокирует | `04-06` (`/reindex` пересобирает то, что видно в списке) |

## Цель

Показать историю сессий и дать возможность разобрать архив: увидеть существующие саммари,
создать новые, перегенерировать, удалить (FR-M-06).

## Ссылки

**Требования:** FR-M-06, FR-S-01..08, FR-M-05.
**Решения:** D-ALL-IN-SQLITE, D-CONCURRENCY, D-FAIL-FAST.
**Инварианты:** I-1, I-2, I-16, I-18, I-20.
**Разделы:** `ARCHITECTURE §6`, `§19.10`, `§20`; `ENGINEERING §1`, `§3.5`; `WORKFLOWS §WF-8`; `DATA_MODEL §3.2`, `§3.3`.

---

## Содержание

### 1. Что уже есть

- `storage/SessionRepository` — `insert`, `findActive`, `findById`, `assignTopic`,
  `incrementMessageCount`, `closeSession`. Выборки «все сессии» / «постранично» **нет**.
- `storage/SessionRow` — `sessionId, startedAt, endedAt, topicId, model, messageCount, endReason,
  archivePath, processed`.
- Схема: `idx_sessions_started`, `idx_sessions_topic`; `processed IN (0,1)`; связь с `topics` по FK.
- `services/SessionEndService.endActiveSession(...)` — закрывает сессию, делает ZIP, вызывает
  суммаризацию; сбой суммаризации пробрасывается наружу (D-FAIL-FAST). Очередь отложенных
  операций `pending_operations` в коде **отсутствует** — она появится в Phase 6 (FR-S-08).
- `ui/SummaryView` — список последних саммари (`recentSummaries`), `showDetail`.
- `ui/MainWindow` — `SplitPane` слева: `TopicTreeView` + `SummaryView`; центральная область —
  чат; нижняя — `StatusBar`.

### 2. Задачи

1. **`storage/SessionRepository`** — добавить:
   ```java
   List<SessionRow> findRecent(int limit);
   List<SessionRow> findByTopic(String topicId, int limit);
   int countAll();
   ```
   `findRecent` — `ORDER BY started_at DESC, session_id` (индекс `idx_sessions_started`);
   `findByTopic` — фильтр по `topic_id` (индекс `idx_sessions_topic`); `SessionRow` **без изменений**.

2. **`services/SessionListService`** (`@Service @Slf4j @RequiredArgsConstructor`) — DTO для UI:
   ```java
   public record SessionRef(String sessionId, Instant startedAt, Instant endedAt,
                            String topicId, String topicDisplayName, int messageCount,
                            String endReason, boolean processed) { }
   ```
   `List<SessionRef> recent(int limit)` — join с `topics` для `displayName` (иначе `null`);
   `List<SessionRef> byTopic(String topicId, int limit)`.
   Логирование — DEBUG (списочное чтение, ENGINEERING §3.6; см. `phase-03-cleanup`, C-03).

3. **`services/ArchiveProcessingService`** (`@Service @Slf4j @RequiredArgsConstructor`):
   - `List<SummaryRef> summariesOf(String sessionId)` — через `SummaryRepository.findBySession`;
     требуется расширение порта:
     ```java
     List<SummaryRow> findBySession(String sessionId);
     ```
     (`WHERE session_id = ? ORDER BY created`; индекс `idx_summaries_topic` не подходит — при
     необходимости отдельный индекс **не** добавляем: объём мал, миграций в шаге нет).
   - `String createSummary(String sessionId)` — читает транскрипт через
     `MessageRepository.findBySessionId(sessionId)` (ZIP не читается: `messages` не удаляются,
     ARCHITECTURE §17), вызывает `SummarizationService` и `SummaryService.persistSessionSummary`;
     уже существующие саммари не удаляются. Пустой транскрипт → `IllegalStateException`.
   - `void deleteSummary(String id)` / `String regenerate(String id)` — делегируют
     `SummaryService.deleteSummary` (`04-01`) и `SummaryRegenerationService.regenerate` (`04-02`).
   - Сбой суммаризации → `RuntimeException` наружу (D-FAIL-FAST). В `pending_operations` не
     пишем: механизм появится в Phase 6 (FR-S-08).

4. **UI: `ui/SessionListView`** (`@Component @RequiredArgsConstructor`, lazy `ensureBuilt()` по образцу
   `SummaryView`):
   - `ListView<SessionRef>` с `ListCell`: дата/время, тема (`displayName` или «Без темы»),
     `messageCount`, `endReason`, маркер `processed`;
   - `TableView` или второй `ListView<SummaryRef>` — саммари выбранной сессии;
   - кнопки: «Создать саммари», «Перегенерировать», «Удалить»;
   - все обращения к сервисам — на `chatExecutor`; UI — только `Platform.runLater`
     (ENGINEERING §3.5); ошибки — `chatView.showError(i18n.get(...))`.

5. **Навигация** — вкладка/переключатель в `MainWindow`: «Чат» / «Сессии». Реализация — `TabPane`
   либо `ToggleButton` + `StackPane`; `SessionListView.refresh()` при показе (данные не кешируются).

6. **i18n** — `session.list.title`, `session.list.empty`, `session.list.topic.none`,
   `session.list.create`, `session.list.regenerate`, `session.list.delete`,
   `session.list.error` — в трёх бандлах.

7. **Границы слоёв** — `ui` не импортирует `storage`; `SessionRef`/`SummaryRef` живут в `services`
   (ArchUnit `ui ∤ storage`).

### 3. Критерий завершения

```bash
./gradlew build
# SUCCESS: ArchitectureTest, SessionListServiceTest, ArchiveProcessingServiceTest
```

```bash
grep -rn "storage" src/main/java/kavalex/remembrancer/ui/SessionListView.java
# пусто
```

**Тесты:**
- `SessionListServiceTest`: `recent(limit)` маппит `SessionRow` → `SessionRef`, `topicDisplayName`
  подставляется; отсутствующая тема → `null`; `byTopic` фильтрует.
- `ArchiveProcessingServiceTest`: `summariesOf` возвращает саммари сессии; `createSummary`
  вызывает `SummarizationService` + `persistSessionSummary`; сбой LLM пробрасывается.
- `SessionRepositoryIT`: `findRecent` порядок по `started_at DESC`; `findByTopic` только указанной
  темы; `countAll` соответствует `COUNT(*)`.
- Smoke `@SpringBootTest`: контекст поднимается, `SessionListView` — бин.

**Ручная проверка (dev):** открыть «Сессии» → виден список; выбрать сессию → её саммари;
«Создать саммари» → новое саммари; «Удалить» → исчезло.

### 4. Что НЕ делается

- Пагинация/виртуализация списка: объём локальный, `limit` 200 по умолчанию.
- Поиск по сессиям — `04-05` (`/search` работает по саммари/знаниям/артефактам).
- Редактирование содержимого — Phase 5.
- Миграции БД: индексы `idx_sessions_started`/`idx_sessions_topic` уже есть.
- Удаление сессий и архивов (FR-M-08 говорит только о саммари).

### 5. Примечания

- **`processed`** — признак «сессия разобрана»; экран показывает его, но менять флаг этим шагом
  не требуется (это делает `SessionEndService`).
- **ZIP не читается**: транскрипт берётся только из `messages` (`MessageRepository`), потому что
  `messages` не удаляются при завершении сессии (ARCHITECTURE §17, `SessionEndService`). Метода
  чтения архива в `SessionArchiveService` нет — там только `archive(...)`. Если в будущем появится
  очистка `messages`, читатель ZIP добавляется отдельным шагом.
- **Порядок колонок** в `findBySession` — `ORDER BY created, summary_id` для детерминизма.

## Связанные шаги

- **Предыдущий:** `04-02`.
- **Следующий:** `04-04`.
- **Разблокирует:** `04-06` (пересборка индексов для того, что видно в списке).
