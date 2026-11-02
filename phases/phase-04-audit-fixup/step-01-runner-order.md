# Шаг 04-01: Порядок запуска диагностики векторного индекса

## Мета

| | |
|---|---|
| **Шаг** | 04-01 (audit-fixup) |
| **Фаза** | Phase 4 — Audit Fixup |
| **Сложность** | низкая |
| **Обязательность** | обязательный |
| **Зависит от** | 04-04 (`EmbeddingBackfillRunner`) |
| **Разблокирует** | 04-02 |

## Цель

Гарантировать, что диагностика и бэкфилл векторного индекса выполняются **после** того, как
Flyway применил миграции, и что сбой диагностики не влияет на старт приложения
(`docs/ENGINEERING.md` §3.4).

## Что уже есть

`config/EmbeddingBackfillRunner` — `@Component @Slf4j @RequiredArgsConstructor implements
ApplicationRunner`, единственная зависимость `EmbeddingIndexService`. `run(ApplicationArguments)`
= `try { verifyConsistency(); if (!report.consistent()) { backfill(); verifyConsistency(); } }
catch (RuntimeException e) { log.error("Диагностика векторного индекса саммари не удалась", e); }`.

Миграции накатывает другой раннер — `config/StartupInitializer` (`ApplicationRunner`:
`flywayRunner.migrate(); topicSeedService.seedDefaultsIfEmpty();
processingRepository.clearStaleProcessing(); sessionEndService.recoverCrashedSession();`).

`@Order`/`Ordered` нет ни у одного раннера; `@DependsOn` в проекте используется только трижды
в `llm/ChatClientConfig` (`@DependsOn("promptInitializer")`).

`storage/PoolHealthCheck` уже использует правильный приём — `@EventListener(ApplicationReadyEvent)`.
`RemembrancerApplication.init()` целиком прогоняет Spring-старт (включая раннеры и публикацию
`ApplicationReadyEvent`) до показа окна, поэтому `start(Stage)` уже видит готовый контекст.

## Отвергнутые варианты

- **`@DependsOn("startupInitializer")`** — не работает: `@DependsOn` управляет порядком
  **создания бинов**, а `SpringApplication.callRunners` сортирует уже готовые раннеры через
  `OrderComparator` (в Boot 4.1.1: `callRunners` → `getOrderComparator` → `sorted()`), и только
  потом публикуется `ApplicationReadyEvent`.
- **Перенос в `preFlightExecutor` (асинхронно, индикатор в splash)** — ~70–90 строк правок
  (`SplashScreen` второй этап, `TOTAL_CHECKS` 6→7, ключ `splash.check.maintenance` в трёх бандлах,
  удаление раннера и его теста, новый тест оркестрации). Главная ловушка: `preFlightExecutor`
  однопоточный, а `ApplicationReadyEvent` наступает **до** `start()`, поэтому submit обязан жить в
  splash-последовательности после `MainWindowReadyEvent`. Отложено в Phase 6.
- **Влить в `StartupInitializer`** — блокирует старт раньше всех остальных раннеров и смешивает
  ответственности (инициализация схемы vs диагностика индекса).

## Задачи

1. `config/EmbeddingBackfillRunner`: убрать `implements ApplicationRunner`, `run(ApplicationArguments)`
   и импорты `ApplicationArguments`/`ApplicationRunner`. Добавить
   `@EventListener(ApplicationReadyEvent.class)` на метод `onApplicationReady()` с прежним телом.
2. Javadoc: почему не `ApplicationRunner` (порядок раннеров определяется только
   `@Order`/`Ordered` и порядком регистрации ⇒ мог отработать до Flyway и упасть на отсутствующих
   таблицах), ссылка на `PoolHealthCheck`, фиксация «бэкфилл синхронный, до показа окна;
   асинхронный вариант — Phase 6».
3. `EmbeddingBackfillRunnerTest`: три вызова `runner.run(null)` → `runner.onApplicationReady()`.

## Критерий завершения

- `grep "implements ApplicationRunner" src/main/java/kavalex/remembrancer/config/EmbeddingBackfillRunner.java`
  → пусто.
- `EmbeddingBackfillRunnerTest` — 3 теста, 0 провалов.
- `./gradlew build` зелёный.
