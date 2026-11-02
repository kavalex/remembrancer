# Шаг 03-05 (cleanup): `RemembrancerProperties` → `record`

## Мета

| | |
|---|---|
| **Шаг** | 03-05 (cleanup) |
| **Фаза** | 03 — Cleanup |
| **Сложность** | средняя |
| **Обязательность** | обязательный |
| **Зависит от** | 03-04 (cleanup) |
| **Разблокирует** | 03-06 (cleanup) |

## Цель

Перевести `properties/RemembrancerProperties` с изменяемого класса (`@Getter @Setter`, вложенные `static class`) на `record` с constructor binding. [`docs/ENGINEERING.md`](../../docs/ENGINEERING.md) §3.3 и §4: конфигурация неизменяема после старта, поэтому `record` — предпочтительная форма; Lombok для `@ConfigurationProperties` не применяется.

Класс был антипаттерном по трём причинам: сеттеры позволяли менять настройки в рантайме (чего никто не делает и что ломает инвариант «настройки читаются один раз»), вложенные классы дублировали структуру YAML без гарантии полноты, а дефолты существовали одновременно в полях класса и в комментариях `application.yml`.

## Что уже сделано

- Файл полностью переписан:

```java
@Validated
@ConfigurationProperties(prefix = "remembrancer")
public record RemembrancerProperties(
        @NotBlank String workspace,
        @NotBlank String locale,
        @Valid Llm llm,
        @Valid Session session,
        ... ) { }
```

Компоненты: `workspace`, `locale`, `llm`, `session`, `reflection`, `knowledge`, `guardrails`, `judge`, `confidence`, `topics`, `preflight`, `pending`, `externalTools`, `websearch`, `images`, `tasks`.

- Все вложенные типы тоже `record`: `Llm(provider)`, `Session(timeoutMinutes)`, `Reflection(enabled, schedule)`, `Knowledge(defaultReviewInterval)`, `Guardrails(maxLength, denylist)`, `Judge(model, temperature, inputGuardEnabled)`, `Confidence(threshold)`, `Topics(defaults)` + `Topics.DefaultTopic(topicId, displayName, description)`, `Preflight(checks)` + `Checks(llm, models)`, `Pending(maxAttempts, backoffMinutes)`, `ExternalTools(allowed, envWhitelist, stdoutLimitMb)`, `Websearch(rateLimitPerMinute)`, `Images(maxSizeMb, allowedExtensions)`, `Tasks(summarize)` + `Summarize(model, temperature, transcriptMaxChars)`.
- Дефолты примитивов и строк заданы `@DefaultValue` на компонентах:

```java
public record Llm(@DefaultValue("ollama") @NotBlank String provider) { }

public record Summarize(
        @DefaultValue("qwen2.5:7b-instruct") @NotBlank String model,
        @DefaultValue("0.1") double temperature,
        @DefaultValue("12000") @Positive int transcriptMaxChars) { }
```

Дефолты вложенных объектов и списков остаются в компактном конструкторе каждого record (`locale == null ? "ru"`, `List.copyOf(...)`, `new Guardrails(4_000, List.of())` и т. п.).

- Миграция вызовов: все `getX()` заменены на record-аксессоры (`properties.workspace()`, `properties.tasks().summarize().transcriptMaxChars()`, `properties.judge().inputGuardEnabled()`, `properties.confidence().threshold()`, `properties.session().timeoutMinutes()`, `properties.topics().defaults()`, ...) в `llm/ChatClientConfig`, `llm/RulesGuardAdvisor`, `llm/LlmJudgeGuardAdvisor`, `storage/WorkspaceInitializer`, `services/StartupChecker`, `services/SummarizationService`, `services/ConfidenceService`, `services/TopicSeedService`, `services/SessionEndService`, `services/SummaryService`.
- Добавлен тестовый хелпер `src/test/java/kavalex/remembrancer/properties/TestProperties` с `defaults()` и `withGuardrails` / `withInputJudge` / `withConfidenceThreshold`. Причина: `record` final ⇒ Mockito его не мокает, а `new RemembrancerProperties()` больше не существует. `StartupCheckerTest` переведён с `@Mock RemembrancerProperties/Preflight/Checks/Llm` на реальные экземпляры.

## Ловушка constructor binding (важно для будущих правок)

С `record` Boot инстанцирует вложенный record, если в YAML присутствует **хотя бы один** его ключ, и подставляет `0`/`false` для отсутствующих примитивов — инициализаторы полей из классовой версии больше не работают. Первый прогон дал 44 падения контекста:

```
BindValidationException: Field error on field 'tasks.summarize.transcriptMaxChars':
rejected value [0]; ... должно быть больше 0
```

`application.yml` задавал `tasks.summarize.model` и `.temperature`, но не `transcript-max-chars`. Лечение — `@DefaultValue` на каждом примитиве/строке, у которого есть дефолт в коде. Компактный конструктор для таких компонентов не помогает: он получает уже `0`.

## Задачи

1. Переписать `RemembrancerProperties` и все вложенные типы в `record`, сохранив Javadoc и JSR-303-аннотации (`@NotBlank`, `@Positive`, `@DecimalMin/@DecimalMax`, `@NotEmpty`, `@Valid`).
2. Проставить `@DefaultValue` на все примитивные и строковые компоненты с дефолтом; для вложенных объектов/списков — компактный конструктор.
3. Удалить вложенный класс `Decision` (GLiNER удалён, `D-GLINER-RETIRED`); оставить `Guardrails`, `Judge`, `Confidence`.
4. Мигрировать все call-site на record-аксессоры.
5. Ввести `TestProperties` и перевести на него тесты, которые конструировали свойства напрямую.
6. Прогнать `./gradlew build`.

## Критерий завершения

- `RemembrancerProperties` и все вложенные типы — `record`; сеттеров нет.
- Дефолт каждого значения задан ровно в одном месте (класс), без дублирования в `application.yml`.
- `grep -rn "getGuardrails()\|getJudge()\|getConfidence()\|getTopics()\|getTasks()" src/` не даёт совпадений.
- `./gradlew build` зелёный: контекст поднимается и с полным `application.yml`, и с частичным набором ключей.
