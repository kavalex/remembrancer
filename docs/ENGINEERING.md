# ENGINEERING.md — Remembrancer

Инженерные стандарты проекта: чистая архитектура (границы слоёв и зависимостей), идиомы Spring Boot, использование Lombok, работа с ресурсами, тестирование и гейты качества.

Документ обязателен для всего кода проекта — и для ручной разработки, и для генерации агентом (Ralph loop). Если существующий код не соответствует стандартам — он приводится в соответствие при первом касании (см. §7, §9).

**Правило ссылок.** `ENGINEERING.md` — владелец инженерных правил: направление зависимостей между слоями, идиомы фреймворков, требования к тестам и гейтам качества. Раскладка пакетов — у `ARCHITECTURE §20`; модели данных — у `DATA_MODEL`; нормативные решения — у `DECISIONS` (D-*). При конфликте приоритет: `DECISIONS` → `INVARIANTS` → `DATA_MODEL` → `ARCHITECTURE` → `ENGINEERING` → `REQUIREMENTS`.

---

## 1. Слои и зависимости

**Слои** (см. `ARCHITECTURE §2`):

```
ui → core / tasks → services → storage → SQLite
                      ↓
     llm / nli / media / voice / web / external
```

**Разрешённые направления зависимостей:**

Матрица существует в двух формах: целевая (ниже) и действующая (реализованные пакеты).
**Действующая матрица закодирована тестом** — `ArchitectureTest.layersFollowDependencyMatrix`
(правило `layeredArchitecture`, D-LAYERS-AS-CODE). Проза без теста — документация,
тест без прозы — загадка; расхождение считается дефектом.

**Целевая матрица** (по мере появления слоёв из `ARCHITECTURE §2`):

| Слой | Может зависеть от |
|---|---|
| `ui` | `core`, `tasks`, `services`, `i18n`, `plugin.api.ui` |
| `core` | `tasks`, `services`, `llm`, `nli`, `media`, `voice`, `external` |
| `tasks` | `services`, `llm`, `nli`, `media`, `voice`, `external` |
| `services` | `storage`, `llm`, `nli`, `media`, `voice`, `external`, `plugin.api` |
| `storage` | JDBC/драйверы SQLite, `properties`, `config` |
| `llm` / `nli` / `media` / `voice` / `external` | внешние библиотеки, `properties`, `config` |
| `plugin` | `plugin.api`, `plugin.api.ui`, `services`, `core`, `properties`, `config`, `i18n` |
| `plugin.api` | JDK, `plugin.api.voice` (ничего из ядра) |
| `plugin.api.ui` | `plugin.api`, JavaFX |
| `config`, `i18n`, `properties` | — (инфраструктурные, без бизнес-логики) |

**Действующая матрица** (реализованные пакеты на 2026-11-10):

| Слой | Может зависеть от | Осознанные отклонения от целевой |
|---|---|---|
| `ui` | `services`, `i18n`, `llm` | `ui → llm` — D-UI-USES-LLM-API |
| `core` | `services`, `llm` | — |
| `services` | `storage`, `properties`, `llm` | — |
| `llm` | `storage`, `properties` | `llm → storage` — `PromptLoader` читает промпты через `PromptInitializer` |
| `storage` | `properties` | — |
| `config` | `services`, `storage` | `config → services` — `ApplicationRunner`'ы композиционного корня |
| `properties`, `i18n` | — | — |

Пакетов `tasks`, `nli`, `media`, `voice`, `external` пока нет — они появятся в фазах 7+.
Пакетов `plugin`, `plugin/api`, `plugin/api/ui` тоже нет: они появляются в фазе 18 (шаги 18-01…18-03),
и тогда же в матрицу ArchUnit добавляются слои `PluginApi`, `PluginApiUi` и `Voice`.
Пакета `web` больше нет: `OllamaTags`/`OllamaTagsClient` — клиент здоровья Ollama,
перенесён в `llm` (это не web-search).

**Запрещено:**
- `ui` обращается к `storage` или к JDBC/`JdbcTemplate` напрямую (UI не содержит бизнес-логики и не знает о хранилище).
- Любой слой зависит от `ui`.
- Циклические зависимости между слоями.
- Обратная зависимость «нижний слой знает о верхнем».

Дополнительно закреплено тестами: `ui` не зависит от Spring AI и Reactor
(`uiDoesNotDependOnSpringAiOrReactor`) — стрим идёт через `llm.AssistantStreamer`;
между пакетами нет циклов (`noCyclesBetweenPackages`).

**Порты и адаптеры.** Интерфейс объявляется в потребляющем слое (`services`, `core`), реализация — в слое-адаптере (`storage`, `llm`, …). Имена: `<X>Repository`, `<X>Client`, `<X>Service`, `<X>Port`. Реализации (Spring-бины) видимы фреймворку, но код потребителя зависит от интерфейса, а не от конкретного класса.

**Изоляция вендорных типов.** Типы сторонних библиотек (`org.sqlite.*`, `ai.onnxruntime.*`, HTTP-клиенты, парсеры) не выставляются наружу как Spring-бины и не протекают в публичные API сервисов и задач. Обёртка/фабрика скрывает библиотеку за интерфейсом слоя.

**Два JdbcTemplate** (D-READ-POOL-JDBCTEMPLATE). `storage` содержит оба бина: `jdbcTemplate` (`@Primary`, writer-pool, `maximumPoolSize=1`) и `readJdbcTemplate` (`read-pool`, 4–8). Правило выбора:
- запись, а также **любое чтение внутри транзакции или `ConcurrencyGuard`** — `jdbcTemplate` (иначе чтение уйдёт на другой коннект и не увидит незакоммиченных данных);
- самостоятельное чтение вне транзакции — `@Qualifier("readJdbcTemplate") JdbcTemplate`.

`JdbcTransactionManager` привязан к `@Primary` (writer) DataSource; read-only транзакции не используются.

---

## 2. Пакеты

Владелец раскладки — `ARCHITECTURE §20`. Новый класс размещается в пакет своего слоя:

| Пакет | Назначение |
|---|---|
| `ui/` | JavaFX, диалоги, оверлеи. Без бизнес-логики. |
| `core/` | Оркестратор, `@Tool`, retrieval. |
| `tasks/` | Задачи. Пишут только через сервисы. |
| `services/` | Переиспользуемая бизнес-логика. |
| `storage/` | Репозитории, `DataSource`, пулы, инфраструктура доступа к данным. |
| `llm/` | LLM-клиент (`ChatClient`, `ChatClientConfig`). |
| `nli/` | ONNX Runtime (NLI). |
| `media/` | PlantUML, JFreeChart, изображения. |
| `voice/` | `SpeechEngineRegistry`, `AudioService` (устройства), встроенные движки Whisper/Voices (`BUILTIN`). |
| `plugin/` | Рантайм плагинов: `ServiceLoader`, фильтрующий загрузчик, реестры (`CommandRegistry`, `ToolRegistry`, `UiExtensionRegistry`, `SpeechEngineRegistry`). |
| `plugin/api/` | Контракты плагинов — чистый Java, без Spring и JavaFX (I-52). Загрузчик отдаёт плагину только JDK и этот пакет. |
| `plugin/api/ui/` | UI-контракты плагинов (`UiExtension`, `UiSlot`); зависит только от `plugin/api`. |
| `web/` | Web Search, URL Fetch, MediaFetcher. |
| `external/` | Внешние CLI-инструменты. |
| `scheduler/` | Spring Scheduler. |
| `config/` | `@Configuration`-классы (конфигурация, раннеры, пулы). |
| `properties/` | `@ConfigurationProperties`-модель (`RemembrancerProperties`) — пассивный лист, от которого зависят и `config/`, и `storage/`, `services/`; не создаёт циклов. |
| `i18n/` | `ResourceBundle`, локализация UI. |

Не смешивать в одном пакете разные слои (например, конфигурацию LLM — в `llm/`, а не в `core/`).

---

## 3. Spring Boot: идиомы

### 3.1 Внедрение зависимостей
- Только **конструкторная** инъекция. Field/setter-инъекция (`@Autowired` на поле) запрещена.
- Конструктор создаётся Lombok-аннотацией `@RequiredArgsConstructor` (§4), а не вручную.

### 3.2 Стереотипы
- `@Service` — сервисы; `@Repository` — репозитории; `@Configuration` — конфигурация; `@Component` — прочие бины; `@RestController`/`@Controller` — веб (Phase 20+).
- `@Component` не использовать там, где применим более точный стереотип.

### 3.3 Конфигурация и `@ConfigurationProperties`
- Бизнес-настройки — только через `@ConfigurationProperties` (type-safe binding), не через россыпь `@Value`.
- Тип-свойство помечается `@Validated` с JSR-303 (`@NotNull`, `@Min`, …); невалидный старт не допускается.
- Предпочтительно constructor binding / `record` для неизменяемых настроек.
- Значение по умолчанию задаётся **в одном месте** (сам класс через `@Value`-дефолт, `application.yml` — не дублировать в нескольких местах).
- Отдельные `@Value` допустимы только для точечных значений инфраструктурного характера, не для бизнес-настроек.

### 3.4 Инициализация и жизненный цикл
- **Оркестрация старта** (взаимодействие нескольких бинов, миграции, проверки готовности) — через `ApplicationRunner`, `ApplicationReadyEvent` или `SmartInitializingSingleton`.
- `@PostConstruct` — только для **локальной** инициализации самого бина (открыть свой ресурс, заполнить своё поле). Не для межбиновой оркестрации.
- Порядок инициализации — через реальные зависимости (`@DependsOn`, constructor injection), а не через `@Order` (для `@PostConstruct` `@Order` не гарантирует последовательность).
- `@PreDestroy` **обязателен** для каждого ресурса, которым владеет бин (executor, пул, соединение, поток, нативная библиотека).
- Диагностическая проверка не должна ронять нормальный запуск: сбор диагностики — best-effort, ошибка среды визуализируется, а не пробрасывается как отказ старта (fail-fast касается функциональных сбоев, `D-FAIL-FAST`).

### 3.5 Асинхронность
- Пулы — через бин `ThreadPoolTaskExecutor` (именованный) или `@Async`. Прямое `new Executors…`/`new ThreadPoolExecutor` в бизнес-коде запрещено.
- Каждый созданный пул/executor обязан иметь `@PreDestroy` с корректным завершением.
- Обновление JavaFX-UI — только через `Platform.runLater`.
- Долгие операции — вне FX Application Thread.

### 3.6 Логирование
- Логирование — только SLF4J через Lombok `@Slf4j` (§4). Ручные `LoggerFactory.getLogger(...)` не добавляются.
- `System.out`/`System.err` в коде запрещены (включая отладочные `println`).

### 3.7 Точка входа и профили
- `@SpringBootApplication` присутствует **ровно один раз** — на config-source классе `RemembrancerConfig` (JavaFX-launcher `RemembrancerApplication` и тонкая обёртка `Launcher` не дублируют его). На других классах не повторяется; `@Configuration` рядом с ним избыточен.
- `Launcher` — тонкая обёртка над `Application.launch(...)`, без логики и отладки.
- Профили: `default` (Ollama), `cloud`, `hybrid`; настройки — в `application.yml` и профильных файлах.

---

## 4. Lombok

Lombok — стандартный инструмент проекта. Обязательные аннотации:

| Аннотация | Где |
|---|---|
| `@Slf4j` | Любой класс с логированием (вместо ручного логгера). |
| `@RequiredArgsConstructor` | Все Spring-бины (вместо ручных конструкторов). |
| `@Getter` / `@Setter` | Только для изменяемых классов (не `record`). |
| `@Value` | Неизменяемые value-объекты; только там, где `record` неприменим (наследование, поля-дженерики с инициализацией). |
| `@Builder` | Только объекты с большим числом необязательных полей, собираемые из нескольких мест. Малые value-объекты и DTO — `record` с каноническим конструктором. |

**Порядок выбора для value-объектов:** `record` → `record` + компактный конструктор (валидация/копирование) → `record` + `@DefaultValue` (для `@ConfigurationProperties`) → класс с `@Value` → класс с `@Builder`. `@Builder` не добавляется «на всякий случай»: его цена — неочевидный для читателя конструктор и потеря компактности на малых типах.

**Запрещено:**
- `@Data` на сущностях и бинах (порождает нежелательные `equals`/`hashCode`/setter-контракт).
- `@SneakyThrows` (скрывает исключения).
- `@EqualsAndHashCode` «по умолчанию» на сущностях с изменяемыми полями — только осознанно с `onlyExplicitlyIncluded`.
- Использование Lombok для `@ConfigurationProperties` — там обязателен `record`/constructor binding.
- `@Builder` в коде, где объект собирается в одном месте из обязательных полей.

**Дефолты `@ConfigurationProperties`-record.** Значение по умолчанию задаётся **одним** из двух способов, и только одним:
- на компоненте record — `@DefaultValue("…")` (работает и когда ключ есть в `application.yml` с пустой секцией, и когда его нет);
- в компактном конструкторе — только для `null`-объектов и коллекций.

Дублировать значение одновременно в `application.yml`, в `@DefaultValue` и в компактном конструкторе запрещено (§8, «Дубль дефолта»).

---

## 5. Файловые пути и нативные библиотеки

- Пути собираются через `java.nio.file.Path` (`Path.of`, `resolve`), а не конкатенацией строк с `/`.
- Нативные библиотеки (`sqlite-vec`, Whisper, ONNX) грузятся из `app/native/<platform>/` через единый загрузчик; вендорные типы не протекают наружу (§1).
- Загрузка/освобождение нативных ресурсов — под контролем жизненного цикла бина (§3.4).

---

## 6. Тестирование

- **Изоляция обязательна.** Тесты не пишут в реальную `~/.remembrancer/`. Рабочая директория переопределяется (`remembrancer.workspace=build/...` или temp-каталог) либо поднимается отдельная БД.
- Типы: `*Test` — unit; `*IT` — интеграционные (Spring-контекст). Оба включаются в `./gradlew build`.
- **Ассерты обязательны.** Пустой тест (`contextLoads()` без проверок) не считается тестом.
- Тесты, связанные с инвариантами (`I-*`) и решениями (`D-*`), сохраняются и обновляются вместе с кодом.
- ArchUnit-правила (§7) — часть тестового набора.

---

## 7. Гейты качества (Definition of Done)

Перед коммитом каждого шага обязательно:

1. `./gradlew build` — зелёный (компиляция + все тесты, включая ArchUnit).
2. Пройдены статические правила (ArchUnit):
   - соблюдены направления зависимостей слоёв (§1);
   - нет зависимости от `ui` из нижних слоёв;
   - вендорные типы не являются Spring-бинами и не протекают в API;
   - нет `System.out`/`System.err`;
   - нет `ExecutorService` без `@PreDestroy`.
3. Код соответствует §3–§5 (Spring Boot идиомы, Lombok, пути).
4. Тесты изолированы и содержат ассерты (§6).
5. Обновлена документация при изменении контрактов/структуры.

**Форматтер.** Автоформатирование применяется **только** к `src/**/*.java`. Массовое форматирование ресурсов (`*.sql`, `*.properties`, `*.yml`) запрещено — оно ранее повреждало содержимое (например, `V1__init.sql`).

**Smoke-grep** (если ArchUnit недоступен) — по коду не должно находиться:
```
System\.out | System\.err
new (Executors|ThreadPoolExecutor|SingleThreadExecutor)
@PostConstruct .* (migrate|initialize|checkAll)   # оркестрация
```

---

## 8. Каталог анти-паттернов

| Анти-паттерн | Пример | Замена |
|---|---|---|
| Field-инъекция | `@Autowired private Repo repo;` | `@RequiredArgsConstructor` |
| Ручной логгер | `LoggerFactory.getLogger(X.class)` | `@Slf4j` |
| `System.out`/`err` | `System.err.println("debug")` | `log.debug(...)` |
| Пул без закрытия | `Executors.newSingleThreadExecutor()` без shutdown | бин `ThreadPoolTaskExecutor` + `@PreDestroy` |
| Оркестрация в `@PostConstruct` | миграции/проверки в `@PostConstruct` | `ApplicationRunner` / `ApplicationReadyEvent` |
| Вендорный тип как бин | Spring-бин наследует `org.sqlite.SQLiteDataSource` | адаптер за интерфейсом |
| Настройки через `@Value` | `@Value("${remembrancer.x}")` в сервисе | `@ConfigurationProperties` |
| UI знает про БД | `ui` вызывает `JdbcTemplate` | через `services`/`core` |
| Строковые пути | `home + "/.remembrancer"` | `Path.of(home).resolve(".remembrancer")` |
| Дубль дефолта | значение и в классе, и в `yml`, и в `@Value` | один источник |

---

## 9. Приведение старого кода

- Новый код — сразу по стандартам.
- При касании существующего файла, не соответствующего `ENGINEERING.md`, — привести его в соответствие (в границах шага).
- Крупные структурные рефакторинги (перенос пакетов, введение портов/интерфейсов) — отдельными шагами, с записью в `DECISIONS.md`.

**Куда что писать:**

| Что | Куда |
|---|---|
| Нормативное решение (`D-*`), влияющее на архитектуру/контракт | `docs/DECISIONS.md` |
| Отклонение от плана шага, техническая деталь шага | `ralph/DECISIONS.md` |
| Проблема, блокирующая шаг | `ralph/BLOCKED.md` |
| Статус шага/фазы | `ralph/STATE.md`, `docs/INDEX.md` |

Спека шага, отмеченная ✅ в `docs/INDEX.md`, **не должна расходиться с кодом**: при изменении контракта сначала обновляется спека (`phases/`), затем код и тесты.

**Ссылки:** слои и поток — `ARCHITECTURE §2`; пакеты — `ARCHITECTURE §20`; конфигурация — `ARCHITECTURE §22`; логирование — `ARCHITECTURE §24`; тестирование — `ARCHITECTURE §26`; решения — `DECISIONS.md`; инварианты — `INVARIANTS.md`.
