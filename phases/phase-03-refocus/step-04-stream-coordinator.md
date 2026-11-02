# Шаг 03-04: Стрим-координатор без отдельного guardrail-вызова

## Мета

| | |
|---|---|
| **Шаг** | 03-04 (refocus) |
| **Фаза** | 03 — Refocus |
| **Сложность** | M |
| **Обязательность** | Обязателен |
| **Зависит от** | 03-01, 03-02, 03-03 |
| **Разблокирует** | 03-08 |

## Цель

Убрать из `ChatStreamCoordinator` отдельный вызов guardrail, из-за которого отказ не мог отменить ещё не созданную подписку, и научить его обрабатывать `GuardrailDeniedException` как штатный терминальный исход стрима.

## Что уже сделано

- `ui/ChatStreamCoordinator`: метод `runInputGuardrail(...)` **удалён**; зависимость `GuardrailService` заменена на `ConfidenceService`; в `onStreamError` добавлена первая ветка `if (error instanceof GuardrailDeniedException denied)` — логирует, вызывает `chatView.endAssistant()`, `chatView.showInfo(i18n.get("guard.deny"))`, `chatView.setBusy(false)` и возвращается, ничего не сохраняя.
- `ui/ChatController.send()`: осталось **две** задачи в `executor` — `routeTopic(...)` и `streamCoordinator.startStream(...)`. Комментарий про `D-GLINER-PARALLEL-GUARDRAILS` заменён на объяснение `D-GUARDRAILS-IN-CHAIN`.
- `startStream(sessionId, text, answer)` передаёт вопрос дальше в `onStreamComplete(full, sessionId, question)`, чтобы confidence gating видел пару «вопрос — ответ».

## Задачи

1. **Устранить корень P0-дефекта, а не симптом.** Раньше три задачи шли по очереди в однопоточном `chatExecutor`: маршрутизация, guardrail, стрим. Guardrail выполнялся до подписки, поэтому не мог её отменить, а на первом сообщении JVM `activeSessionId` был `null` → NPE в ветке отказа. Теперь отказ приходит из цепочки `ChatClient` уже внутри `startStream`, где подписка либо создана, либо ещё не нужна.
2. **Отказ — не ошибка.** `GuardrailDeniedException` обрабатывается отдельной веткой: пользователю показывается `guard.deny`, статус LLM не переводится в ошибку, частичный ответ не сохраняется.
3. **Никакого персиста при отказе.** Ветка выходит до `persistAssistantSafely`, поэтому отклонённый запрос не оставляет реплики ассистента (I-45).
4. **Confidence — на `chatExecutor`, не на FX-потоке.** `onStreamComplete` ставит `applyConfidenceGating(...)` в `chatExecutor`; сама пометка выводится через `Platform.runLater`.
5. **Пара «вопрос — ответ» доходит до судьи.** Сигнатура `onStreamComplete` расширена параметром `question`; вызовы обновлены.

## Критерий завершения

- `ChatController.send()` ставит в executor ровно две задачи; `runInputGuardrail` отсутствует во всём дереве.
- Отказ guardrail: модель не вызывается, ответ не сохраняется, показан `guard.deny`, `setBusy(false)`.
- На первом сообщении JVM нет NPE (регрессионный тест в шаге 03-08).
- Сбой confidence не влияет на сохранение ответа.
