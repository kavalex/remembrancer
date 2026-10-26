# Шаг FX-06: Lombok на бинах и жизненный цикл ресурсов

> Фаза **phase-03-audit-fixup**, шаг `06`. Ручной запуск.

## Мета

| Поле | Значение |
|---|---|
| Шаг | `FX-06` |
| Фаза | Phase 03 — Audit Fixup |
| Сложность | низкая |
| Обязательность | обязательный |
| Зависит от | `FX-04` (правило `noNewExecutors` уже усилено и «канареечно» проверено) |
| Разблокирует | — |

## Цель

Довести два правила `ENGINEERING` до полного соблюдения:
- `§3.1`/`§4`: у Spring-бинов конструктор — через `@RequiredArgsConstructor`, а не руками;
- `§3.4`/`§3.5`: у **каждого** собственного ресурса есть `@PreDestroy`, а пул не создаётся через `Executors.new*`.

## Что уже сделано (честное состояние)

**Бины с ручным конструктором (кандидаты на `@RequiredArgsConstructor`):**

| Файл | Замечание |
|---|---|
| `ui/StatusBar` | `@Component`, поле `I18n i18n`, ручной ctor — переводится |
| `ui/ChatView` | `@Component`, поле `I18n i18n`, ручной ctor — переводится |
| `ui/TopicTreeView` | `@Component`, поля `I18n`, `TopicUiService`, ручной ctor — переводится |
| `ui/MainWindow` | `@Component`, 6 полей, ручной ctor — переводится (см. `FX-05` про `@Value`) |
| `web/OllamaTagsClient` | `@Service`, ручной ctor — переводится |
| `services/StartupChecker` | `@Service`, ручной ctor — переводится |
| `services/SessionService` | `@Service`, ручной ctor — переводится |
| `services/SessionArchiveService` | `@Service`, ручной ctor — переводится |
| `storage/SqliteVecDataSource` | `@Component`, ручной ctor — переводится |
| `ui/StageReadyEvent`, `ui/MainWindowReadyEvent` | **НЕ** переводятся: вызывают `super(stage)` (`ApplicationEvent`) — Lombok такой случай не покрывает |
| `decision/DecisionService` | ручной ctor из-за `ObjectProvider<T>`: Lombok умеет и это (`@RequiredArgsConstructor` + `private final ObjectProvider<DecisionModel>`) — переводится |

**Ресурсы и `@PreDestroy`:** во всём `src/main` нет **ни одного** реального `@PreDestroy`. При этом:
- `ExecutorConfig.preFlightExecutor`/`chatExecutor` — `ThreadPoolTaskExecutor` c `initialize()`: Spring сам вызывает `shutdown()` как inferred destroy method (`DisposableBean`), функционально закрытие есть, но правило `§3.5` требует **явный** `@PreDestroy`;
- `ExecutorConfig.sessionTimeoutScheduler` — **уже приведён в соответствие в `FX-04`**: `Executors.newSingleThreadScheduledExecutor(...)` заменён на Spring-бин `ThreadPoolTaskScheduler` (`setPoolSize(1)`, `setDaemon(true)`, `setThreadNamePrefix("session-timeout-scheduler-")`), потребитель `services/SessionEndService` переведён на `org.springframework.scheduling.TaskScheduler` (`scheduleWithFixedDelay(Runnable, Duration)`), а мок в `SessionEndServiceIT` — на `mock(TaskScheduler.class)`. Это сделано там потому, что усиленное правило `noNewExecutors` (FX-04) сразу краснеет на сыром `Executors`; здесь остаётся только явный `@PreDestroy`.


## Задачи

1. **Перевести перечисленные бины на Lombok** (`@RequiredArgsConstructor`), удалив ручные конструкторы и оставив `@Qualifier` на полях (в проекте включён `lombok.copyableAnnotations += Qualifier, Value` — `lombok.config`, так что `@Qualifier` на `private final` поле копируется в параметр конструктора; проверить на `ChatController`, где это уже работает).
   - Перед удалением ctor проверить, что в конструкторе **нет** побочной логики (валидации/инициализации). Если есть — вынести в `@PostConstruct` (локальная инициализация бина допустима по `§3.4`) и только потом применить Lombok.
2. **`config/ExecutorConfig`**:
   - замена `Executors.newSingleThreadScheduledExecutor(...)` на `ThreadPoolTaskScheduler` **уже выполнена в `FX-04`** (вместе с потребителем и тестом) — перепроверить, что сырых `Executors.new*` не осталось;
   - добавить `@PreDestroy` на каждый из трёх бинов (или на сам `ExecutorConfig` с полями-ссылками): явно вызвать `shutdown()`/`shutdownNow()` с ожиданием завершения; для `ThreadPoolTaskExecutor`/`ThreadPoolTaskScheduler` — `shutdown()`; исключить блокировку остановки контекста (таймаут ожидания);
   - обновить javadoc: убрать утверждение «ручной `@PreDestroy` не требуется» и заменить ссылкой на правило.
3. **Проверить остальные владеемые ресурсы** (`§3.4`/`§5`): нативные библиотеки (`VecExtensionLoader`, `whisper-jni`, ONNX Runtime — `OrtSession` закрывается в `DecisionModel.close()`; проверить, что у бина есть корректный destroy method / `@PreDestroy`); `SqliteVecDataSource` (делегирующий `SQLiteDataSource`) — закрывать, если владеет соединением. Для каждого — либо `@PreDestroy`, либо `destroyMethod` у `@Bean`, либо явное обоснование в javadoc, почему ресурс внешний.
4. **Не ломать функциональность**: `ThreadPoolTaskScheduler` и `ScheduledExecutorService` совместимы по нужным вызовам (`scheduleWithFixedDelay(Runnable,long,long,TimeUnit)`, `scheduleAtFixedRate`, `execute`). Если `SessionEndServiceIT` мокает конкретный тип — обновить тест.
5. **Регресс**: `./gradlew build`; особое внимание `SessionEndServiceIT` (таймаут-монитор), `StatusBarIT`, `ChatControllerTest` (моки `ChatView`/`StatusBar` не должны сломаться от смены конструкции бина — конструкторные зависимости остаются теми же).

## Ссылки

- `ENGINEERING.md §3.1` (инжекция только конструктором, через `@RequiredArgsConstructor`), `§3.4` (оркестрация не в `@PostConstruct`; `@PreDestroy` обязателен для каждого владеемого ресурса), `§3.5` (пулы — именованными бинами; `new Executors…` запрещён; каждый пул закрывается), `§4` (таблица Lombok), `§8` (антипаттерны «пул без закрытия»).
- `lombok.config` (`copyableAnnotations += Qualifier`).
- `config/ExecutorConfig.java`, `services/SessionEndService.java`, `src/test/.../SessionEndServiceIT.java:300`.
- `ARCHITECTURE.md §2` (принцип fail-fast/ресурсы).

## Критерий завершения

1. `./gradlew build` зелёный; `ArchitectureTest.noNewExecutors` зелёный **без** исключений (правило больше ни на что не срабатывает, т.к. `Executors.new*` устранён).
2. В `src/main` нет ручных конструкторов у Spring-бинов, кроме обоснованных случаев (`StageReadyEvent`/`MainWindowReadyEvent` с `super(...)`).
3. У всех собственных ресурсов (`executor`, `scheduler`, ОС-ресурсы) есть `@PreDestroy` либо документированный `destroyMethod`.
4. Утверждение «`@PreDestroy` не требуется» удалено из javadoc.
5. Остановка Spring-контекста происходит быстро и без «зависших» потоков (проверить ручным запуском/`Ctrl+C`).

## Что НЕ делается

- Внедрение `@Builder` (нет подходящих сложных DTO в объёме аудита; `§4` разрешает, но не требует).
- Перевод `RemembrancerProperties` на record/ctor binding.
- Удаление `@Value` — `FX-05`.
- Пересмотр размеров пулов (по 1 потоку — по дизайну).

## Выполнено (журнал)

**Lombok `@RequiredArgsConstructor` (ручные конструкторы удалены):** `ui/StatusBar`, `ui/ChatView`, `ui/TopicTreeView`
(заодно убран inline-FQN `kavalex.remembrancer.services.TopicSummary` → импорт), `ui/MainWindow`,
`web/OllamaTagsClient`, `services/StartupChecker`, `services/SessionService`, `services/SessionArchiveService`,
`decision/DecisionService` (конструктор с `ObjectProvider<DecisionModel>`/`ObjectProvider<DecisionTokenizer>` —
Lombok поддерживает).

**`storage/SqliteVecDataSource`:** инжектируемые поля (`VecExtensionLoader`, `WorkspaceInitializer`) через Lombok;
конфигурирование вендорного `SQLiteDataSource` и `dbPath` перенесено из конструктора в новый `@PostConstruct initDelegate()`
(ENGINEERING §3.4: конфигурация ресурса — не в конструкторе бина), `verifyAtStartup()` сохранён как второй `@PostConstruct`.

**Не переведены (обосновано):** `ui/StageReadyEvent`, `ui/MainWindowReadyEvent`, `ui/ApplicationShutdownEvent` —
события `ApplicationEvent` с `super(...)`.

**Жизненный цикл:** в `config/ExecutorConfig` добавлены поля-ссылки на три бина и явный `@PreDestroy shutdown()`
(`shutdown()` каждого `ThreadPoolTask*`); javadoc переписан (убран тезис «`@PreDestroy` не требуется»).
Сырых `Executors.new*` не осталось (только упоминание в javadoc). У `@Bean`-ресурсов с `AutoCloseable`
(`DecisionModel`, `DecisionTokenizer`) и Hikari-пулов (`ReadDataSourceConfig`, `WriterDataSourceConfig`) закрытие
приходит через inferred destroy method; это явно задокументировано в javadoc соответствующих конфигураций (§3.4).

**Проверка:** `./gradlew build` — BUILD SUCCESSFUL; тестов **200**, failures=0, errors=0, skipped=9.
`grep @PreDestroy` → `ExecutorConfig`; `grep Executors.new` в `src/main/java` → только комментарий;
`@RequiredArgsConstructor` — 40 файлов.

