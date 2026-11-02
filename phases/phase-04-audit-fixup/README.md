# Phase 04 — Audit Fixup

**Статус: ЗАВЕРШЕНО (2026-11-02).** `./gradlew build` — SUCCESS, **268 тестов**, 0 провалов,
0 пропущенных; ArchUnit-правила (9 шт. + 2 канарейки) зелёные.

Каталог **вне нумерации фаз** (`phase-NN`), в [`docs/INDEX.md`](../../docs/INDEX.md) как фаза
ralph **не регистрируется** и ralph-loop **не запускает** его автоматически. Шаги выполняются
**вручную**, последовательно, с прогоном `./gradlew build` после каждого шага.

## Зачем

Валидация реализации фазы 04 выявила восемь недочётов; часть из них — ошибки, часть — задел.

1. **Порядок запуска диагностики индекса** (`docs/ENGINEERING.md` §3.4). `EmbeddingBackfillRunner`
   был `ApplicationRunner` без `@Order`, а миграции накатывает другой раннер — `StartupInitializer`.
   Порядок `ApplicationRunner`-ов определяется только `@Order`/`Ordered` и порядком регистрации
   бинов, поэтому бэкфилл мог отработать до Flyway: в `build/test-results/test/…SummarySearchIT.xml`
   ERROR раннера имеет метку `16:47:58.668`, а `FlywayRunner` пишет `Schema version: 2` в
   `16:47:58.671`. На чистом workspace это `SQLITE_ERROR: no such table: summaries`, и бэкфилл
   не выполняется никогда. `@DependsOn` проблему не решает — он управляет порядком создания
   бинов, а `SpringApplication.callRunners` сортирует раннеры уже после.
2. **Кнопки саммари не включались** (`docs/ENGINEERING.md` §3.5). У `SessionListView.summaryList`
   не было `selection`-listener'а: `updateButtons()` вызывался только из `refresh()`,
   `loadSummaries()` и listener'а списка сессий, поэтому после выбора саммари кнопки
   «Перегенерировать»/«Удалить» оставались disabled навсегда.
3. **Нарушен I-27** (`docs/INVARIANTS.md` §4). `ArchiveProcessingService.createSummary` не
   проверял существующие саммари сессии — повторный клик «Создать саммари» давал второй L1-ряд,
   второй эмбеддинг и вторую строку FTS. При этом WF-8 шаг 4 требует «Добавить → новые саммари
   рядом со старыми», то есть запрет по факту наличия тоже неверен: ключ идемпотентности —
   содержимое (`content_hash`).
4. **Незакрытый критерий фазы** (`docs/ROADMAP.md` §7). `TopicTreeView` был `TreeView` без
   обработчика выбора, а критерий фазы 4 требует «клик на теме — список саммари». При этом
   `SummaryRepository.findRecentByTopic` и `SessionRepository.findByTopic` уже существовали без
   вызовов из main.
5. **Мёртвый код** (`docs/ENGINEERING.md` §8). `EmbeddingRepository.indexedEntityIds` (0 вызовов
   в main), `ReindexService.ReindexReport.total()`, ключи i18n `summary.delete.done` /
   `summary.reassign.done`, `SessionListService.byTopic` + `SessionRepository.findByTopic`.
6. **Дублирование констант.** Литерал `"summary"` трижды в `EmbeddingService` против константы
   `SUMMARY_SCOPE` в двух других сервисах; `DateTimeFormatter.ofPattern(...)` создавался на каждый
   вызов в трёх местах UI.

## Что НЕ является дефектом (задел, оставляем)

- Тонкий `ApplicationRunner`/`@EventListener`-делегат в `config/` — логика живёт в сервисе
  (`docs/ENGINEERING.md` §2).
- Эмбеддинг вне транзакции и вне write-lock, запись короткой транзакцией: иначе бэкфилл держал бы
  единственный writer-коннект (D-CONCURRENCY).
- N+1 `findById` в `SearchService.rank()`: до 100 чтений read-pool на один `/search`; в бюджет
  NFR-PF-04 (< 150 мс на 5000 саммари) укладывается.
- `SearchHit.marker()` в сервисном record: чистая функция от `kind`, знание о представлении не
  протекает.
- Второй `JdbcTemplate` и read-pool (D-READ-POOL-JDBCTEMPLATE), подтверждено `Vec0QuerySyntaxIT`.
- WF-8 шаг 4 «Добавить саммари рядом со старыми» — валидный сценарий, сохранён.
- Синхронный бэкфилл на `ApplicationReadyEvent` (асинхронный вариант на `preFlightExecutor` —
  Phase 6).
- `@PostConstruct` для локальной инициализации (workspace, prompts) — `docs/ENGINEERING.md` §3.4.

## Шаги

Шаги строго последовательны. Формат файлов — как в `phases/phase-NN/step-MM-*.md`.

| Шаг | Файл | Содержание |
|---|---|---|
| 01 | [`step-01-runner-order.md`](step-01-runner-order.md) | `EmbeddingBackfillRunner`: `ApplicationRunner` → `@EventListener(ApplicationReadyEvent)`; тест переведён на новую точку входа |
| 02 | [`step-02-session-list-actions.md`](step-02-session-list-actions.md) | `summaryList` selection listener → `updateButtons()`; захват выбранной сессии на FX-потоке; smoke-тест `SessionListView` |
| 03 | [`step-03-create-summary-idempotency.md`](step-03-create-summary-idempotency.md) | Дедуп по `content_hash`: `SummaryRepository.findBySessionAndHash`; уточнение I-27 |
| 04 | [`step-04-topic-click.md`](step-04-topic-click.md) | Клик по теме: `TreeView<TopicNode>`, `findRecentByTopic`, `SummaryService.recentByTopic`, `SummaryView.showTopic`, проводка в `MainWindow` |
| 05 | [`step-05-dead-code-and-constants.md`](step-05-dead-code-and-constants.md) | Мёртвый код удалён; единая `EmbeddingService.SUMMARY_SCOPE`; `ui/UiFormats` |
| 06 | [`step-06-docs-sync.md`](step-06-docs-sync.md) | ROADMAP/README/REQUIREMENTS/INVARIANTS, javadoc `ChatCommandHandler`, `step-05-search.md`, `ralph/DECISIONS.md` |

## Критерий завершения фазы

1. `./gradlew build` зелёный, все тесты проходят; ArchUnit без замечаний.
2. Бэкфилл не может выполниться до миграций (точка входа — `ApplicationReadyEvent`).
3. Кнопки «Перегенерировать»/«Удалить» включаются после выбора саммари (покрыто тестом).
4. Повторная суммаризация того же содержимого не создаёт дубль (покрыто тестом).
5. Клик по теме фильтрует список саммари; пункт «Все темы» снимает фильтр.
6. В `src/main` нет мёртвого кода из списка шага 05; константа scope и форматтеры дат — в одном месте.
7. Документация не противоречит коду (схема `vec_embeddings`, объём `/search`, I-27).

## Что НЕ делается в этой фазе

- Асинхронный бэкфилл на `preFlightExecutor` и индикатор в splash — Phase 6.
- `SearchService.findByIds` (batch вместо N+1) — только если профилирование на 5000 саммари
  покажет выход за NFR-PF-04.
- Перенос `SearchHit`/`marker()` в слой UI — не требуется, решение оставлено.
- Каналы `knowledge`/`artifact` в `/search` — Phase 5.
- Эмбеддинг-роутер тем — [`phases/phase-04-embedding-router/`](../phase-04-embedding-router/README.md).
