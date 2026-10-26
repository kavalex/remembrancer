# Шаг FX-02: Перенос TopicRouter в `services` + тип `TopicChoice`

> Фаза **phase-03-audit-fixup**, шаг `02`. Ручной запуск.

## Мета

| Поле | Значение |
|---|---|
| Шаг | `FX-02` |
| Фаза | Phase 03 — Audit Fixup |
| Сложность | средняя |
| Обязательность | обязательный |
| Зависит от | `FX-01` (Decision-слой в `decision/`) |
| Разблокирует | `FX-03` (фасад guardrails), `FX-10` (разделение `ChatController`) |

## Цель

Убрать **единственное** нарушение матрицы слоёв в проекте: `core/TopicRouter` импортирует `storage` (`TopicRepository`, `TopicRow`), тогда как у `core` нет зависимости на `storage` (`ENGINEERING §1`). `TopicRouter` — это оркестрация (БД + DecisionService + пороги из свойств), её место в `services`.

Перенос в `services` вскрывает второе ограничение: у `services` **нет** зависимости на `core`. Поэтому вместе с роутером переезжает и его контракт-результат `TopicDecision`. И третье: тип `ChoiceOption` теперь живёт в `decision` (`FX-01`), а `ui` не видит `decision` — значит контракт `NeedsSelection`, потребляемый UI, не должен экспонировать `decision.ChoiceOption`. Вводим `services.TopicChoice(topicId, displayName, probability)`.

## Что уже сделано (честное состояние)

- `core/TopicRouter.java` — `@Service @Slf4j @RequiredArgsConstructor`; поля `DecisionService`, `TopicRepository`, `RemembrancerProperties`; метод `route(firstMessage, currentTopicId)`; константа `TOP_CANDIDATES=3`; пороги читаются из `properties.getDecision().getGreetingRouter()`; граница авто-выбора строго `>` (`p == 0.7` → `NeedsSelection`), список — `p >= listThreshold`, топ-3, при пустом — все кандидаты.
- `core/TopicDecision.java` — `sealed interface` с `KeepExisting(topicId)`, `AutoAssign(topicId, probability)`, `NeedsSelection(List<ChoiceOption>)`; компактный конструктор `NeedsSelection` делает `List.copyOf`.
- Потребитель `core.TopicRouter`/`core.TopicDecision` в `src/main` — **только** `ui/ChatController.java`; в тестах — `ui/ChatControllerTest.java` (импорт) и `core/TopicRouterTest.java` (прямое использование).
- `ui/ChatView.java` импортирует `core.ChoiceOption` — это ровно тот путь, который порождает `ui→decision`, если `ChoiceOption` уедет в `decision`.
- `ChatController.applyTopicDecision(...)` строит UI-опции в цикле по `needs.options()` и вызывает `chatView.showTopicChoice(List<TopicOption>)`; `TopicOption` (`ui/`) уже есть и служит UI-моделью кандидата.

## Задачи

1. **Переместить** `git mv core/TopicRouter.java services/TopicRouter.java`, сменить пакет на `kavalex.remembrancer.services`; импорты: `decision.DecisionService`, `decision.TopicCandidate`, `decision.Choice`, `storage.TopicRepository`, `storage.TopicRow`, `properties.RemembrancerProperties`.
2. **Переместить** `git mv core/TopicDecision.java services/TopicDecision.java`, сменить пакет.
3. **Новый `services/TopicChoice.java`** — `record TopicChoice(String topicId, String displayName, double probability)`, компактный конструктор с `Objects.requireNonNull(topicId)`; javadoc: «UI-модель кандидата темы; не экспонирует `decision.ChoiceOption`, т.к. `ui` не видит `decision`».
4. **Изменить контракт** `TopicDecision.NeedsSelection(List<TopicChoice> options)` вместо `List<ChoiceOption>`.
5. **Обогатить роутер display_name.** `TopicRouter.route(...)` уже читает `topicRepository.findActive()` → `Map<topicId, TopicRow>` (или `displayName`), поэтому в `AutoAssign`/`NeedsSelection` кладём `displayName` из строки темы; `AutoAssign(topicId, displayName, probability)` — добавить `displayName`, чтобы UI не делал повторный `findById` только ради заголовка.
6. **Переписать `DecisionService.choose`→`TopicChoice` в `TopicRouter`** без изменения логики порогов: `best = choice.options().get(0)`; сравнение `best.probability() > autoThreshold` (строго); фильтр `p >= listThreshold`, лимит `TOP_CANDIDATES`, при пустом — все.
7. **Переключить потребителей:**
   - `ui/ChatController.java` — `core.TopicRouter` → `services.TopicRouter`, `core.TopicDecision` → `services.TopicDecision`; в `applyTopicDecision` строить `TopicOption` напрямую из `TopicChoice` (без `findById` для displayName); убрать ветку «offerTopicSelection + второй проход циклом» — остаётся **один** путь построения опций (детально — `FX-08`/`FX-10`);
   - `ui/ChatView.java` — убрать импорт `core.ChoiceOption`; `showTopicChoice(List<TopicOption>)` уже принимает `ui.TopicOption` и не меняется;
   - `ui/TopicOption.java` — метод `fromChoice(List<core.ChoiceOption>)` либо удалить (он мёртв, `FX-08`), либо переориентировать на `TopicChoice`; в этом шаге достаточно **не оставлять** ссылку на `core.ChoiceOption`.
8. **Переместить тесты:** `core/TopicRouterTest.java` → `services/TopicRouterTest.java`; обновить package, импорты, mock `DecisionService` (теперь `decision.DecisionService`), ожидания — на `TopicChoice`/новую сигнатуру `AutoAssign`.
   - Граничные тесты сохранить **как есть по смыслу**: `p == 0.7` → `NeedsSelection`; `0.4 ≤ p ≤ 0.7` → топ-3; `p < 0.4` → все темы; тема уже есть → `KeepExisting` без вызова `choose`; исключение из `DecisionService` → наружу без swallow.
9. **Поддержать временную совместимость.** `TopicRouter` теперь в `services` и видит `decision`, поэтому его конструктор (`DecisionService`, `TopicRepository`, `RemembrancerProperties`) не меняется по составу — но `ui` больше не инжектит `DecisionService` в этом шаге (это `FX-03`). Если `ChatController` ещё держит `DecisionService` для confidence gating, оставить поле до `FX-03`.

## Ссылки

- `ENGINEERING.md §1` (порты объявляются в потребляющем слое; имена `<X>Service`/`<X>Repository`), `§2`, `§8`.
- `ARCHITECTURE.md §21` (таблица точек: «greeting-router» → `Choice`), `§2`.
- `docs/DECISIONS.md`: `D-DECISION-SCOPE`, `D-CONCURRENCY`, `D-FAIL-FAST`.
- ralph-отклонение `03/05` п.4 (роутинг не блокирует генерацию; ошибка → `topic.route.error`, ответ всё равно генерируется).
- Спека `phases/phase-03/step-05-greeting-router.md`.

## Критерий завершения

1. `./gradlew build` зелёный; `core/TopicRouter.java` и `core/TopicDecision.java` отсутствуют.
2. Нет ни одного импорта `storage.*` в пакете `core`.
3. `ui` не импортирует `decision.*`; `NeedsSelection` несёт `List<TopicChoice>`.
4. `TopicRouterTest` зелёный из `services/`; семантика порогов (в т.ч. граница `p == 0.7`) подтверждена.
5. В `applyTopicDecision` — одна ветка построения UI-опций (без дублирующего `offerTopicSelection`-прохода).

## Что НЕ делается

- `GuardrailService` и отказ `ui` от `DecisionService` целиком — `FX-03`.
- Удаление мёртвого UI-кластера и i18n-ключей — `FX-08`.
- Разделение `ChatController` — `FX-10`.
- Изменение порогов или их размещения в конфигурации — `FX-05`.
