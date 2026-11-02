# 04-06. `/reindex` — пересборка агрегатов UI, FTS5 и `vec_embeddings`

## Мета

| Поле | Значение |
|---|---|
| Шаг | `04-06` |
| Фаза | Phase 4 — Управление саммари и векторный поиск |
| Сложность | низкая |
| Обязательность | обязательный |
| Зависит от | `04-04` (бэкфилл/счётчики), `04-05` (`/search`), `04-01` (операции с саммари) |
| Разблокирует | Phase 12 (миграции/переиндексация при смене модели), Phase 5 |

## Цель

Дать пользователю команду восстановления согласованности индексов: пересобрать FTS5, дозаполнить
`vec_embeddings` и обновить агрегаты UI (FR-IDX-02, FR-M-05).

## Ссылки

**Требования:** FR-IDX-02, FR-IDX-05, FR-SR-05.
**Решения:** D-VEC-UNIQUE-LOGICAL-KEY, D-EMBEDDINGS-LOCAL-ONLY, D-VEC0-ALTER-DESTRUCTIVE, D-CONCURRENCY, D-FAIL-FAST.
**Инварианты:** I-13, I-14, I-16, I-18.
**Разделы:** `ARCHITECTURE §6`, `§19.10`; `ENGINEERING §1`, `§3.4`, `§3.6`; `WORKFLOWS §WF-9`; `DATA_MODEL §3.4`, `§3.18`.

---

## Содержание

### 1. Что уже есть

- Триггеры `summaries_ai`/`summaries_ad`/`summaries_au` держат `summaries_fts` в синхроне (I-18) —
  штатная работа не требует пересборки.
- `EmbeddingBackfillRunner` (`04-04`, в `config/`) — тонкий делегат: при старте вызывает
  `EmbeddingIndexService`, идемпотентен, останавливается при сбое LLM.
- `EmbeddingIndexService` (`04-04`, в `services/`) — `backfill()` (число добавленных эмбеддингов),
  `verifyConsistency()` (счётчики берутся из портов `EmbeddingRepository.countByScope` и
  `SummaryRepository.countByLevels`; SQL в сервис не протекает).
- `ChatCommandHandler` — распознаёт `/end`, `/topic`, `/topics`, `/new`, `/search`; неизвестная
  команда → `showError(command.unknown)`.
- `ui/SummaryView.refresh()`, `ui/TopicTreeView.refresh()` — перечитывают данные.

### 2. Задачи

1. **`services/ReindexService`** (`@Service @Slf4j @RequiredArgsConstructor`):
   ```java
   public record ReindexReport(int ftsRebuilt, int embeddingsBackfilled) { }
   ```
   - `ReindexReport reindex()`:
     1. **FTS5**: порт `SummaryRepository.rebuildSearchIndex()` (`INSERT INTO
        summaries_fts(summaries_fts) VALUES('rebuild')` + `SELECT COUNT(*) FROM summaries`) —
        SQL остаётся в `storage`, сервис не знает про FTS. Выполняется на writer-pool в
        транзакции (`transactionTemplate.execute`), под `concurrencyGuard.withWriteLock`
        (D-CONCURRENCY). `ftsRebuilt` — число строк `summaries` после пересборки.
     2. **Эмбеддинги**: `embeddingIndexService.backfill()` — тот же код, что у раннера
        (`config/EmbeddingBackfillRunner` только делегирует, логики в `config/` нет), получить
        число дозаполненных записей.
     3. **Агрегаты UI**: счётчики пересчитываются на чтении (`countAll`/`countByLevels`), поэтому
        отдельного хранилища нет — экраны обновляются обычным `refresh()`.
   - Итог — `log.info("Переиндексация: FTS={}, эмбеддингов добавлено {}")`.
   - Идемпотентен: повторный вызов дозаполняет 0.
   - Сбой любой стадии → `RuntimeException` наружу; отката «наполовину» не делаем, повторный запуск
     безопасен (D-FAIL-FAST + идемпотентность).

2. **`ChatCommandHandler`** — команда `/reindex`:
   - подтверждение не требуется (операция безопасна и идемпотентна);
   - выполняется на `chatExecutor` (не на FX-потоке), результат — `Platform.runLater`:
     `showInfo(i18n.get("reindex.done", fts, embeddings))` через `MessageFormat`;
   - ошибка → `showError(i18n.get("reindex.error", message))`, полный стек — `log.error`;
   - во время выполнения — `chatView.setBusy(true)`, снимается в `Platform.runLater`.

3. **i18n** — `reindex.done` (`Переиндексация завершена: FTS={0}, эмбеддингов добавлено {1}.`),
   `reindex.error` — в трёх бандлах.

4. **Проверка после завершения** — `EmbeddingIndexService.verifyConsistency()`; расхождение →
   WARN, но `/reindex` уже завершён успешно (повторный запуск допустим).

### 3. Критерий завершения

```bash
./gradlew build
# SUCCESS: ReindexServiceIT, ChatCommandHandlerTest (расширен)
```

```bash
grep -rn "summaries_fts" src/main/java/kavalex/remembrancer/
# только JdbcSummaryRepository ('rebuild' + MATCH-поиск), в services/ — ничего
```

**Тесты:**
- `ReindexServiceIT` (реальный SQLite + заглушка `EmbeddingModel`):
  - удалить строку из `summaries_fts` напрямую → `reindex()` восстанавливает (I-18), `ftsRebuilt`
    равен числу саммари;
  - удалить строку из `vec_embeddings` → `reindex()` дозаполняет, `embeddingsBackfilled = 1`;
  - повторный `reindex()` → `embeddingsBackfilled = 0` (идемпотентность);
  - сбой `EmbeddingModel` → `RuntimeException`, FTS уже пересобран (порядок фиксирован).
- `ChatCommandHandlerTest`: `/reindex` вызывает сервис на executor и показывает `reindex.done`;
  ошибка сервиса → `showError(reindex.error)`, `command.unknown` не показывается.

**Ручная проверка (dev):** `/reindex` → сообщение с числами; `/search` после этого находит всё,
что находил раньше.

### 4. Что НЕ делается

- Переиндексация знаний/артефактов — Phase 5.
- Пересоздание таблицы `vec_embeddings` при смене размерности/модели — Phase 12
  (D-VEC0-ALTER-DESTRUCTIVE: только `DROP`/`CREATE` + полный re-embed).
- Фоновая периодическая переиндексация (кеша/шедулера нет).
- Прогресс-бар по записям: объём локальный, индикатор busy достаточен.
- Автоматическое исправление ссылок `superseded_by`/`supersedes` — не требуется схемой.

### 5. Примечания

- **`'rebuild'`** — единственный поддерживаемый способ пересборки FTS5 для external-content таблиц;
  ручной `INSERT` несовместим с режимом внешнего контента (I-18).
- **Почему переиспользуем бэкфилл, а не «всё заново»**: пересчёт существующих эмбеддингов стоит
  LLM-вызовов и не нужен, пока модель не сменилась; смена модели — отдельный сценарий (Phase 12).
- **`maxPoolSize=1`**: переиндексация держит writer-лок; UI может подвиснуть на записи — поэтому
  выполнение на `chatExecutor` и busy-индикатор (D-CONCURRENCY).

## Связанные шаги

- **Предыдущий:** `04-05`.
- **Следующий:** Phase 5 (артефакты, знания, редактор).
- **Разблокирует:** Phase 12 (миграции и полный re-embed при смене модели).
