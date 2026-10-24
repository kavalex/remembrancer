# Текущий шаг

**Фаза:** 03
**Шаг:** 03-07
**STATUS:** in_progress
**Начат:** 2026-10-21T12:50:00+03:00
**Обновлён:** 2026-10-24T14:47:00+03:00

## Прогресс (фаза 03)

- [x] 03-01 — ONNX Runtime Java API; загрузка ONNX-модели `GLiNER2.5-Decide-ONNX` в память
- [x] 03-02 — DeBERTa-v3 tokenizer (DJL `ai.djl.huggingface:tokenizers:0.38.0`)
- [x] 03-03 — `DecisionService`: `choose`, `score`, `noul` (приведён к эталону по `FIX-PLAN-2026-10-23.md`)
- [x] 03-04 — `TopicRepository` к существующей таблице `topics`; список тем по умолчанию
- [x] 03-05 — Greeting-router через GLiNER2.5-Decide `Choice` (пороги 0.7 / 0.4)
- [x] 03-06 — Input guardrails (`Noul`) параллельно генерации; confidence gating (`Score`)
- [ ] 03-07 — Дерево тем в UI и заголовок чата
- [ ] 03-08 — Команды `/topic`, `/topics`, `/new`

## Заметки

Фаза 00 завершена (8/8).
Фаза 01 завершена (5/5).
Фаза 02 завершена (6/6).
Фаза 03 в работе (2/8). Шаг 03-01: ONNX Runtime Java API + загрузка модели GLiNER2.5-Decide-ONNX — завершён.
Шаг 03-02: DeBERTa-v3 tokenizer (DJL) — завершён. `DecisionTokenizer` (обёртка над DJL `HuggingFaceTokenizer`),
`DecisionTokenizerConfig` (@Lazy) + `DecisionTokenizerInitializer` (ApplicationRunner), `tokenizerPath` в
`RemembrancerProperties.Decision` (дефолт `models/decision/tokenizer.json`). `DecisionTokenizerTest` 8/8 на
реальном `tokenizer.json` (round-trip, CLS/SEP, обрезка 512, fail-fast). Отклонение: `djlTokenizers = "0.38.0"`
(артефакт), не `"0.21.0-0.38.0"` (нативная сборка) — см. `ralph/DECISIONS.md` 03/02.
Шаг 03-03: **приведён к эталону по `ralph/FIX-PLAN-2026-10-23.md`** (2026-10-23). Проверено прогоном
модели: `DecisionPromptGoldenTest` совпадает с `conversion/reference.json` (`input_ids` — 39 токенов,
`marker_positions` `[4,6,8,17,19]`), `DecisionServiceIT` — 7 из 8 (порог ≥7/8), `DecisionModelIT`
выполняется. Конвенция входа: точный формат промпта, `[CLS]`/`[SEP]` срезаются, `marker_positions` —
точные индексы токенов `[L]` без смещения, вероятности нормируются softmax внутри вопроса.
Метки `choose` включают описания тем (`[DESCRIPTION] label: desc`). Решение — `ralph/DECISIONS.md` 03/03.
Шаг 03-04: `TopicRepository`/`TopicRow`/`JdbcTopicRepository`, `TopicIds.kebab` (транслитерация),
`TopicSeedService` (seeding при пустой таблице, вызывается из `StartupInitializer`), 6 дефолтных тем
в `application.yml`. Отклонения — `ralph/DECISIONS.md` 03/04.
Шаг 03-05: `core/TopicDecision` (sealed) + `core/TopicRouter`, `SessionRepository.assignTopic`,
`SessionService.assignTopic/currentTopicId`, вызов из `ChatController.send` на `chatExecutor`.
Кнопки выбора темы — 03-07 (`ChatView.onTopicSelectionRequest` — точка подключения).
Отклонения — `ralph/DECISIONS.md` 03/05.
Шаг 03-06: input guardrails (`noul`) параллельно генерации; confidence gating (`score`).

## История переходов

- 2026-10-08 — завершён шаг 00-01
- 2026-10-08 — завершён шаг 00-02
- 2026-10-09 — завершён шаг 00-03
- 2026-10-09 — завершён шаг 00-04
- 2026-10-09 — завершён шаг 00-05
- 2026-10-09 — завершён шаг 00-06
- 2026-10-09 — завершён шаг 00-07
- 2026-10-09 — завершён шаг 00-08
- 2026-10-09 — фаза 00 завершена, STATUS: phase_done
- 2026-10-14 — начата фаза 01, шаг 01-01
- 2026-10-14 — завершён шаг 01-01, начат шаг 01-02
- 2026-10-14 — завершён шаг 01-02, начат шаг 01-03
- 2026-10-14 — завершён шаг 01-03, начат шаг 01-04
- 2026-10-14 — завершён шаг 01-04, начат шаг 01-05
- 2026-10-14 — завершён шаг 01-05; фаза 01 завершена, STATUS: phase_done
- 2026-10-15 — начата фаза 02, шаг 02-01
- 2026-10-16 — завершён шаг 02-01, начат шаг 02-02
- 2026-10-19 — завершён шаг 02-02, начат шаг 02-03
- 2026-10-19 — завершён шаг 02-03, начат шаг 02-04
- 2026-10-19 — завершён шаг 02-04, начат шаг 02-05
- 2026-10-19 — завершён шаг 02-05, начат шаг 02-06
- 2026-10-19 — завершён шаг 02-06; фаза 02 завершена, STATUS: phase_done
- 2026-10-20 — начата фаза 03, шаг 03-01
- 2026-10-20 — завершён шаг 03-01, начат шаг 03-02
- 2026-10-21 — завершён шаг 03-02, начат шаг 03-03
- 2026-10-21 — завершён шаг 03-03, начат шаг 03-04
- 2026-10-21 — завершён шаг 03-04, начат шаг 03-05
- 2026-10-21 — завершён шаг 03-05, начат шаг 03-06
- 2026-10-23 — шаг 03-03 приведён к эталону (`FIX-PLAN-2026-10-23.md`); golden-тест зелёный, состояние 03-06 сохраняется
