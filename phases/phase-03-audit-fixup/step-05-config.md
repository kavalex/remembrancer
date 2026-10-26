# Шаг FX-05: Настройки модели через `@ConfigurationProperties`, устранение «дубля дефолта»

> Фаза **phase-03-audit-fixup**, шаг `05`. Ручной запуск.

## Мета

| Поле | Значение |
|---|---|
| Шаг | `FX-05` |
| Фаза | Phase 03 — Audit Fixup |
| Сложность | средняя |
| Обязательность | обязательный |
| Зависит от | `FX-03` (порог уверенности переехал в `GuardrailService`) |
| Разблокирует | — |

## Цель

Привести чтение **бизнес-настроек** модели к правилу `ENGINEERING §3.3` («бизнес-настройки — только через `@ConfigurationProperties`», §8 «настройки через `@Value`» — антипаттерн) и убрать «дубль дефолта» (§8) для порогов greeting-router.

## Что уже сделано (честное состояние)

**`@Value` в `src/main` (9 вхождений):**

| Файл:строка | Ключ | Классификация |
|---|---|---|
| `services/EmbeddingService:31` | `spring.ai.ollama.embedding.options.model` | бизнес-настройка |
| `services/SessionService:51` | `spring.ai.ollama.chat.options.model:qwen2.5:14b-instruct` | бизнес-настройка |
| `services/StartupChecker:56` | `spring.ai.ollama.base-url:http://localhost:11434` | бизнес-настройка |
| `services/StartupChecker:57` | `spring.ai.ollama.chat.options.model:qwen2.5:14b-instruct` | бизнес-настройка |
| `ui/MainWindow:34` | `spring.ai.ollama.chat.options.model:qwen2.5:14b-instruct` | бизнес-настройка |
| `web/OllamaTagsClient:35` | `spring.ai.ollama.base-url:http://localhost:11434` | бизнес-настройка |
| `i18n/I18nConfig:21` | `remembrancer.locale:ru` | допустимо (инфраструктурная точка) |
| `storage/ReadDataSourceConfig:29` | `remembrancer.db.read.max-pool-size:4` | допустимо (инфраструктурная точка) |
| `storage/WriterDataSourceConfig:28` | `remembrancer.db.writer.max-pool-size:1` | допустимо (инфраструктурная точка) |

Литерал `qwen2.5:14b-instruct` продублирован: `application.yml:37`, `messages_ru.properties:24`, `ui/MainWindow:34`, `services/StartupChecker:57`, `services/SessionService:51` (+ в тестах).

**«Дубль дефолта» порогов:** класс `RemembrancerProperties.Decision.GreetingRouter` задаёт `thresholdAuto = 0.7`, `thresholdList = 0.4`, и те же значения повторены в `application.yml:58-59`. При этом javadoc `modelPath`/`tokenizerPath`/`confidence.threshold` явно утверждает принцип «дефолт один раз, в yml не дублируется» — пороги этот принцип нарушают (исторически: значения в yml появились ещё в фазе 0, до 03-05).

**Важно:** `spring.ai.ollama.chat.options.model` и `spring.ai.ollama.base-url` — это свойства **Spring AI Ollama starter'а**; они уже биндятся Spring AI в собственные `@ConfigurationProperties`-бины (`OllamaChatProperties`, `OllamaConnectionProperties`). То есть часть «нашей» работы — не изобретать, а переиспользовать стандартную возможность Spring AI.

## Задачи

1. **Изучить, какие бины свойств предоставляет Spring AI Ollama starter** в используемой версии (`spring-ai-starter-model-ollama` 2.0.1): `OllamaChatProperties` (модель, temperature, num-ctx), `OllamaConnectionProperties` (base-url), `OllamaEmbeddingProperties` (модель эмбеддингов). Проверить через `amplicode_list_spring_beans`/чтение классов из библиотеки.
2. **Основной путь — переиспользовать Spring AI-свойства** (это и есть «полнее использовать Spring AI»):
   - `services/SessionService` — имя диалоговой модели брать из `OllamaChatProperties.getOptions().getModel()` (или из уже инжектированного `ChatModel`), а не `@Value`;
   - `services/StartupChecker` — base-url из `OllamaConnectionProperties.getBaseUrl()`, модель из `OllamaChatProperties`;
   - `web/OllamaTagsClient` — base-url из `OllamaConnectionProperties`;
   - `ui/MainWindow` — имя модели из того же источника.
   Если у какого-то бина Spring AI нет публичного getter'а — использовать **свой** `@ConfigurationProperties` (п.3) как единый фасад, но не `@Value`.
3. **Свой `properties/OllamaProperties`** — если переиспользование бинов Spring AI неполно или нестабильно по API:
   - `@ConfigurationProperties("spring.ai.ollama")`, `@Validated`, `@Getter @Setter` (мутабельный — по `§4` Lombok для `@ConfigurationProperties` допустим именно так);
   - вложенные `chat.options.model` (может быть `null`, если задаётся starter'ом) и `base-url`; эмбеддинг-модель — по аналогии;
   - **дефолты не дублировать**: если ключ присутствует в `application.yml` — в классе дефолта нет (`null`/`@Nullable` + fail-fast на пустом месте использования).
4. **Убрать `@Value` бизнес-настроек** из `SessionService`, `StartupChecker`, `MainWindow`, `OllamaTagsClient`, `EmbeddingService` — заменить инъекцией соответствующего бина свойств. Инфраструктурные `@Value` (`I18nConfig`, `ReadDataSourceConfig`, `WriterDataSourceConfig`) **оставить** — `§3.3` прямо разрешает точечные `@Value` для инфраструктуры.
5. **Устранить дубль дефолта порогов** — выбрать **одно** место:
   - **предпочтительно**: убрать `threshold-auto`/`threshold-list` из `application.yml:58-59`, оставить дефолты только в классе (`§8`, «одно место дефолта»; согласуется с уже принятым стилем `confidence.threshold` и `topics.defaults`), **либо**
   - обратный вариант (убрать из класса) — только если решите, что yml — единственный источник; тогда в классе нужны `null`-дефолты с `@NotNull`.
   Зафиксировать выбор в `ralph/DECISIONS.md` (шаг `FX-12`).
6. **Убрать литерал `qwen2.5:14b-instruct` из `messages_ru.properties:24`**, если он там используется как текст подсказки — вывести имя модели из свойства (или вынести в отдельный ключ, заполняемый из конфигурации); проверить, что i18n не хранит бизнес-конфигурацию.
7. **Регресс на дубликаты**: smoke-grep по репозиторию на литерал `qwen2.5:14b-instruct` и `qwen2.5:7b` — в `src/main` он должен остаться **только** в `application.yml`.
8. **Тесты**: `StartupCheckerTest` (уже есть) — обновить под новый источник свойств; добавить при необходимости тест биндинга `OllamaProperties` (контекст поднимается с тестовым `application.yml`).

## Ссылки

- `ENGINEERING.md §3.3` (настройки через `@ConfigurationProperties`, `@Validated`, дефолт в одном месте, точечный `@Value` только для инфраструктуры), `§4` (Lombok для `@ConfigurationProperties` — `@Getter/@Setter`), `§8` («настройки через `@Value`», «дубль дефолта»).
- `ARCHITECTURE.md §22` (вся конфигурация — в `application.yml`; профили default/cloud/hybrid).
- `application.yml` — блок `spring.ai.ollama.*`, `remembrancer.decision.greeting-router.*`.
- Готовый образец стиля: `RemembrancerProperties.Decision/Confidence/Topics` и их javadoc о «единственном источнике».

## Критерий завершения

1. `./gradlew build` зелёный.
2. В `src/main` не осталось `@Value` для `spring.ai.ollama.*` (4 вхождения устранены); инфраструктурные `@Value` сохранены осознанно.
3. Дефолты порогов greeting-router заданы **в одном** месте (класс **или** yml).
4. Литерал имени модели в `src/main` — только в `application.yml`.
5. Поведение не изменилось: диагностика (`StartupChecker`) проверяет тот же base-url/модель, `OllamaTagsClient` бьёт в тот же адрес, `MainWindow`/`SessionService` видят ту же модель.
6. Выбор «где живут дефолты порогов» записан для `FX-12`.

## Что НЕ делается

- Перевод **всего** `RemembrancerProperties` на record/constructor binding — крупный структурный рефакторинг, отдельная фаза.
- Изменение самих значений (модель, пороги, temperature) — только способ их чтения.
- Профили `cloud`/`hybrid` — отдельная задача.

## Выполнено (журнал)

- Бизнес-`@Value` устранены: `SessionService`, `StartupChecker`, `MainWindow`, `OllamaTagsClient`, `EmbeddingService` теперь инжектят бины свойств Spring AI Ollama starter'а (`OllamaChatProperties`, `OllamaConnectionProperties`, `OllamaEmbeddingProperties`). Инфраструктурные `@Value` (`I18nConfig`, `ReadDataSourceConfig`, `WriterDataSourceConfig`) сохранены осознанно (`§3.3`).
- Дубль дефолтов порогов устранён: блок `decision.greeting-router.threshold-auto/threshold-list` удалён из `application.yml`; единственный источник — `RemembrancerProperties.Decision.GreetingRouter` (0.7/0.4), как у `confidence.threshold` и `topics.defaults`. Решение зафиксировано для `FX-12`.
- Литерал имени модели в `messages_ru.properties` заменён на generic `ollama pull <model>`; единственный источник имени — `application.yml`.
- **Обнаружено и исправлено (не было в исходной спеке):** в Spring AI `2.0.1` ключи `spring.ai.ollama.chat.options.model|temperature|num-ctx` и `spring.ai.ollama.embedding.options.model` — **deprecated** (`forRemoval=true`, replacement: `spring.ai.ollama.chat.model|temperature|num-ctx`, `spring.ai.ollama.embedding.model`). Блок в `application.yml` переведён на канонические ключи (значения неизменны); в коде используются top-level аксессоры `OllamaChatProperties#getModel`, `OllamaEmbeddingProperties#getModel` вместо deprecated `getOptions().getModel()`. Deprecation-предупреждений компиляции: **0**. Зафиксировать в `FX-12`.
- Проверка: `./gradlew build` — BUILD SUCCESSFUL, `tests=200 failures=0 errors=0 skipped=9`; `grep @Value … spring.ai` в `src/main/java` — пусто; `grep getOptions()` — пусто.
- Профили `cloud`/`hybrid` — отдельная задача.
