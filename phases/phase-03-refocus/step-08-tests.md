# Шаг 03-08: Тесты новых механизмов

## Мета

| | |
|---|---|
| **Шаг** | 03-08 (refocus) |
| **Фаза** | 03 — Refocus |
| **Сложность** | M |
| **Обязательность** | Обязателен |
| **Зависит от** | 03-04, 03-06 |
| **Разблокирует** | — |

## Цель

Покрыть тестами то, что раньше не проверялось напрямую: цепочку guardrail-ов, пост-обработку уверенности и — главное — путь отказа в стриме, где раньше жил P0-дефект.

## Что уже сделано

Новые тесты:

- `llm/RulesGuardAdvisorTest` (7): пустой ввод, превышение длины, стоп-фраза без учёта регистра, пропуск валидного запроса (`assertSame` на возвращённый ответ), отказ в стриме без вызова цепочки, делегирование в стриме, `getOrder() < 0`.
- `llm/LlmJudgeGuardAdvisorTest` (7): отказ судьи (`Reason.JUDGE`, цепочка не вызвана), допуск, `input-guard-enabled=false` полностью обходит судью, сбой судьи пробрасывается, отказ в стриме, допуск в стриме, пустой ввод оставлен правилам.
- `services/ConfidenceServiceTest` (5): выше порога, ниже порога, ровно на пороге (строгое `<`), проброс оценки судьи, fail-fast при сбое.
- `ui/ChatStreamCoordinatorTest` (6): отказ guardrail показывает `guard.deny` и ничего не сохраняет; **первое сообщение JVM не даёт NPE**; успешный стрим сохраняет ответ ровно один раз и запускает проверку уверенности; низкая уверенность показывает пометку, но оставляет ответ; сбой confidence не ломает стрим; `abortAndPersistPartial` сохраняет накопленный текст.

Переписаны: `services/TopicRouterTest` (7) и `ui/TopicPresenterTest` (4) — без `DecisionService`, `AutoAssign` и `probability`.

## Задачи

1. **Регрессия именно на P0.** `guardrailDenied_showsNoticeWithoutPersistingOrStreaming` и `guardrailDeniedOnFirstEverSend_doesNotThrow` фиксируют оба симптома прежней схемы: отмена несуществующей подписки и NPE на первом сообщении.
2. **Проверять отсутствие побочных эффектов, а не только наличие вызовов.** В отказе проверяется `never()` на `persistAssistant` и `showError` — иначе тест прошёл бы при «показали отказ и всё равно сохранили ответ».
3. **`StepVerifier` недоступен.** `reactor-test` нет в зависимостях, поэтому стрим проверяется через `Flux.error(...)` + `assertThrows(..., flux::blockLast)` и `collectList().block()`.
4. **Строгие заглушки Mockito.** Заглушка `executor.execute` сделана `lenient()` (используется не всеми тестами), а каждая остальная заглушка потребляется проверкой — иначе `UnnecessaryStubbingException`.
5. **JavaFX Toolkit в тестах.** `Platform.startup` вызывается один раз на JVM через `AtomicBoolean` + `CountDownLatch`, как в `ChatControllerTest`; без него `Platform.runLater` в тестах недоступен.

## Критерий завершения

- `ChatStreamCoordinatorTest` покрывает отказ, успех, низкую уверенность, сбой confidence и отмену с частичным сохранением.
- Ни один тест не мокает `RemembrancerProperties` (record финальный) — используется `properties/TestProperties` с фабрикой `defaults()` и `with*()`-хелперами.
- `./gradlew build` — 164 теста, 0 провалов, 0 пропущенных.
