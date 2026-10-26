# Шаг FX-08: Удаление мёртвого кода фазы 03

> Фаза **phase-03-audit-fixup**, шаг `08`. Ручной запуск.

## Мета

| Поле | Значение |
|---|---|
| Шаг | `FX-08` |
| Фаза | Phase 03 — Audit Fixup |
| Сложность | низкая |
| Обязательность | обязательный |
| Зависит от | `FX-02` (`NeedsSelection` несёт `TopicChoice`), `FX-03` (фасад) |
| Разблокирует | `FX-10` (разделение `ChatController` — чище без мёртвых ветвей) |

## Цель

Удалить код, который **точно мёртв** — то есть не имеет вызовов, не заявлен как hook будущей фазы и логически вытеснен реализацией 03-07. Это снижает когнитивную нагрузку и убирает двойной путь выбора темы в UI.

**Разграничение (зафиксировать явно):** `spring-ai-starter-tool-search-advisor` и advisor'ы `ToolSearchToolCallingAdvisor`/`ToolCallingAdvisor`/`ToolExecutionEligibilityChecker` — **НЕ** мёртвый код, а задел фазы 19 (`docs/INDEX.md`). Их **не удалять**.

## Что уже сделано (честное состояние)

**Мёртвый UI-кластер (вытеснен `showTopicChoice`/`setTopicHeader` из 03-07):**

| Элемент | Файл:строка | Почему мёртв |
|---|---|---|
| `onTopicSelectionRequest(Consumer<List<ChoiceOption>>)` | `ui/ChatView:281` | **ноль** вызовов → поле `topicSelectionAction` не присваивается |
| поле `topicSelectionAction` | `ui/ChatView:41` | присваивается только из `onTopicSelectionRequest` |
| `offerTopicSelection(List<ChoiceOption>)` | `ui/ChatView:300` | вызывается из `ChatController:322`, но ветка `if (topicSelectionAction != null)` недостижима → всегда ветка-заглушка `showInfo` |
| `setTopic(String)` (строка «Тема: …» через `topic.assigned`) | `ui/ChatView:194` | вытеснен `setTopicHeader`; ещё вызывается из `ChatController:315` |
| `TopicOption.fromChoice(List<core.ChoiceOption>)` | `ui/TopicOption:6` | ноль вызовов, не объявлен как hook |
| i18n `topic.assigned` | все 3 бандла, строка 46 | используется только `setTopic` |
| i18n `topic.selection.pending` | все 3 бандла, строка 47 | используется только `offerTopicSelection` |
| i18n `topic.selection.unavailable` | все 3 бандла, строка 48 | используется только `offerTopicSelection` |

**Историческая справка:** `offerTopicSelection`/`onTopicSelectionRequest` создавались в 03-05 как *точка подключения* будущих кнопок 03-07 (ralph/DECISIONS `03/05` п.3), однако 03-07 реализовал их через `showTopicChoice`+`setTopicHeader`; таким образом заявленный «hook» исполнен **другим** кодом и стал избыточным.

## Задачи

1. **`ui/ChatController.applyTopicDecision(...)`** — оставить **один** путь построения опций: напрямую из `services.TopicChoice` (`FX-02`) → `ui.TopicOption` → `chatView.showTopicChoice(...)`. Убрать вызов `chatView.offerTopicSelection(needs.options())` и последующий цикл с `findById.ifPresentOrElse`.
2. **`ui/ChatController` (ветка `AutoAssign`)** — убрать `chatView.setTopic(auto.topicId())` (legacy-строка); заголовок ставит `setTopicHeader(auto.displayName())` (после `FX-02` `AutoAssign` несёт `displayName`).
3. **`ui/ChatView`** — удалить `onTopicSelectionRequest`, `offerTopicSelection`, поле `topicSelectionAction`, `setTopic(String)`; вычистить осиротевшие импорты (`Consumer`, `core.ChoiceOption`).
4. **`ui/TopicOption`** — удалить мёртвый `fromChoice(...)`.
5. **i18n** — удалить ключи `topic.assigned`, `topic.selection.pending`, `topic.selection.unavailable` из `messages.properties`, `messages_ru.properties`, `messages_en.properties` (строки 46-48 в каждом). Убедиться, что `topic.route.error` (строка 49) **остаётся** — он используется `ChatController.routeTopic`.
6. **Проверка обратного направления:** grep по репозиторию на каждый удаляемый идентификатор и ключ — ноль вхождений в `src/main`; тесты на них ссылаться не должны (иначе обновить тесты, а не сохранять код).
7. **Не трогать**: `ui/TopicOption` как тип (используется `showTopicChoice`), `ChatView.showTopicChoice`/`setTopicHeader`/`hideTopicChoice`, i18n `topic.header*`/`topic.tree.title`/`topic.choice.*`/`topic.create.*`/`command.unknown`/`topic.command.*`/`session.command.new`/`guard.deny`/`confidence.low`.

## Ссылки

- `ENGINEERING.md §8` (антипаттерны), `§9` (уборка затронутого кода).
- ralph/DECISIONS `03/05` п.3 (stub как точка подключения), `03/07` (реальная реализация кнопок).
- `ui/ChatView.java` (:41, :194, :281, :300), `ui/TopicOption.java`, `ui/ChatController.java` (:315, :321-331).
- `docs/INDEX.md` (фаза 19 — задел, не удалять).

## Критерий завершения

1. `./gradlew build` зелёный.
2. Указанные методы/поля/ключи удалены; zero-references подтверждён grep'ом.
3. В `applyTopicDecision` — единственный путь построения опций.
4. UI-поведение выбора темы не изменилось (заголовок, кнопки, «Создать новую», «Без темы» работают как в 03-07).
5. Задел фазы 19 (ToolSearch advisor и зависимость) **не** затронут.

## Что НЕ делается

- Удаление зависимости `spring-ai-starter-tool-search-advisor` и advisor-классов — фаза 19.
- Разделение `ChatController` — `FX-10`.
- Изменение дизайна UI-выбора темы.

## Выполнено (журнал)

- **`ui/ChatView`** — удалён `setTopic(String)` (legacy-строка `topic.assigned`); метод `setTopicHeader(String)` остаётся. Кластер `onTopicSelectionRequest`/`offerTopicSelection`/поле `topicSelectionAction` был удалён ранее — в `FX-02` (он был последним носителем `ui→decision`), поэтому здесь повторно не трогался.
- **`ui/TopicOption.fromChoice(...)`** — удалён в `FX-02` (ссылался на `decision.ChoiceOption`); в этом шаге подтверждено отсутствие.
- **`ui/ChatController.applyTopicDecision`** — единственный путь построения опций из `services.TopicChoice`; вызовы `offerTopicSelection` и цикл `findById` отсутствуют (сделано в `FX-02`). Ветка `AutoAssign` использует `setTopicHeader(auto.displayName())` без `setTopic(...)` (сделано в `FX-02`).
- **i18n** — ключи `topic.assigned`, `topic.selection.pending`, `topic.selection.unavailable` удалены из `messages.properties`, `messages_ru.properties`, `messages_en.properties`; `topic.route.error` сохранён.
- **Задел фазы 19 не затронут**: `spring-ai-starter-tool-search-advisor` и advisor-классы оставлены.

**Проверка:** grep по `src` на `setTopic(|topic.assigned|topic.selection.|fromChoice|offerTopicSelection|onTopicSelectionRequest|topicSelectionAction` → 0 вхождений. `./gradlew build` → BUILD SUCCESSFUL; сводка тестов **tests=205 failures=0 errors=0 skipped=9**.
