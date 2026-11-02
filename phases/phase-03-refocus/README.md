# Phase 03 — Refocus

**Статус: ЗАВЕРШЕНО (2026-10-30).** Все шаги `01`–`09` выполнены. Итог: `./gradlew build` — SUCCESS, **164 теста**, 0 провалов, 0 пропущенных. GLiNER2.5-Decide удалён из кода, зависимостей и сборки; guardrails переведены на правила + LLM-судью внутри цепочки `ChatClient`; confidence gating — на LLM-судью; greeting-router отдаёт список активных тем (авто-выбор по эмбеддингам — Phase 4).

Каталог **вне нумерации фаз** (`phase-NN`), в [`docs/INDEX.md`](../../docs/INDEX.md) как фаза ralph **не регистрируется** и ralph-loop **не запускает** его автоматически. Шаги выполняются **вручную**, последовательно, с прогоном `./gradlew build` после каждого шага.

## Зачем

Аудит фазы 03 (см. [`phase-03-audit-fixup`](../phase-03-audit-fixup/README.md)) показал, что дефект P0 (`ChatController.send()` ставил три задачи в очередь однопоточного `chatExecutor`: маршрутизацию, guardrail и стрим) не лечится перестановкой задач — его корень в том, что GLiNER вызывался **вне** цепочки `ChatClient`. Отдельно выяснилось, что сама модель не окупается на этом проекте:

1. **Цена.** 1099 строк основного кода + 224 строки конфигурации + 1259 строк тестов, 872 МБ весов (`model_fp16.onnx_data`), ~2.7 ГБ RSS, зависимость `ai.djl.huggingface:tokenizers` и задача `downloadDecisionModel` в сборке.
2. **Несовпадение с продуктом.** Модель обучена на английском операционном тексте, а `remembrancer.locale` по умолчанию — `ru`: вход вне обучающего распределения.
3. **Лимит 512 токенов.** Обрезка идёт с **конца** состояния: маркеры меток целы, классифицируемый текст урезан — проверка `markers == labels` этого не ловит, деградация тихая. При ~25–40 токенах на тему это ~10–20 активных тем.
4. **Покрытие.** Модель закрывала 3 из 10 точек `D-DECISION-SCOPE`, но только greeting-router действительно требует классификатора — и его дешевле и точнее решить эмбеддингами (`nomic-embed-text` уже в стеке, колонка `topics.embedding` спроектирована).
5. **Архитектура.** Guardrail, вызываемый из контроллера, обязан сам отменять подписку и синхронизироваться с ней — источник гонки, NPE на первом сообщении и ~770 мс задержки до генерации. Spring AI даёт для этого advisor-цепочку.

Итог: **полное удаление** GLiNER и замена по механизмам (D-GLINER-RETIRED, D-GUARDRAILS-IN-CHAIN).

## Что НЕ является дефектом (задел, оставляем)

- Зависимость `onnxruntime` **сохраняется**: она нужна NLI-модели в Phase 7 (`--enable-native-access=ALL-UNNAMED` в тестах и `JavaExec` тоже остаётся).
- `spring-ai-starter-tool-search-advisor` — не мёртвый код, а задел Phase 19; в этой фазе он удалён из `build.gradle.kts`, потому что в Phase 3 не используется, и **должен быть возвращён** в Phase 19 (точка №4).
- Авто-выбор темы — не потеря функции, а перенос: он вернётся в `phases/phase-04-embedding-router` на эмбеддингах.

## Шаги

Шаги строго последовательны. Формат файлов — как в `phases/phase-NN/step-MM-*.md`.

| Шаг | Файл | Содержание |
|---|---|---|
| 01 | [`step-01-rules-guard-advisor.md`](step-01-rules-guard-advisor.md) | `llm/GuardrailDeniedException`, `llm/RulesGuardAdvisor` (детерминированные правила) |
| 02 | [`step-02-llm-judge-advisor.md`](step-02-llm-judge-advisor.md) | `llm/JudgeService`, `JudgeVerdict`, `LlmJudgeGuardAdvisor`, бин `judgeChatClient` |
| 03 | [`step-03-confidence-service.md`](step-03-confidence-service.md) | `ConfidenceVerdict`, `services/ConfidenceService`; удаление `GuardrailService` |
| 04 | [`step-04-stream-coordinator.md`](step-04-stream-coordinator.md) | `ChatStreamCoordinator` без `runInputGuardrail`; обработка `GuardrailDeniedException`; `ChatController` — две задачи |
| 05 | [`step-05-topic-router.md`](step-05-topic-router.md) | `TopicRouter` → `KeepExisting` / `NeedsSelection`; удаление `AutoAssign` и `probability` |
| 06 | [`step-06-remove-gliner.md`](step-06-remove-gliner.md) | Удаление `decision/`, 4 `config/Decision*`, зависимости, задачи загрузки модели, ресурсов, тестов |
| 07 | [`step-07-archunit-dead-code.md`](step-07-archunit-dead-code.md) | ArchUnit без `ui↛decision`; удаление мёртвых `ChatView`-методов |
| 08 | [`step-08-tests.md`](step-08-tests.md) | `RulesGuardAdvisorTest`, `LlmJudgeGuardAdvisorTest`, `ConfidenceServiceTest`, `ChatStreamCoordinatorTest`; переписаны `TopicRouterTest`, `TopicPresenterTest` |
| 09 | [`step-09-docs.md`](step-09-docs.md) | Синхронизация `docs/*` и `ralph/DECISIONS.md`; пометки об отмене шагов 03-01/02/03/05/06 |

## Критерий завершения фазы

1. `./gradlew build` зелёный, включая ArchUnit.
2. В `src/` и файлах сборки нет `GLiNER`, `Gliner`, `OrtSession`, `djl`, `decision/` (остаются только исторические упоминания в javadoc `TopicRouter`/`TopicRouterTest`).
3. Отказ guardrail не вызывает модель и не сохраняет ответ ассистента; на первом сообщении JVM нет NPE (регрессионные тесты `ChatStreamCoordinatorTest`).
4. Confidence gating — пост-обработка на `chatExecutor`, ответ не удаляется, сбой судьи только логируется.
5. `RemembrancerProperties` не содержит секции `decision`; дефолты guardrails/judge/confidence — в одном месте.
6. Документация синхронизирована: `D-GLINER-RETIRED` и `D-GUARDRAILS-IN-CHAIN` в `docs/DECISIONS.md`, инварианты I-44…I-47 переписаны.

## Что НЕ делается в этой фазе

- Эмбеддинг-роутер тем (`phases/phase-04-embedding-router`) — только спеки.
- Чистка `ObjectMapper`/Hikari/логов/зависимости/`RemembrancerProperties`→`record` — `phases/phase-03-cleanup`.
- Подключение advisor'ов выбора инструментов (Phase 19).
- Изменения фаз 04+ за пределами перечисленного.
