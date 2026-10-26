# Шаг FX-03: Фасад `services.GuardrailService`

> Фаза **phase-03-audit-fixup**, шаг `03`. Ручной запуск.

## Мета

| Поле | Значение |
|---|---|
| Шаг | `FX-03` |
| Фаза | Phase 03 — Audit Fixup |
| Сложность | средняя |
| Обязательность | обязательный |
| Зависит от | `FX-01` (DecisionService в `decision/`), `FX-02` (`TopicRouter` в `services/`) |
| Разблокирует | `FX-04` (правило ArchUnit `ui↛decision`), `FX-10` |

## Цель

После `FX-01` `DecisionService` живёт в `decision/`, но его напрямую использует `ui/ChatController.java` — а у `ui` нет зависимости на `decision` (`ENGINEERING §1`). Нужен фасад в слое `services` (у `services` есть и `decision`, и он доступен для `ui`): `GuardrailService` инкапсулирует две оставшиеся точки Decision-слоя — **input guardrails (Noul)** и **confidence gating (Score)** — и отдаёт UI простые вердикты без `decision`-типов.

Имя — `<X>Service` по `§1`; интерфейс-порт здесь не вводим (альтернативной реализации нет, в отличие от `TopicRepository`).

## Что уже сделано (честное состояние)

- `ui/ChatController.runInputGuardrail(...)` вызывает `decisionService.noul(text)` и смотрит на `core.Noul` (после `FX-01` — `decision.Noul`) `DENY`; при `DENY` — гасит подписку, помечает `assistantPersisted=true`, `endAssistant()` + `showInfo('guard.deny')`; при исключении — логирует, гасит подписку, показывает ошибку и **пробрасывает** исключение (`D-FAIL-FAST`, `D-GLINER-PARALLEL-GUARDRAILS`).
- `ui/ChatController.applyConfidenceGating(answer)` вызывает `decisionService.score(answer)` и сравнивает с `properties.getConfidence().getThreshold()`; ниже порога — `showInfo('confidence.low')`; ошибка — только лог, ответ сохраняется.
- `DecisionService.noul(...)` → `Noul` (`ALLOW`/`DENY`, `argmax`, ничья → `ALLOW`); `DecisionService.score(...)` → `double` (P(confident)). Порог внутри сервиса **не применяется** (контракт 03-03: пороги — у вызывающего).
- Пакет `services/` пока **не** импортирует `kavalex.remembrancer.decision.*` ни в одном файле.

## Задачи

1. **Новый `services/GuardrailService.java`** — `@Service @Slf4j @RequiredArgsConstructor`; поля `DecisionService decisionService` (`decision`) и `RemembrancerProperties properties`.
   - `public boolean isAllowed(String text)` → `decisionService.noul(text) == Noul.ALLOW`. Исключения инференса **не** ловятся (fail-fast остаётся у вызывающего).
   - `public ConfidenceScore confidence(String answer)` — новый вложенный тип или отдельный `record` в `services` с двумя значениями: `double score` и `boolean belowThreshold`. Порог берётся из `properties.getConfidence().getThreshold()` **внутри сервиса** — это убирает знание о конфигурации из UI.
   - Альтернатива (проще): метод `public boolean isLowConfidence(String answer)` — тогда UI не видит даже числа; лог `INFO` со значением — внутри сервиса. Порог по-прежнему в одном месте.
2. **Выбрать представление вердикта.** Зафиксировать один из двух вариантов и отразить в javadoc:
   - (A) `isAllowed(text)` + `isLowConfidence(answer)` — минимальный API, UI не знает ни `Noul`, ни числа уверенности;
   - (B) `isAllowed(text)` + `confidence(answer)` → record. Предпочтителен **(A)**: меньше протечки деталей, лог с числом — обязанность сервиса.
3. **Переключить `ui/ChatController`:**
   - убрать поле `DecisionService decisionService` и импорт `decision.Noul`;
   - заменить инъекцию на `GuardrailService guardrailService`;
   - в `runInputGuardrail`: `if (!guardrailService.isAllowed(text)) { ... DENY-обработка ... }`; блок `catch (RuntimeException)` сохраняет текущее поведение (лог + гашение подписки + `showError` + проброс);
   - в `applyConfidenceGating`: `if (guardrailService.isLowConfidence(answer)) { log + runLater showInfo('confidence.low') }`; `catch` — только лог (ответ сохраняется).
   - убрать чтение `properties.getConfidence()` из UI, если оно больше нигде не нужно (проверить grep).
4. **Тесты.** Новый `services/GuardrailServiceTest` (`@ExtendWith(MockitoExtension)`, mock `DecisionService`):
   - `ALLOW` → `isAllowed == true`; `DENY` → `false`;
   - `score` выше порога → `isLowConfidence == false`; ниже → `true`; ровно на пороге — зафиксировать `score < threshold` (строгое «меньше»);
   - исключение `DecisionService` → пробрасывается наружу (нет swallow).
   Обновить `ui/ChatControllerTest` — mock `GuardrailService` вместо `DecisionService`.

## Ссылки

- `ENGINEERING.md §1` (порты/фасады в потребляющем слое; `services` видит `decision`), `§3.2`, `§8`.
- `ARCHITECTURE.md §11` (точки №9 input guardrails → GLiNER Noul, №10 confidence gating → GLiNER Score), `§23` (fail-fast), `§24` (DEBUG для вызовов GLiNER).
- `docs/DECISIONS.md`: `D-GLINER-PARALLEL-GUARDRAILS`, `D-FAIL-FAST`, `D-DIALOG-NO-QUEUE`.
- `INVARIANTS.md` `I-22`.
- Спека `phases/phase-03/step-06-guardrails-confidence.md`.

## Критерий завершения

1. `./gradlew build` зелёный.
2. `ui/` не содержит импортов `kavalex.remembrancer.decision.*` (готовность к правилу `FX-04`).
3. Поведение guardrails/confidence не изменилось: `DENY` гасит стрим и показывает `guard.deny`; низкая уверенность — `confidence.low`, ответ сохраняется; исключение инференса — fail-fast.
4. Порог уверенности читается в **одном** месте (`GuardrailService`).
5. `GuardrailServiceTest` покрывает обе ветви и границу порога.

## Что НЕ делается

- Переписывание guardrails/confidence на Spring AI `Advisor` (в 03-06 они реализованы вручную по `D-GLINER-PARALLEL-GUARDRAILS`; пересмотр — фаза 19).
- Параллельный запуск guardrail (он уже запускается отдельной задачей на `chatExecutor` — не трогаем).
- Разделение `ChatController` — `FX-10`.
- Правила ArchUnit — `FX-04`.
