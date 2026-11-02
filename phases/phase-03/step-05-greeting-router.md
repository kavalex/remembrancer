# Шаг 03-05: Greeting-router — определение темы первого сообщения

> **Переписан (D-GLINER-RETIRED).** Greeting-router больше не использует GLiNER `Choice`: сейчас возвращается список активных тем, авто-выбор по эмбеддингам — Phase 4. Актуальная реализация — шаг 05 фазы переработки.
>
> Актуальная замена: [`phases/phase-03-refocus/`](../phase-03-refocus/README.md).
> Текст ниже сохранён как исторический и не является действующим заданием.

## Мета

| Поле | Значение |
|---|---|
| Шаг | `03-05` |
| Фаза | Phase 3 — Темы и greeting-router (GLiNER2.5-Decide setup) |
| Сложность | средняя |
| Обязательность | обязательный |
| Зависит от | `03-01`, `03-02`, `03-03` (DecisionService), `03-04` (TopicRepository) |
| Разблокирует | `03-07` (UI-выбор темы), `03-08` (команды) |

## Цель

Реализовать точку интеграции №1 (WF-21): **greeting-router** — при первом сообщении пользователя в сессии без темы определяется тема через GLiNER2.5-Decide `Choice`; привязка/кнопки/«Создать новую»/«Без темы» по порогам из WF-6. Работает по D-LAYA-REPLACED: недоступна модель — операция падает ERROR, fallback-а нет.

## Что уже сделано

Прочитано по `src/` и докам — честное состояние:

- `DecisionService.choose(String text, List<TopicCandidate> topics)` (03-03) возвращает `Choice` — отсортированный список `ChoiceOption(topicId, probability)`; **порогов внутри DecisionService нет** — их применяет вызывающий (так решён контракт 03-03).
- `topics`-схема существует (V1:17-25); `sessions.topic_id` — FK на `topics` (V1:34), `idx_sessions_topic` (V1:45). Привязка темы — это **UPDATE sessions.topic_id**.
- `TopicRepository` появится в 03-04: `findActive()`, `insert`, `findById`; дефолтные темы — из `application.yml` (FR-G-06, seeding в `StartupInitializer`).
- Именование: в проекте уже есть `services/GreetingService` — это **приветствие после сессии** (02-04), с greeting-router оно никак не связано. Роутер реализуется **новым компонентом** (`services/TopicRouter` — рабочее имя per ARCHITECTURE §21 (таблица точек), «greeting-router» → `Choice`; размещение в `services`, т.к. зависит от `storage.TopicRepository`, а у `core` нет `storage` — `ENGINEERING §1`, уточнено в `phase-03-audit-fixup`), имя `GreetingService` не переиспользуется.
- `ChatController.send()` — точка входа каждого сообщения; тема сессии на этом этапе нигде не выводится (заголовок — 03-07).
- Поведение при отказе учтено: если GLiNER/DecisionService падает, исключение обрабатывается как обычная ошибка LLM-вызова ChatController (ERROR + показ в чат), без очереди (I-22).

## Задачи

1. **`services/TopicRouter`** (`@Service`, конструкторная инжекция: `DecisionService`, `TopicRepository`, `RemembrancerProperties`). Метод: `TopicDecision route(String firstMessage, String currentTopicId)`:
   - если `currentTopicId != null` → вернуть `keepExisting` без инференса (WF-6 триггер «без заданной темы»);
   - `topics = topicRepository.findActive()` → `Choice choose(...)`;
   - применить пороги из свойств (см. п.2): `top-1 > autoThreshold` (строго) → `auto(topicId, displayName)`; иначе `NeedsSelection` с упорядоченным списком кандидатов для кнопок (топ-3 при `p ≥ listThreshold`, все темы при `p < listThreshold`), плюс спец-опции «Создать новую»/«Без темы» — их обработка UI-поверх (03-07), но контракт результата уже структура `TopicDecision` (запечатанный интерфейс: `KeepExisting(topicId)` / `AutoAssign(topicId, displayName)` / `NeedsSelection(options)`). Элементы `NeedsSelection` — `services.TopicChoice(topicId, displayName, probability)`, а не `decision.ChoiceOption`: `ui` не должен видеть `decision` (`ENGINEERING §1`, уточнено в `phase-03-audit-fixup`).
   - D-FAIL-FAST: ошибки инференса (`IllegalStateException`, `OrtException`) — не ловить, не превращать в «тема не найдена».
2. **Пороги** — в `RemembrancerProperties.Decision.GreetingRouter` (секция `remembrancer.decision.greeting-router`): `thresholdAuto = 0.7`, `thresholdList = 0.4` (FR-G-02, FR-JEV-07 конфигурируемы). Дефолты — **только** в классе свойств; в `application.yml` их не дублировать (ENGINEERING §3.3, §8, «одно место дефолта»; уточнено в `phase-03-audit-fixup` — блок `threshold-auto/threshold-list` из yml удалён).
3. **Интеграция в `ChatController.send()`**: до LLM-вызова (после `getOrCreateActiveAtomicId()`/`persistUser`): если сессия ещё без темы и это первое сообщение сессии → `topicRouter.route(...)` в `chatExecutor` (не FX-поток: ~300-500 мс). `AutoAssign` → `UPDATE sessions SET topic_id=?` (через `SessionRepository`, конструкторная инжекция репозитория допустима — тот же слой services); `NeedsSelection` → контракт для UI (03-07 строитель кнопок поверх `TopicDecision`); пока UI-обвязки нет — заголовок/temp-показ через `ChatView.showInfo`? НЕТ: services не форматирует UI — на этом шаге `NeedsSelection` **не блокирует** продолжение чата; отображение кнопок реализуется целиком в 03-07. Промежуточно (без 03-07) это NO-OP с INFO-логом выбора опций — допустимо, шаг 03-05 завершается и без UI.
   - Ожидание ответа инференса: **блокирует отправку** (send уже в executor-потоке) — стрим LLM стартует после роутинга; задержка ~0.3-0.5 c у первого сообщения допустима (latency известна из spike). Примечание (дизайн-решение, WF-6 не задаёт блокируемость): определение темы идёт до старта LLM-стрима, ручной выбор из `NeedsSelection` не блокирует отправку — кнопки 03-07 работают асинхронно.
4. **Привязка**: `SessionRepository` + метод `assignTopic(sessionId, topicId)` (`UPDATE sessions SET topic_id=? WHERE session_id=? AND ended_at IS NULL` — закрытая сессия не затрагивается). NULL («Без темы») — допустимо оставлять NULL (INDEX: topic_id = NULL допустим); «Создать новую» (INSERT topics + assign) — шаг 03-07/03-08 (UI-экшен/команда), здесь только контракт.
5. **Тесты** (Mockito unit, без ORT):
   - `route_keepExisting_noInference` (тема уже есть — `choose` не вызывается);
   - пороги: mocked `DecisionService` возвращает вероятности → `AutoAssign` (>0.7, строго), `NeedsSelection(top-3)` (0.4≤p≤0.7), `NeedsSelection(все темы)` (<0.4);
   - no-fallback: `DecisionService` бросает → исключение наружу (`assertThrows`), никаких swallow;
   - чек грани `p == 0.7` ровно → НЕ auto (строго «>») — зафиксировать в тесте факт.
   - IT-вариант с реальной моделью — @Disabled если файл модели отсутствует (паттерн 03-03).

## Ссылки

- **WF-6** (docs/WORKFLOWS.md §8, строки 303-345) — логические шаги 1-8, пороги, «Без темы», «Создать новую».
- **WF-21** (docs/WORKFLOWS.md §23) — распределение точек: `greeting-router | GLiNER2.5-Decide (Choice)`.
- **FR-D-06** — автоопределение темы, низкая уверенность → список; **FR-D-07** — тема в заголовке чата (03-07); **FR-G-02** — пороги 0.7/0.4 конфигурируемые; **FR-G-07** — недоступна → ERROR, no fallback.
- `D-LAYA-REPLACED`, `D-DECISION-SCOPE`, `D-GLINER-ONNX-SETUP`, `D-GLINER-PARALLEL-GUARDRAILS` (docs/DECISIONS.md).
- `ARCHITECTURE.md §21` — таблица точек WF-21; `INDEX.md` строка 03-05.
- Spike 00/08 Spike 1 факты latency (S=64 → ~385 мс) — обоснование executor-вызова.
- Спецификация порогов: ROADMAP §6 «Пороги: авто 0.7, показать список 0.4».

## Критерий завершения

1. `./gradlew build` зелёный.
2. Unit-тесты пороговых веток зелёные (включая границу 0.7 «строго больше»).
3. Ручной запуск (модель присутствует): первое сообщение в новой сессии с высокой уверенностью → `sessions.topic_id` проставлен (проверка SELECT), лог маршрутизации; с низкой уверенностью → INFO-лог с кандидатами, чат работает (кнопки — 03-07).
4. GLiNER-модель отсутствует (sim: подложить из yml неверный путь) → отправка первого сообщения падает с ERROR в логе/UI-ошибке чата, без fallback-ответа LLM (FR-G-07).
5. Существующий `GreetingService` (after-session) не затронут; его тесты зелёные.

## Что НЕ делается

- Кнопки выбора темы в UI, обработка «Создать новую»/«Без темы» действий — `03-07`.
- Команды `/topic`, `/topics` — `03-08`.
- Заголовок чата с темой — `03-07`.
- Context-guardrails `Noul` и confidence gating `Score` — `03-06`.
- Кэш эмбеддингов темы (`topics.embedding`) и retrieval — Phase 4.
