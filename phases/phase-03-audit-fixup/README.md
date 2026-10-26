# Phase 03 — Audit Fixup

**Статус: ЗАВЕРШЕНО (2026-10-26).** Все шаги `01`–`12` выполнены. Итог: `./gradlew build` — SUCCESS, **219 тестов**, 0 провалов (9 пропущены — интеграционные тесты на реальной `model.onnx`). `ChatController` — 154 строки. ArchUnit подтверждает отсутствие рёбер `ui→decision` и `core→storage`.

Каталог **вне нумерации фаз** (`phase-NN`), в [`docs/INDEX.md`](../../docs/INDEX.md) как фаза ralph **не регистрируется** и ralph-loop **не запускает** его автоматически. Шаги выполняются **вручную**, последовательно, с прогоном `./gradlew build` после каждого шага.

## Зачем

Фаза 03 реализована и проходит тесты, однако аудит выявил нарушения инженерных стандартов проекта ([`docs/ENGINEERING.md`](../../docs/ENGINEERING.md)), которые нельзя отнести к «задел на будущее»:

1. **Слои (ENGINEERING §1).** `core/TopicRouter` импортирует `storage` (`TopicRepository`, `TopicRow`) — у `core` нет зависимости на `storage`. Это единственное нарушение в проекте, и оно тянет за собой каскад: перенос `TopicRouter` в `services` открывает, что `services` не видит `core` → перенос `DecisionService` в `decision` → `ui` не видит `decision` → нужен фасад в `services`.
2. **Spring Boot идиомы (§3.3, §8).** Настройки модели (`qwen2.5:14b-instruct`, базовый URL) читаются через 4 × `@Value` и продублированы в `application.yml`/i18n; пороги greeting-router продублированы (класс + yml) — «дубль дефолта».
3. **Жизненный цикл (§3.4, §3.5).** Нет ни одного `@PreDestroy`; пул `sessionTimeoutScheduler` создан напрямую через `Executors.newSingleThreadScheduledExecutor`, тогда как мандат требует закрытия каждого собственного ресурса.
4. **Lombok (§4).** Часть Spring-бинов (`TopicTreeView`, `ChatView`, `MainWindow`, `StatusBar`) имеет ручные конструкторы вместо `@RequiredArgsConstructor`.
5. **Транзакции и конкурентность (D-CONCURRENCY).** `TopicUiService.createAndAssign` выполняет INSERT + UPDATE без `@Transactional` и без `ConcurrencyGuard.withWriteLock`.
6. **Мёртвый код.** UI-кластер выбора темы из 03-05 (`onTopicSelectionRequest`, `offerTopicSelection`, `topicSelectionAction`, `setTopic`) вытеснен реализацией 03-07 (`showTopicChoice`/`setTopicHeader`), но остался в коде и вызывается из `ChatController` параллельно второй ветке.
7. **Качество.** `ChatController` — «god object» (578 строк, 14 зависимостей); пустые `catch (Exception ignored)`; `DecisionService` логирует на INFO вместо DEBUG (§24); команды `/topic`, `/topics`, `/new` не покрыты тестами.

## Что НЕ является дефектом (задел, оставляем)

- Зависимость `spring-ai-starter-tool-search-advisor` и advisor'ы `ToolSearchToolCallingAdvisor` / `ToolCallingAdvisor` / `ToolExecutionEligibilityChecker` — **не** мёртвый код: это точки принятия решений №2/№4 из `ARCHITECTURE §11`, запланированные к подключению в **фазе 19**. Не трогаем.
- Оставшиеся `@Value` для **инфраструктурных** точечных значений (пулы JDBC, locale) — допустимы (§3.3). В объём входит только вынос **бизнес-настроек** модели.

## Шаги

Шаги строго последовательны. Формат файлов — как в `phases/phase-NN/step-MM-*.md`.

| Шаг | Файл | Содержание |
|---|---|---|
| 01 | [`step-01-decision-layer.md`](step-01-decision-layer.md) | Перенос `DecisionService` и value-объектов `core/`→`decision/` |
| 02 | [`step-02-topic-router.md`](step-02-topic-router.md) | Перенос `TopicRouter`/`TopicDecision`→`services/`, новый `TopicChoice` |
| 03 | [`step-03-guardrail-facade.md`](step-03-guardrail-facade.md) | Новый `services.GuardrailService`; `ui` перестаёт видеть `decision` |
| 04 | [`step-04-archunit.md`](step-04-archunit.md) | Правила ArchUnit `core↛storage`, `ui↛decision`; фикс `noNewExecutors` |
| 05 | [`step-05-config.md`](step-05-config.md) | `OllamaProperties`; убрать `@Value` модели и дубль порогов |
| 06 | [`step-06-lombok-lifecycle.md`](step-06-lombok-lifecycle.md) | `@RequiredArgsConstructor` на бинах; `@PreDestroy` на планировщике |
| 07 | [`step-07-topic-ui-tx.md`](step-07-topic-ui-tx.md) | `@Transactional` + `ConcurrencyGuard` в `TopicUiService` |
| 08 | [`step-08-dead-code.md`](step-08-dead-code.md) | Удаление мёртвого UI-кластера и i18n-ключей |
| 09 | [`step-09-logging.md`](step-09-logging.md) | `DecisionService.choose/score/noul` INFO→DEBUG |
| 10 | [`step-10-chatcontroller-split.md`](step-10-chatcontroller-split.md) | `ChatCommandHandler`, `ChatStreamCoordinator`, `TopicPresenter` |
| 11 | [`step-11-command-tests.md`](step-11-command-tests.md) | Тесты `/topic`, `/topics`, `/new`, неизвестная команда |
| 12 | [`step-12-docs.md`](step-12-docs.md) | Синхронизация `ralph/DECISIONS.md`, `docs/DECISIONS.md`, спеки 03-05 |

## Критерий завершения фазы

1. `./gradlew build` зелёный, включая **новые** правила ArchUnit.
2. Все ранее существовавшие тесты проходят; добавлены тесты команд 03-08.
3. В графе зависимостей нет рёбер `ui→decision` и `core→storage`.
4. Бизнес-настройки модели читаются через `@ConfigurationProperties`; дефолты не продублированы.
5. У каждого собственного ресурса есть `@PreDestroy`; пулы создаются только как `ThreadPoolTaskExecutor`-бины.
6. Мёртвый код удалён; `ChatController` не превышает координационную роль.
7. Обновлены `ralph/DECISIONS.md`, `docs/DECISIONS.md` и спека `phases/phase-03/step-05-greeting-router.md` (смена пакета точки интеграции).

## Что НЕ делается в этой фазе

- Подключение `ToolSearchToolCallingAdvisor` / `ToolCallingAdvisor` — фаза 19.
- Перевод `RemembrancerProperties` на record/constructor binding (крупный структурный рефакторинг) — отдельно.
- Внедрение `@Builder` в DTO.
- Удаление зависимости `spring-ai-starter-tool-search-advisor`.
- Любые изменения фаз 04+.
