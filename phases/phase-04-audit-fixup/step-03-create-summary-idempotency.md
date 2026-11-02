# Шаг 04-03: Идемпотентность создания саммари (I-27)

## Мета

| | |
|---|---|
| **Шаг** | 04-03 (audit-fixup) |
| **Фаза** | Phase 4 — Audit Fixup |
| **Сложность** | средняя |
| **Обязательность** | обязательный |
| **Зависит от** | 04-03 (`ArchiveProcessingService`) |
| **Разблокирует** | 04-04 |

## Цель

Привести `createSummary` в соответствие с I-27 с учётом WF-8 шага 4: повторная суммаризация
**того же содержимого** не создаёт дубль, а изменённое содержимое добавляет новое саммари рядом
со старым.

## Конфликт спецификаций (разрешён здесь)

- `docs/INVARIANTS.md` I-27: «повторный запуск WF-8 … не создаёт дубликатов», «проверка наличия
  саммари по `session_id` перед суммаризацией».
- `docs/WORKFLOWS.md` WF-8 шаг 4: «**Добавить → новые саммари рядом со старыми**».
- `docs/DECISIONS.md` D-E11: «саммари есть → пропустить суммаризацию».

Проверка «есть ли хоть одно саммари у сессии» нарушила бы WF-8 шаг 4 и отняла бы у пользователя
возможность получить новую версию. Поэтому ключ идемпотентности — **содержимое**: `content_hash`.
Формулировка I-27 уточнена в шаге 06.

`SummaryService.persistSessionSummary` уже считает `sha256Hex(renderMarkdown(content))` — тот же
хеш переиспользуется, второго источника истины нет.

## Задачи

1. `storage/SummaryRepository`: `Optional<SummaryRow> findBySessionAndHash(String sessionId, String contentHash)`
   с javadoc (ключ идемпотентности I-27/D-E11; `superseded_by IS NULL` обязателен — вернуть
   устаревшую ревизию значило бы сослаться на заменённую).
2. `storage/JdbcSummaryRepository`: реализация на `readJdbcTemplate`:
   `SELECT_PREFIX + " WHERE session_id = ? AND content_hash = ? AND superseded_by IS NULL
   ORDER BY created DESC, summary_id LIMIT 1"`.
3. `services/ArchiveProcessingService.createSummary`: после `summarize` вычислить
   `String hash = SummaryService.sha256Hex(SummaryService.renderMarkdown(content));`
   (оба метода — package-private static в `SummaryService`, доступны из того же пакета), затем
   `summaryRepository.findBySessionAndHash(sessionId, hash)`; если найдено — `log.info` и вернуть
   существующий `summary_id` без вставки; иначе — прежний `summaryService.persistSessionSummary`.
4. Тесты (`ArchiveProcessingServiceTest`): `createSummary_sameContent_isIdempotent` (стаб
   `findBySessionAndHash(sessionId, hash)` → `Optional.of(row("sum-existing"))`; `verify(summaryService,
   never()).persistSessionSummary(...)`) и `createSummary_differentContent_createsNewSummary`.

## Критерий завершения

- `grep "findBySessionAndHash" src/main/java` → объявление в порте, реализация в JDBC-репозитории,
  вызов в `ArchiveProcessingService`.
- `ArchiveProcessingServiceTest` — 9 тестов, 0 провалов.
- `./gradlew build` зелёный.
