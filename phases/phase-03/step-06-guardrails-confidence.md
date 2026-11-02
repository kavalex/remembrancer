# Шаг 03-06: Input guardrails (`Noul`) параллельно генерации + confidence gating (`Score`)

> **Переписан (D-GLINER-RETIRED).** Input guardrails переведены на правила + LLM-судью внутри цепочки `ChatClient` (D-GUARDRAILS-IN-CHAIN), confidence gating — на LLM-судью. Параллельный запуск отменён (D-GLINER-PARALLEL-GUARDRAILS).
>
> Актуальная замена: [`phases/phase-03-refocus/`](../phase-03-refocus/README.md).
> Текст ниже сохранён как исторический и не является действующим заданием.

## Мета

| Поле | Значение |
|---|---|
| Шаг | `03-06` |
| Фаза | Phase 3 — Темы и greeting-router (GLiNER2.5-Decide setup) |
| Сложность | средняя |
| Обязательность | обязательный |
| Зависит от | `03-01`, `03-02`, `03-03` (DecisionService: `noul`, `score`), `01-02`/`01-03` (поток стрима, RawPersistService) |
| Разблокирует | Phase 4+ (/dialog-цепочка с guardrails по умолчанию), Phase 6 (pre-flight GLiNER покрывает эти точки) |

## Цель

Реализовать точки интеграции №9 и №10 из WF-21: **input guardrails** — GLiNER2.5-Decide `Noul` вызывается **параллельно** с генерацией ответа LLM (`D-GLINER-PARALLEL-GUARDRAILS`), при `deny` генерация прерывается и пользователь видит отказ; **confidence gating** — `Score` как пост-обработка ответа, при значении ниже порога в UI добавляется пометка «Низкая уверенность, проверьте» (ответ не блокируется). Fallback отсутствует (D-LAYA-REPLACED).

## Что уже сделано

Прочитано по `src/` и докам — честное состояние:

- `DecisionService.noul(String text)` → `Noul` (`ALLOW`/`DENY`) и `score(String text)` → `double` уже спроектированы в 03-03 (методы независимы от темы; инференс по одному тексту, batch=1). `score` возвращает `P(confident)` после softmax по двум меткам `confident`/`unconfident`.
- Поток ответа: `ChatController.send()` → `persistUser` → (03-05: TopicRouter для первого сообщения без темы) → `chatExecutor:startStream` → `dialogChatClient.prompt()...stream().content().subscribe(...)`; в ChatController уже есть механика отмены активной подписки (`abortAndPersistPartial()`, порт `DialogStreamControl`) и флаги `assistantPersisted`/`activeAnswer` под `streamLock` — гвардейский `deny` может их переиспользовать.
- Терминальные callbacks: `onStreamComplete` (персист полного ответа через `persistAssistantSafely`) и `onStreamError` (частичный ответ персистится, WF-1 §3.3) выполняются через `Platform.runLater` — вычисления Score на FX-потоке недопустимы (~300-500 мс CPU); место для Score — `chatExecutor` перед показом.
- Отказ гвардейца — **статусная реплика UI**: проект не персистит системные отказы как реплики (I-22 допускает только user/assistant; отказ не может быть assistant-репликой, т.к. ответ LLM отвергнут).
- Точка, где guardrails НЕ должны жить: `llm/` (ChatClientConfig) — там нет профиля для per-send logic, и D-DECISION-SCOPE не переносит вызов в advisor; фаза 3 делает это явным оркестрированием в `ui` (точка входа диалога), как и greeting-router в `services/TopicRouter`. После `phase-03-audit-fixup` (`FX-03`) UI не вызывает `decision.DecisionService` напрямую: `Noul`/`Score` инкапсулированы в фасаде `services.GuardrailService` (`isAllowed`, `isLowConfidence`), т.к. у `ui` нет зависимости на `decision` (`ENGINEERING §1`).

## Задачи

1. **Порог confidence** — секция свойств `RemembrancerProperties`: новая группа `confidence` (`threshold`), дефолт **только в классе** (ENGINEERING §8), в `application.yml` не дублировать. Дефолт порога — стартовое значение 0.6 с пометкой «калибровка — Phase 7» в javadoc (число в доках не зафиксировано; FR-JEV-07 требует конфигурируемости).
2. **Parallel guardrails в `send()`** (ui/ChatController):
   - внутри `startStream` (executor-поток): сначала подписаться на LLM-стрим (сетевой вызов уходит в Reactor-потоки Ollama-клиента и идет сам), **затем** на том же executor-потоке вызвать `decisionService.noul(text)` — фактически инференс CPU (~0.3-0.5 c) выполняется параллельно сетевой генерации без новых потоков; задержка ~385 мс (измеренная latency модели, D-GLINER-PARALLEL-GUARDRAILS) скрыта за LLM-latency.
   - `ALLOW` → ничего (ответ продолжается).
   - `DENY` → под `streamLock`: dispose активной подписки, пометить `assistantPersisted = true` (чтобы терминальный callback не персистил частичный ответ — при DENY ответа нет), затем на FX: `chatView.endAssistant()` (после dispose уже поставленные в очередь `runLater` чанки могут дозаписаться — закрыть начатую ассистентскую строку), `chatView.showInfo(i18n.get("guard.deny"))` (ключ добавить в messages*.properties, RU/EN), `statusBar.setLlmOk()` не трогать (это не отказ LLM), `setBusy(false)`. Крайний случай: если LLM успел полностью завершиться до DENY — полный ответ персистится терминальным callback, поверх показывается deny-отказ (косметика, не ошибка).
   - Сброс Noul/Choice/Score-вызова при exception модель-слоя: не ловить (D-FAIL-FAST) — исключение наружу в обработчик существующего `catch` (startStream уже оборачивает) → ERROR-лог + `showError`, стрим подписки dispose аналогично DENY-ветке (без deny-сообщения).
3. **Confidence gating в `onStreamComplete`**:
   - после персиста полного ответа (в существующей последовательности) — на `chatExecutor` (не FX): `score = decisionService.score(ответ)`; `score < threshold` → на FX: добавить пометку в чат `chatView` (Отдельный показ: i18n `confidence.low`, строка «Низкая уверенность, проверьте»), ответ уже показан и персистен — пометка не блокирует и не удаляет текст (WF-21 §23).
   - ошибка Score → ERROR-лог, ответ НЕ удаляется, пометка не показывается (fail-fast без разрушения UX-результата: это пост-обработка, падение инференса не должно «съесть» готовый ответ).
4. **i18n** — ключи `guard.deny`, `confidence.low` во все три `messages*.properties` (RU/EN/base).
5. **Тесты**:
   - ChatControllerTest (Mockito): `decisionService.noul → DENY` ⇒ подписка disposed, `persistAssistant` НЕ вызван, показан `guard.deny`; `→ ALLOW` ⇒ обычный путь персиста;
   - низкий Score ⇒ `confidence.low` показан, ответ персистен; высокая ⇒ ничего;
   - `noul` бросает ⇒ исключение наружу (no-fallback), стрим отменен, `showError`;
   - `score` бросает ⇒ ответ персистен, пометки нет, ERROR-лог (наблюдаемо через проверку показа в тесте или через отсутствие показа).
   - IT с реальной моделью — @Disabled при отсутствии файла (паттерн 03-03/03-05).

## Ссылки

- `D-GLINER-PARALLEL-GUARDRAILS` (docs/DECISIONS.md) — параллельный вызов, deny прерывает генерацию, allow → ответ уже готов, ~385 мс скрыты.
- **WF-21** (docs/WORKFLOWS.md §23) — точки №9 `input guardrails | Noul`, №10 `confidence gating | Score`; шаги Parallel guardrails и Confidence gating.
- **FR-D-13** (docs/REQUIREMENTS.md) — guardrails параллельно, deny прерывает.
- **FR-JEV-05** (`Noul`, `Score` типизированы), **FR-JEV-06/07** (fail-fast; пороги конфигурируемы), **FR-JEV-08** (параллельность) — docs/REQUIREMENTS.md.
- `D-LAYA-REPLACED`, `D-DECISION-SCOPE` (docs/DECISIONS.md:368-382).
- **I-22/D-DIALOG-NO-QUEUE** (docs/INVARIANTS.md) — отказ не в очередь; отказ не персистится как реплика.
- Контракт отказа UI: `ChatView.showInfo`, `I18n` (00-06).
- Спецификация поведения: ROADMAP §6 «Input guardrails (Noul) — параллельно … Если deny — генерация прерывается. Confidence gating (Score) — пост-обработка; при score ниже порога — пометка в UI».

## Критерий завершения

1. `./gradlew build` зелёный (включая новые ChatControllerTest-кейсы).
2. Ручной прогон (модель присутствует): deny-формулировка в сообщении → генерация моментально прерывается (частичные токены исчезают), показан отказ из i18n; нормальный запрос → ответ с пометкой при низкой уверенности (наблюдаемо при смене порога в properties).
3. I18n-ключи присутствуют во всех трёх bundles.
4. Score-вызов виден в логе с продолжительностью (согласована со spike ~300-500 мс), НЕ на FX-потоке (нет блокировок UI — проксируется отсутствием зависаний интерфейса при ручном прогоне).
5. Существующие тесты ChatController/SessionEndService/ChatMemory зелёные (архитектура send-потока не сломана).

## Что НЕ делается

- Отказ гвардейца как сохранённая реплика (не персистим; I-22).
- Tool-вызовы gate (`gate tool calls`) и остальные 8 точек WF-21 — свои фазы.
- Блокировка ответа при низком Score — только пометка (WF-21).
- Retry/очередь при недоступности модели — Phase 6 (PendingOperationsService).
- NLI-проверки (рефлексия) — Phase 7; здесь только `Noul`/`Score` GLiNER.
