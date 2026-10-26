# Шаг FX-07: Транзакция и конкурентность в `TopicUiService`

> Фаза **phase-03-audit-fixup**, шаг `07`. Ручной запуск.

## Мета

| Поле | Значение |
|---|---|
| Шаг | `FX-07` |
| Фаза | Phase 03 — Audit Fixup |
| Сложность | низкая |
| Обязательность | обязательный |
| Зависит от | `FX-02` (`TopicRouter` в `services`), `FX-06` (Lombok/ресурсы) |
| Разблокирует | — |

## Цель

Привести `TopicUiService.createAndAssign` к `D-CONCURRENCY`: любая запись — под `ConcurrencyGuard.withWriteLock` и в транзакции. Сейчас INSERT темы и UPDATE сессии выполняются раздельно и вне writer-lock, что нарушает принцип «single writer» и может дать частичное состояние (тема создана, сессия не привязана).

## Что уже сделано (честное состояние)

`services/TopicUiService.java` (40 строк): `@Service @RequiredArgsConstructor`, поля `TopicRepository`, `SessionRepository`.
- `activeTopics()`, `findById(...)` — чтения, ок;
- `assignTopic(sessionId, topicId)` → `sessionRepository.assignTopic(...)` — одна запись, без guard/транзакции;
- `createAndAssign(name, sessionId)` — **две** записи подряд без транзакции и без writer-lock:
  ```java
  String topicId = TopicIds.kebab(name);
  topicRepository.insert(new TopicRow(topicId, name.trim(), "", Instant.now(), TopicRow.STATUS_ACTIVE));
  sessionRepository.assignTopic(sessionId, topicId);
  ```
  Проблемы: (а) нет `@Transactional` — сбой второго шага оставляет «сироту»-тему; (б) нет `ConcurrencyGuard.withWriteLock`; (в) сырой `new TopicRow(...)` вместо фабрики `TopicRow.active(topicId, displayName, description)`; (г) `description = ""` вместо `null` (в схеме колонка nullable).

**Образец правильного шаблона уже есть:** `services/TopicSeedService.seedDefaultsIfEmpty()` — `concurrencyGuard.withWriteLock(() -> transactionTemplate.execute(status -> { ... }))`, комментарий ссылается на `D-CONCURRENCY`. См. также `SummaryService`, `SessionEndService` (упомянуты в javadoc `TopicSeedService`).

## Задачи

1. **Инжектировать** в `TopicUiService` `ConcurrencyGuard concurrencyGuard` и `TransactionTemplate transactionTemplate` (как в `TopicSeedService`).
2. **Обернуть `createAndAssign`** в writer-lock + транзакцию:
   ```java
   concurrencyGuard.withWriteLock(() -> transactionTemplate.execute(status -> {
       topicRepository.insert(TopicRow.active(topicId, name.trim(), null));
       sessionRepository.assignTopic(sessionId, topicId);
       return null;
   }));
   ```
   - использовать `TopicRow.active(...)` вместо сырого конструктора;
   - `description = null` (а не `""`), т.к. `topicRepository.findActive()`/маппер уже корректно обрабатывают SQL NULL;
   - вернуть `topicId` наружу (метод сейчас `void`): смена сигнатуры на `public String createAndAssign(String name, String sessionId)` — удобно вызывающему (`ChatController`) для установки заголовка без повторного `findById`; при смене сигнатуры обновить вызывающих и тесты.
3. **Рассмотреть `@Transactional` vs `TransactionTemplate`.** В проекте исторически используется `TransactionTemplate` внутри `ConcurrencyGuard.withWriteLock` (не аннотация) — следовать этому образцу, чтобы не смешивать два механизма и не создавать proxy-порядок «lock inside transaction» (важно: lock должен охватывать транзакцию, а не наоборот). Если всё же `@Transactional`, порядок аспектов надо осознанно зафиксировать и записать в `ralph/DECISIONS.md`.
4. **`assignTopic(sessionId, topicId)`** — одиночный UPDATE: под `D-CONCURRENCY` строго говоря тоже требует writer-lock. Проверить, как это делает `SessionEndService`/`RawPersistService` для одиночных записей; привести к тому же шаблону (вероятно — `withWriteLock` без явной транзакции для одного стейтмента, т.к. один UPDATE атомарен).
5. **Тесты** (`services/TopicUiServiceTest`, новый): mock `TopicRepository`/`SessionRepository`/`ConcurrencyGuard`/`TransactionTemplate`; проверить: `createAndAssign` вызывает `insert` с `TopicRow.active(...)` (description `null`), затем `assignTopic`; при исключении во втором вызове транзакция помечается rollback (при использовании `TransactionTemplate` — через `status.setRollbackOnly()` либо через реальный `TransactionTemplate` в IT); возвращает вычисленный `topicId`.
   - Опционально IT с реальным `TopicRepositoryIT`-контекстом — проверить атомарность (тема не остаётся при падении привязки). Интеграционный тест ближе к инварианту, чем unit с моками.

## Ссылки

- `docs/DECISIONS.md` → `D-CONCURRENCY` (все записи через `ConcurrencyGuard`; writer-pool max=1; WAL).
- `ENGINEERING.md §3` (транзакции), `§6` (тесты), `§8` (антипаттерны).
- Образец: `services/TopicSeedService` (writer-lock + `TransactionTemplate`).
- `storage/TopicRow` (`active(...)` фабрика), `storage/TopicRepository`.
- Спека `phases/phase-03/step-04-topic-model.md` (транзакции seeding), `step-07-topic-ui.md` («Создать новую»).

## Критерий завершения

1. `./gradlew build` зелёный.
2. `createAndAssign` выполняется под `ConcurrencyGuard.withWriteLock` **и** в транзакции; при падении привязки тема не остаётся в БД (проверено тестом/IT).
3. Используется `TopicRow.active(...)`; `description = null`.
4. Одиночные записи (`assignTopic`) выполнены в том же шаблоне, что и в остальных сервисах проекта.
5. Есть тест(ы) на атомарность и на вычисление `topicId`.

## Что НЕ делается

- Изменение схемы `topics`/`sessions` (миграции) — не требуется.
- Добавление колонок/индексов.
- Изменение логики `TopicIds.kebab` (юнит-покрыта `TopicIdsTest`).
- Переноси/разделения `ChatController` — `FX-10`.

## Выполнено (журнал)

- `services/TopicUiService.java` переписан: `@Slf4j @Service @RequiredArgsConstructor`, добавлены поля
  `ConcurrencyGuard` + `TransactionTemplate`; javadoc описывает D-CONCURRENCY и шаблон из `TopicSeedService`.
- `createAndAssign` → `public String createAndAssign(String name, String sessionId)`:
  `concurrencyGuard.withWriteLock(() -> transactionTemplate.execute(status -> { insert(TopicRow.active(topicId, name.trim(), null)); assignTopic(sessionId, topicId); return null; }))`,
  возвращает `topicId`; `log.info` о создании/привязке. Используется фабрика `TopicRow.active(...)`,
  `description = null` (вместо `""`).
- `assignTopic(sessionId, topicId)` обёрнут в `concurrencyGuard.withWriteLock(...)` (одиночный UPDATE,
  как и остальные одиночные записи проекта).
- `ChatController` менять не потребовалось: заголовок ставится по пользовательскому `name.trim()`,
  возвращаемое `topicId` доступно вызывающему и покрывается тестом.
- Новый `services/TopicUiServiceTest` (5 тестов): insert активной темы + assign; `description == null`;
  вычисление `topicId` (`"Оплата счетов"` → `oplata-schetov`); прогон под writer-lock (Supplier для
  `createAndAssign`, Runnable для `assignTopic`); fail-fast при падении `assignTopic`; чтения не берут лок.
  Важно: `createAndAssign` использует перегрузку `withWriteLock(Supplier)`, а `assignTopic()` —
  `withWriteLock(Runnable)` — в тесте стабы разделены.
- Верификация: `./gradlew build` BUILD SUCCESSFUL; **tests=205 failures=0 errors=0 skipped=9**.
