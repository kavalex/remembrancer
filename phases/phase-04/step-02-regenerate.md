# 04-02. Перегенерация саммари

## Мета

| Поле | Значение |
|---|---|
| Шаг | `04-02` |
| Фаза | Phase 4 — Управление саммари и векторный поиск |
| Сложность | средняя |
| Обязательность | обязательный |
| Зависит от | `04-01` (`SummaryRepository` расширен, транзакционные операции записи), `02-02` (`SummarizationService`, `SummaryContent`, `persistSessionSummary`) |
| Разблокирует | `04-06` (пересборка индексов), `04-03` (экран обработки архива использует ту же операцию) |

## Цель

Перегенерировать содержимое существующего саммари (FR-M-05, FR-M-06), сохранив историю ревизий
через `superseded_by` вместо физической перезаписи.

## Ссылки

**Требования:** FR-M-05, FR-M-06, FR-S-04, FR-S-07, FR-S-08.
**Решения:** D-FAIL-FAST, D-D1, D-VEC-UNIQUE-LOGICAL-KEY, D-CONCURRENCY.
**Инварианты:** I-6 (`revision >= 1`), I-13, I-16, I-18.
**Разделы:** `ARCHITECTURE §6`, `§19.10`; `ENGINEERING §1`, `§3`, `§4`; `WORKFLOWS §WF-8`; `DATA_MODEL §3.3`.

---

## Содержание

### 1. Что уже есть

- `services/SummarizationService.summarize(...)` — LLM-вызов с
  `.call().entity(SummaryContent.class)` (структурированный вывод, FR-S-07), ограничение
  `transcriptMaxChars` из `RemembrancerProperties`.
- `services/SummaryService.persistSessionSummary(sessionId, SummaryContent)` — вставка новой строки
  с `revision=1`, `status='on_clarification'`, `topic_id=NULL`, индексация эмбеддинга в той же
  транзакции.
- `storage/SummaryRepository` **не имеет** метода обновления содержимого; колонки
  `superseded_by`, `supersedes`, `revision` в схеме есть, но кодом не используются.
- Транскрипт читается **только** из `messages` (`MessageRepository`). Архив (`sessions.archive_path`)
  для чтения не используется: `messages` не удаляются (ARCHITECTURE §17, `SessionEndService`),
  а метода чтения ZIP в `SessionArchiveService` нет — там только `archive(...)`.
- `services/SummarySnippets`, `SummaryRef`/`SummaryDetail` — для отображения.

### 2. Задачи

1. **Расширить `SummaryRepository`**:
   ```java
   void markSuperseded(String oldSummaryId, String newSummaryId);
   ```
   `UPDATE summaries SET superseded_by = ? WHERE summary_id = ?` — проставляет ссылку на новую
   ревизию (I-6 не затрагивается: сама `revision` не меняется).

2. **`services/SummaryRegenerationService`** (`@Service @Slf4j @RequiredArgsConstructor`):
   - зависимости: `SummaryRepository`, `SummaryService`, `SummarizationService`,
     `MessageRepository` (индексацию эмбеддинга делает `SummaryService.persistRevision`, поэтому
     `EmbeddingRepository` сервису не нужен);
   - `String regenerate(String summaryId)`:
     1. `summaryRepository.findById(summaryId)` → нет записи → `EmptyResultDataAccessException`;
     2. `summary.sessionId() == null` (L3) → `IllegalArgumentException` (перегенерация L3 — Phase 8,
        FR-R-10);
     3. читает транскрипт через `MessageRepository.findBySessionId(sessionId)`; пусто →
        `IllegalStateException` (внешний архив не читается — см. §1);
     4. `summarizationService.summarize(transcript)` → `SummaryContent`;
     5. одна транзакция записи — `concurrencyGuard.withWriteLock(() ->
        transactionTemplate.execute(status -> { ... }))`, внутри неё:
        - `String newId = summaryService.persistRevision(oldRow, content)` — вставка новой ревизии
          **в текущей транзакции** (метод не открывает свою; `persistSessionSummary` здесь не
          используется, чтобы не вкладывать транзакции);
        - `summaryRepository.markSuperseded(oldId, newId)` — в той же транзакции, чтобы «старая
          помечена» и «новая создана» не разъехались;
     6. возвращает `newSummaryId`.
   - **По умолчанию** старый вариант **не удаляется**: `superseded_by` указывает на новую
     ревизию (FR-M-05, «по умолчанию `superseded_by`»). Опция физического удаления — не в этом шаге.
   - Сбой LLM → `RuntimeException` наружу (D-FAIL-FAST). В `pending_operations` **не пишем**:
     очередь отложенных операций появится в Phase 6 (FR-S-08). Старое саммари остаётся валидным
     (fail-fast без потери данных).

3. **`SummaryService.persistRevision(SummaryRow old, SummaryContent content)`** — вставка новой
   строки с `revision = old.revision() + 1`, `level`/`status`/`topicId`/`tags` — от `old`,
   `content_hash` — SHA-256 нового Markdown, `supersedes` — JSON-массив с `old.summaryId()`;
   индексация эмбеддинга в той же транзакции (I-16). Метод помечен
   `@Transactional(propagation = Propagation.MANDATORY)` — транзакцию открывает вызывающий
   (`SummaryRegenerationService`), как у `EmbeddingService.indexSummary`. Старая строка не меняется, кроме
   `superseded_by` (шаг 2).

4. **UI (`ui/SummaryView`)** — кнопка «Перегенерировать» рядом с «Удалить»/«Перепривязать»:
   `Alert` с предупреждением о затратах LLM → `executor.execute(...)` → `Platform.runLater`
   (обновить список, показать новую ревизию, снять выделение со старой). Прогресс — через
   `StatusBar` (busy), ошибки — `chatView.showError(i18n.get("summary.regenerate.error"))`.

5. **i18n** — `summary.regenerate`, `summary.regenerate.confirm`, `summary.regenerate.error`
   в трёх бандлах.

6. **Пустой транскрипт** → `IllegalStateException` (перегенерация невозможна), UI показывает
   понятное сообщение. Запись в `pending_operations` не выполняется — механизма ещё нет (Phase 6).

### 3. Критерий завершения

```bash
./gradlew build
# SUCCESS
```

```bash
grep -rn "superseded_by\|supersededBy" src/main/java/kavalex/remembrancer/ | grep -v SummaryRow
# присвоение только в SummaryRepository.markSuperseded / SummaryService.persistRevision
```

**Тесты:**
- `SummaryServiceTest`: `persistRevision` даёт `revision = old + 1`, `supersedes` содержит старый id,
  `topic_id` унаследован, `content_hash` пересчитан, эмбеддинг записан
  (`verify(embeddingService).indexSummary(newId, markdown)`); вызов вне транзакции →
  `IllegalTransactionStateException` (метод помечен `@Transactional(MANDATORY)`).
- `SummaryRegenerationServiceTest` (mock `SummarizationService`): успешная перегенерация →
  `markSuperseded(old, new)` вызван; LLM бросил → проброс, `superseded_by` не проставлен;
  неизвестный id → `EmptyResultDataAccessException`; L3 (`sessionId == null`) → `IllegalArgumentException`.
- `SummaryServiceIT`: после перегенерации в `summaries` 2 строки, у старой `superseded_by = new`,
  в `vec_embeddings` 2 записи (по одной на ревизию, I-13), FTS5 содержит обе (I-18).

**Ручная проверка (dev):** «Перегенерировать» → в списке новая ревизия, старая помечена как
устаревшая; `/search` находит обе.

### 4. Что НЕ делается

- Физическое удаление старой ревизии по флагу — не в этом шаге.
- Перегенерация L3 — Phase 8 (FR-R-10).
- Перегенерация «пачкой» для экрана обработки архива — `04-03` переиспользует сервис.
- Правка содержимого вручную — Phase 5 (редактор, `05-09`).
- Изменение схемы БД.

### 5. Примечания

- **Вложенные транзакции запрещены**: `persistSessionSummary` сам открывает транзакцию через
  `transactionTemplate.execute(...)` — вызывать его из внешней транзакции нельзя. Поэтому
  перегенерация использует выделенный `persistRevision` с `@Transactional(MANDATORY)`: одна
  транзакция на «вставить ревизию + пометить старую», откат возвращает оба состояния.
- **`superseded_by` — не «удаление»**: I-16 требует эмбеддинг для каждой L1/L2-строки, поэтому обе
  ревизии остаются в `vec_embeddings`; дедупликация — на уровне выдачи `/search` (`04-05`).

## Связанные шаги

- **Предыдущий:** `04-01`.
- **Следующий:** `04-03`.
- **Разблокирует:** `04-06`, экран обработки архива.
