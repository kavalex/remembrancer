# Шаг FX-01: Перенос Decision-слоя в пакет `decision`

> Фаза **phase-03-audit-fixup**, шаг `01`. Не входит в нумерацию `NN-MM`, запускается вручную.

## Мета

| Поле | Значение |
|---|---|
| Шаг | `FX-01` |
| Фаза | Phase 03 — Audit Fixup |
| Сложность | средняя |
| Обязательность | обязательный |
| Зависит от | фазы 03 завершены (`step 03-08`) |
| Разблокирует | `FX-02` (перенос `TopicRouter`), `FX-03` (фасад guardrails) |

## Цель

Устранить корневую причину каскада нарушений слоёв. По `ENGINEERING §1` у `core` **нет** зависимости на `storage`, а у `services` — **нет** зависимости на `core`. Первый шаг каскада — вынести Decision-возможности (инференс GLiNER2.5-Decide и его value-объекты) из `core/` в предназначенный для них пакет `decision/` (`ARCHITECTURE §20`).

Пакет `decision/` уже существует (`DecisionModel`, `DecisionTokenizer`) и **не должен** зависеть от `core` — переносимые классы не должны потянуть `core` обратно.

## Что уже сделано (честное состояние)

- `core/DecisionService.java:3-4` импортирует `kavalex.remembrancer.decision.DecisionModel` и `DecisionTokenizer` — то есть `core → decision` уже есть, а обратного (`decision → core`) нет.
- Единственный потребитель `core.DecisionService` — `ui/ChatController.java`. Единственный потребитель `core.Noul` — тоже `ui/ChatController.java`.
- `DecisionServiceTest` (`src/test/java/kavalex/remembrancer/core/DecisionServiceTest.java:278`) проверяет наличие исходников по **литеральному пути** `src/main/java/kavalex/remembrancer/core/DecisionService.java` — путь придётся поправить.
- `DecisionPromptGoldenTest` (`src/test/java/kavalex/remembrancer/decision/DecisionPromptGoldenTest.java:5-6`) импортирует `core.GlinerPrompt` и `core.LogitConverters`.
- `core.Choice`, `core.ChoiceOption`, `core.TopicCandidate` используются: `Choice` — никем в `src/main`; `ChoiceOption` — `ui/ChatView.java`; `TopicCandidate` — никем в `src/main` (только тесты).
- Пакет `decision/` сейчас не содержит ни одного `kavalex.remembrancer.core.*` импорта — это надо сохранить.

## Задачи

1. **Переместить классы** (git mv, не копирование) `core/` → `decision/`:
   - `DecisionService.java` — контракт-центр Decision-слоя (`choose` / `score` / `noul`);
   - `GlinerPrompt.java` — чистый построитель промпта ([P]/[L]/[DESCRIPTION], [SEP_STRUCT]/[SEP_TEXT]);
   - `LogitConverters.java` — чистые функции softmax / toChoice / toNoul;
   - `Choice.java`, `ChoiceOption.java` — value-объекты результата `Choice`;
   - `Noul.java` — enum `ALLOW`/`DENY`;
   - `TopicCandidate.java` — вход `choose(...)`.
   Обновить `package kavalex.remembrancer.core;` → `package kavalex.remembrancer.decision;` в каждом файле.
2. **НЕ переносить** `RetrievalService` и `TopicRouter` — у них другой шаг/назначение:
   - `RetrievalService` **остаётся в `core`**: он зависит от `llm.DialogToolProvider` (маркер) и `services.Summary*`, что для `core` разрешено.
   - `TopicRouter` и `TopicDecision` переносятся в `services` шагом `FX-02` (из-за зависимости на `storage`).
3. **Обновить импорты** во всех потребителях:
   - `src/main/java/kavalex/remembrancer/ui/ChatController.java` — `core.DecisionService` → `decision.DecisionService`, `core.Noul` → `decision.Noul`, `core.ChoiceOption` → `decision.ChoiceOption`;
   - `src/main/java/kavalex/remembrancer/ui/ChatView.java` — `core.ChoiceOption` → `decision.ChoiceOption`;
   - `src/main/java/kavalex/remembrancer/core/TopicRouter.java` — `core.DecisionService`/`core.TopicCandidate`/`core.Choice`/`core.ChoiceOption` → `decision.*` (сам `TopicRouter` поедет в `FX-02`, но импорты чиним уже здесь);
   - `src/main/java/kavalex/remembrancer/core/TopicDecision.java` — `ChoiceOption` из `decision`;
   - `src/test/.../ui/ChatControllerTest.java` — `core.DecisionService` → `decision.DecisionService`.
4. **Переместить тесты** вместе с кодом: `core/{DecisionServiceTest,DecisionServiceIT,GlinerPromptTest,LogitConvertersTest}.java` → `decision/`; обновить их `package` и импорты.
   - В `DecisionServiceTest` поправить **литеральный путь** к исходнику (`.../core/DecisionService.java` → `.../decision/DecisionService.java`).
   - В `DecisionPromptGoldenTest` обновить импорты `core.GlinerPrompt`/`core.LogitConverters` → `decision.*`.
5. **Проверить изоляцию вендорных типов** (`ENGINEERING §1`): после переноса ни `decision.DecisionService`, ни `decision.DecisionModel` не должны быть `public`-API, экспортирующим `ai.onnxruntime.*`. Инференс-метод `DecisionModel` остаётся package-private, как сейчас.

## Ссылки

- `ENGINEERING.md §1` (матрица слоёв), `§2` (пакеты), `§3.2` (стереотипы).
- `ARCHITECTURE.md §20` (`decision/` в раскладке пакетов), `§11` (Decision-слой, `DecisionService` — три метода).
- `docs/DECISIONS.md`: `D-DECISION-SCOPE`.
- Спека точки интеграции — `phases/phase-03/step-03-decision-service.md`.

## Критерий завершения

1. `./gradlew build` зелёный.
2. Каталог `core/` больше не содержит Decision-классов; в `decision/` нет импортов `kavalex.remembrancer.core.*`.
3. Все ранее зелёные тесты Decision-слоя проходят из нового пакета; golden-тест промпта не затронут по существу.
4. Границы слоёв не сломаны: `decision` не импортирует ни `core`, ни `services`, ни `storage`.

## Что НЕ делается

- Перенос `TopicRouter`/`TopicDecision` в `services` — `FX-02`.
- Введение фасада `GuardrailService` — `FX-03`.
- Правка правил ArchUnit — `FX-04`.
- Любые изменения логики `DecisionService`, порогов, формата промпта — фаза 03 зафиксирована, здесь только смена пакета и импортов.
