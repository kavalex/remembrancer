# Phase 03 — Cleanup

**Статус: ЗАВЕРШЕНО (2026-10-30).** Все шаги `01`–`06` выполнены. Итог: `./gradlew build` — SUCCESS, **164 теста**, 0 провалов, 0 пропущенных.

Каталог **вне нумерации фаз** (`phase-NN`), в [`docs/INDEX.md`](../../docs/INDEX.md) как фаза ralph **не регистрируется** и ralph-loop **не запускает** его автоматически. Шаги выполняются **вручную**, последовательно, с прогоном `./gradlew build` после каждого шага.

## Зачем

Аудит фазы 03 нашёл дефекты качества, не влиявшие на работоспособность, но противоречащие [`docs/ENGINEERING.md`](../../docs/ENGINEERING.md):

1. **`new ObjectMapper()` вместо бина** (§3.2/§3.5). Два класса держали собственный статический `ObjectMapper`: `services/SessionArchiveService` и `web/OllamaTagsClient`. Это скрытая настройка — формат сериализации нельзя изменить централизованно.
2. **Дублирование настройки пулов** (§8). `storage/ReadDataSourceConfig` и `storage/WriterDataSourceConfig` отличались только именем пула, размером и `@Primary`; таймауты были скопированы дважды.
3. **INFO на рутинных операциях** (§3.6). `core/RetrievalService` логировал каждый вызов `@Tool`, `services/RawPersistService` — каждую сохранённую реплику. Уровень `INFO` предназначен для значимых событий, а не для каждого сообщения диалога; к тому же содержимое реплик в лог попадать не должно (ARCHITECTURE §24).
4. **Объявленная, но неиспользуемая зависимость.** `spring-ai-starter-tool-search-advisor` стоял в сборке с фазы 00 как задел Phase 19, но до Phase 19 не использовался ни одним классом.
5. **`@ConfigurationProperties` классом, а не `record`** (§3.3). `RemembrancerProperties` был изменяемым классом с сеттерами, хотя конфигурация после старта не меняется.
6. **Нечёткая формулировка про `@Builder`** (§4). Таблица Lombok предписывала `@Builder` для «сложных объектов/DTO», что провоцирует `@Builder` там, где достаточно `record`.

## Что НЕ является дефектом (задел, оставляем)

- Дублирование дефолтных промптов в коде и в `workspace/prompts/*.md` — осознанно (D-A3): файл правится пользователем, а инлайн-константа нужна, если файла нет.
- Оставшиеся `@Value` для инфраструктурных точечных значений (`I18nConfig` — локаль, конфиги пулов — размеры) — разрешено §3.3.
- Отсутствие `@Builder` в проекте — не пробел: DTO и value-объекты выражены `record`-ами.

## Шаги

Шаги строго последовательны. Формат файлов — как в `phases/phase-NN/step-MM-*.md`.

| Шаг | Файл | Содержание |
|---|---|---|
| 01 | [`step-01-objectmapper-bean.md`](step-01-objectmapper-bean.md) | `ObjectMapper` — бин `config/JacksonConfig`, инъекция вместо `new` |
| 02 | [`step-02-hikari-factory.md`](step-02-hikari-factory.md) | `storage/HikariPoolFactory` вместо дублирования настроек пулов |
| 03 | [`step-03-log-levels.md`](step-03-log-levels.md) | INFO→DEBUG в `RetrievalService` и `RawPersistService` |
| 04 | [`step-04-unused-dependency.md`](step-04-unused-dependency.md) | Удаление `spring-ai-starter-tool-search-advisor` (возврат — Phase 19) |
| 05 | [`step-05-properties-record.md`](step-05-properties-record.md) | `RemembrancerProperties` → `record` с `@DefaultValue` |
| 06 | [`step-06-engineering-lombok.md`](step-06-engineering-lombok.md) | Уточнение §4 `ENGINEERING.md` про `record`/`@Builder`/дефолты |

## Критерий завершения фазы

1. `./gradlew build` зелёный, включая ArchUnit.
2. В `src/main` нет `new ObjectMapper()`; `ObjectMapper` инжектится.
3. Настройки Hikari описаны в одном месте; оба бина сохранены, `@Primary` на writer-pool не потерян.
4. `RetrievalService` и `RawPersistService` не логируют рутинные операции на `INFO`.
5. `spring-ai-starter-tool-search-advisor` отсутствует в `build.gradle.kts` и `libs.versions.toml`; в `ROADMAP` Phase 19 записано требование вернуть зависимость.
6. `RemembrancerProperties` — `record`; дефолты заданы `@DefaultValue` в одном месте и не дублируются в `application.yml`.

## Что НЕ делается в этой фазе

- Изменение поведения: все шаги — рефакторинг без функциональных правок.
- Переписывание `@Value`-настроек пулов в `@ConfigurationProperties` (инфраструктурные точечные значения допустимы).
- Возврат `spring-ai-starter-tool-search-advisor` и подключение advisor'ов выбора инструментов — Phase 19.
- Эмбеддинг-роутер тем — `phases/phase-04-embedding-router`.
