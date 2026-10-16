# 02-05. Просмотр саммари в UI (чтение из SQLite)

## Мета

| Поле | Значение |
|---|---|
| Шаг | `02-05` |
| Фаза | Phase 2 — Суммаризация |
| Сложность | высокая |
| Обязательность | обязательный |
| Зависит от | `02-02` (`SummaryRow`, `SummaryRepository`, `SummaryService`), `02-04` (`SummarySnippets`, `MainWindow`), `01-01`/`01-05` (`ChatView`, `I18n`) |
| Разблокирует | `02-06` (переиспользует DTO `SummaryRef`/`SummaryDetail`) |

## Цель

Дать пользователю read-only просмотр сохранённых L1-саммари: плоский список (created DESC) и показ содержимого по клику (FR-M-02, FR-M-03). Дерево тем — Phase 3.

**Границы слоёв** (`ENGINEERING §1`, `ArchitectureTest`):
- `ui` не использует `storage.SummaryRow` — вводим DTO `SummaryRef`/`SummaryDetail` в `services`; маппинг `SummaryRow → DTO` внутри `SummaryService`.
- `services` не форматирует UI-строки: сниппет вычисляет `SummarySnippets.snippet(...)` (из `02-04`), не `I18n`.

**Финальные сигнатуры Phase 2:**
- `record SummaryRef(String summaryId, Instant created, String snippet)`;
- `record SummaryDetail(String summaryId, Instant created, String level, String status, int revision, String content)`;
- `SummaryRepository`: `Optional<SummaryRow> findById(String)`, `List<SummaryRow> findBySessionId(String)`, `List<SummaryRow> findRecent(int limit)`;
- `SummaryService`: `List<SummaryRef> recentSummaries(int limit)`, `Optional<SummaryDetail> findDetail(String summaryId)`.

Сигнатура `insert(SummaryRow)` из `02-02` не меняется.

## Ссылки

**Требования:** FR-M-02, FR-M-03, FR-M-08, NFR-U-01, FR-I18N-01.
**Решения:** D-ALL-IN-SQLITE, D-FAIL-FAST.
**Инварианты:** I-15, I-6.
**Разделы:** `ENGINEERING §1`, `§2`, `§4`; `ARCHITECTURE §11`, `§6.1`; `DATA_MODEL §3.3`.

---

## Содержание

### 1. Что уже есть

- `summaries` (16 колонок), `summaries_fts` синхронизирован триггерами.
- `02-02`: `storage/SummaryRow` (16 полей), `storage/SummaryRepository` (только `insert`), `storage/JdbcSummaryRepository`; `services/SummaryService.persistSessionSummary(String, SummaryContent)`.
- `02-04`: `services/SummarySnippets.snippet(String) → String`.
- `01-01`/`01-05`: `ui/ChatView`, `ui/MainWindow` (`BorderPane`: `chatView` — центр, `StatusBar` — bottom), `I18n`.
- `lombok.config`: `copyableAnnotations += ...Qualifier`, `...Value`.
- Read-методы `SummaryRepository` и `SummaryView` — отсутствуют.

### 2. Задачи

1. **DTO** (`services/SummaryRef.java`, `services/SummaryDetail.java`) — `record`:
   ```java
   public record SummaryRef(String summaryId, Instant created, String snippet) { }
   public record SummaryDetail(String summaryId, Instant created, String level,
                               String status, int revision, String content) { }
   ```
   Только `String`/`Instant`/`int`; `snippet` — производное значение, в БД не хранится.

2. **Расширить `SummaryRepository`** (тот же `JdbcSummaryRepository` из `02-02`, не пересоздавать):
   ```java
   Optional<SummaryRow> findById(String summaryId);
   List<SummaryRow> findBySessionId(String sessionId);
   List<SummaryRow> findRecent(int limit);
   ```
   - единый `RowMapper<SummaryRow>` (все 16 колонок; `created` — ISO-8601 → `Instant.parse`);
   - `findRecent`: `WHERE level='L1' ORDER BY created DESC, summary_id LIMIT ?`;
   - `findById`/`findBySessionId` — без фильтра по `level`.

3. **Расширить `SummaryService`** (тот же класс из `02-02`; конструктор не меняется — новых зависимостей нет):
   ```java
   public List<SummaryRef> recentSummaries(int limit);
   public Optional<SummaryDetail> findDetail(String summaryId);

   static SummaryRef toRef(SummaryRow row);
   static SummaryDetail toDetail(SummaryRow row);
   ```
   - `toRef` → `new SummaryRef(row.summaryId(), row.created(), SummarySnippets.snippet(row.content()))`;
   - `toDetail` → `new SummaryDetail(row.summaryId(), row.created(), row.level(), row.status(), row.revision(), row.content())`;
   - `SummaryRow` наружу **не отдаётся**;
   - логи INFO — `count`/`summary_id`; `content`/`snippet` не логировать;
   - `persistSessionSummary`, `renderMarkdown`, `sha256Hex` — не трогать.

4. **`SummaryView`** (`ui/SummaryView.java`, `@Component`, ленивое построение контролов как в `ChatView`):
   - `ListView<SummaryRef>` со строками `created` (форматированный) + `snippet`; `RECENT_LIMIT = 50`;
   - клик по элементу → `summaryService.findDetail(id)` → показать `content` в read-only `TextArea`;
   - в полях/параметрах — только DTO из `services`; `storage` не импортируется;
   - `refresh()` — перечитать список;
   - строки через `I18n`; форматирование даты — `DateTimeFormatter` с локалью;
   - `@RequiredArgsConstructor` (`I18n` + `SummaryService` — `final`-поля).

5. **`MainWindow`** — добавить `SummaryView` в конструктор; `root.setLeft(summaryView.getRoot())` (~300 px); при `onMainWindowReady` вызвать `summaryView.refresh()`.

6. **i18n** — во все три файла (`messages.properties`, `messages_ru.properties`, `messages_en.properties`):
   ```properties
   summary.panel.title=Саммари
   summary.list.empty=Саммари пока нет.
   summary.refresh=Обновить
   summary.detail.title=Саммари от {0}
   ```

### 3. Критерий завершения

```bash
./gradlew build
# SUCCESS: ArchitectureTest (ui ∤ storage, core ∤ storage), SummaryReadIT
```

```bash
grep -rn "storage" src/main/java/kavalex/remembrancer/ui/SummaryView.java
# пусто

grep -n "public String persistSessionSummary" src/main/java/kavalex/remembrancer/services/SummaryService.java
# (String sessionId, SummaryContent content) — не изменился

grep -rn "SummarySnippets.snippet" src/main/java/kavalex/remembrancer/services/SummaryService.java
# вызов в toRef(...)
```

**Ручная проверка (dev):** завершить непустую сессию → панель «Саммари» показывает новое саммари; клик — `content` (Markdown) из БД. После `DELETE FROM summaries` список пуст, показан `summary.list.empty`.

**Тест `SummaryReadIT`** (`@SpringBootTest`): вставить 2–3 `SummaryRow` с разными `created`, `level='L1'`; проверить порядок DESC, уважение `limit`, `level != 'L1'` не попадает; `findDetail` для существующего/отсутствующего id.

### 4. Что НЕ делается

- Дерево тем, группировка по темам, иерархия L3→L2→L1 — Phase 3/8.
- Кнопки «Удалить»/«Перепривязать»/«В редактор», перегенерация, экран сессий, `/search`, `/reindex` — Phase 4/5.
- `MarkdownEditorDialog`/`EditService` — Phase 5.
- `@Tool listSummaries`/`readSummary` — `02-06`.
- `I18n` в `services`; `storage`-типы в `ui`; изменение `persistSessionSummary` и сигнатуры `insert(SummaryRow)`.

### 5. Примечания

- **JavaFX + Spring:** контролы — только в `getRoot()` (лениво), не в конструкторе.
- **`findRecent` LIMIT 50** — не грузить всю таблицу; пагинация/FTS — Phase 4.
- **`Instant` (UTC)** в DTO; форматирование даты — в UI (`DateTimeFormatter` с локалью).
- **L2/L3** отсутствуют в Phase 2; фильтр `level='L1'` корректен.

---

## Связанные шаги

- **Предыдущий:** `02-04-greeting.md` — вводит `SummarySnippets` (переиспользуется в `SummaryService.toRef`).
- **Следующий:** `02-06-retrieval-summaries.md` — `@Tool listSummaries`/`readSummary` через маркер `DialogToolProvider`.