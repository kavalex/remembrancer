# Шаг FX-04: Правила ArchUnit и их слепые зоны

> Фаза **phase-03-audit-fixup**, шаг `04`. Ручной запуск.

## Мета

| Поле | Значение |
|---|---|
| Шаг | `FX-04` |
| Фаза | Phase 03 — Audit Fixup |
| Сложность | средняя |
| Обязательность | обязательный |
| Зависит от | `FX-01`, `FX-02`, `FX-03` (переносы уже сделаны — иначе новые правила красные) |
| Разблокирует | — (механизм контроля для всех последующих фаз) |

## Цель

Дополнить набор статических правил `ArchitectureTest` так, чтобы два нарушения фазы 03 (`core→storage`, `ui→decision`) стали **невоспроизводимыми**, а проверка «нет `new Executors`» перестала быть слепой.

## Что уже сделано (честное состояние)

Файл `src/test/java/kavalex/remembrancer/ArchitectureTest.java` (102 строки), 6 правил:

| Правило | Проверяет |
|---|---|
| `uiDoesNotDependOnStorage` | `..ui..` → `..storage..` |
| `servicesDoesNotDependOnUi` | `..services..` → `..ui..` |
| `llmDoesNotDependOnCore` | `..llm..` → `..core..` |
| `noCyclesBetweenPackages` | нет циклов между срезами `kavalex.remembrancer.(*)..` |
| `noNewExecutors` | вызовы `java.util.concurrent.Executors.new*` |
| `noSystemOutOrErr` | `java.io.PrintStream.print/println` |

Из матрицы `ENGINEERING §1` **не покрыто**:
- `core` не должен зависеть от `storage` (именно это нарушал `core/TopicRouter`);
- `ui` не должен зависеть от `decision` (появилось бы после `FX-01`, если бы фасад `FX-03` не был сделан);
- `services` не должен зависеть от `core` (инвариант, который «вынудил» `FX-02`; полезно закрепить, чтобы будущие изменения `services` не потянули `core`);
- `storage` не должен зависеть ни от чего, кроме JDBC-драйверов и `config`.

**Слепая зона `noNewExecutors` — подтверждена прогоном и локализована.** Правило ловит `Executors.new*` через `call.getTarget().getOwner().getName()`. В `config/ExecutorConfig.java:36` присутствует `Executors.newSingleThreadScheduledExecutor(runnable -> {...})`, однако `./gradlew test --tests ArchitectureTest --rerun-tasks` даёт `tests=6, failures=0, errors=0` — правило **не** срабатывает на этот вызов.

**Точная причина (установлена диагностическими прогонами).** Форма `noClasses().should(customArchCondition)` с кастомным условием, эмитящим `SimpleConditionEvent.violated(...)` **только при совпадении**, в текущей версии ArchUnit **всегда зелёная** — даже синтетическое условие, нарушающее для *каждого* класса, даёт `violations=[]`. При этом `classes().should(customCondition)` ловит тот же вызов корректно (`ExecutorConfig calls Executors.newSingleThreadScheduledExecutor`). Вывод: кастомные правила нужно применять через `classes().should(condition)`, а не `noClasses().should(condition)`.

**Вторая находка (при добавлении `storageDependsOnlyOnConfigAndJdbc`).** Шаблон пакета вида `..core..` захватывает не только `kavalex.remembrancer.core`, но и `org.springframework.jdbc.core` (Librarynote - зависимость `JdbcTemplate` виднеется как `storage → ..core..`). Поэтому во всех правилах шаблоны слоёв задаются от корня: `kavalex.remembrancer.core..`, `kavalex.remembrancer.storage..` и т.д.

**Следствие (FX-09 приведения в соответствие).** После починки правило `noNewExecutors` **красное** на реальном `ExecutorConfig` — это ожидаемое нарушение, которое по плану устраняется в `FX-06`. Чтобы сборка оставалась зелёной после каждого шага, фикс `ExecutorConfig` (`Executors.newSingleThreadScheduledExecutor` → Spring `ThreadPoolTaskScheduler`) и переход потребителя `SessionEndService` на `TaskScheduler.scheduleWithFixedDelay(Runnable, Duration)` подтянуты сюда; `FX-06` тогда покрывает только Lombok и аудит прочих ресурсов.


## Задачи

1. **Добавить правило `coreDoesNotDependOnStorage`** по образцу `uiDoesNotDependOnStorage`:
   `noClasses().that().resideInAPackage("..core..").should().dependOnClassesThat().resideInAPackage("..storage..")`.
2. **Добавить правило `uiDoesNotDependOnDecision`**:
   `noClasses().that().resideInAPackage("..ui..").should().dependOnClassesThat().resideInAPackage("..decision..")`.
3. **Добавить правило `servicesDoesNotDependOnCore`**:
   `noClasses().that().resideInAPackage("..services..").should().dependOnClassesThat().resideInAPackage("..core..")`.
4. **Добавить правило `storageDependsOnlyOnConfigAndJdbc`** (закрепить узость слоя): допустимые зависимости `storage` — `..config..`, `java..`, `javax..`,`jakarta..`, `org.springframework..`, `org.sqlite..`, и внешние библиотеки. Практичная формулировка: запретить `storage → {ui, services, core, decision, llm, nli, tasks, media, voice, web, external}` (перечислить через `noClasses().that().resideInAPackage("..storage..").should().dependOnClassesThat().resideInAnyPackage(...)`).
5. **Починить `noNewExecutors`.** Причина слепоты установлена: форма `noClasses().should(customCondition)` не работает с кастомным условием (даже «всегда-нарушающее» даёт `violations=[]`). Использовать `classes().should(condition)`; внутри проверять `call.getTarget().getOwner().isEquivalentTo(java.util.concurrent.Executors.class)` и `getName().startsWith("new")`.
   - **Обязательно**: добавить тест-«канарейку» на синтетическом классе (`SyntheticExecutorsUser`), доказывающий, что правило ловит `Executors.newSingleThreadScheduledExecutor`; факт подтверждён прогоном, а не предположен.
6. **Проверить `noSystemOutOrErr`** на ту же слепоту: перевести на `classes().should(condition)` и добавить канарейку `SyntheticSystemOutUser` (`System.err.println`).
7. **Задать шаблоны пакетов от корня** (`kavalex.remembrancer.core..` и т.д.), чтобы `..core..` не захватывал `org.springframework.jdbc.core`.
8. **Комментарии-обоснования.** У правил, добавленных по факту найденных нарушений, указать ссылку на шаг (`FX-04`) и на пункт `ENGINEERING §1`.

## Ссылки

- `ENGINEERING.md §1` (матрица слоёв и запреты), `§7.2` (ArchUnit обязан покрывать направления слоёв и запрет `ExecutorService` без закрытия), `§7` smoke-grep.
- `ARCHITECTURE.md §20` (раскладка пакетов), `§2`.
- Существующий набор правил — `src/test/java/kavalex/remembrancer/ArchitectureTest.java`.

## Критерий завершения

1. `./gradlew test --tests ArchitectureTest` зелёный с **десятью** правилами (6 существующих + 4 новых) — при условии, что `FX-01..FX-03` выполнены.
2. Доказано (тестом), что правило `noNewExecutors` срабатывает на реальном `Executors.newSingleThreadScheduledExecutor` — до `FX-06` (ожидаемо красное, затем зелёное) либо на синтетическом образце.
3. `./gradlew build` зелёный.
4. Если добавление любого правила выявляет новое нарушение — оно фиксируется в `ralph/BLOCKED.md` или отдельным шагом, но **не** глушится исключением из правила.

## Что НЕ делается

- Устранение самого `Executors.newSingleThreadScheduledExecutor` — `FX-06` (правило здесь только фиксирует инвариант).
- Правила про экспозицию вендорных типов как бинов (`org.sqlite.*`, `ai.onnxruntime.*`) — ценны, но требуют согласования формулировки и выходят за рамки аудита фазы 03; вынести отдельным предложением.
- Правка самих переносов — `FX-01..FX-03`.
