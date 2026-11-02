# Шаг 03-03: DecisionService — типизированные методы `choose`, `score`, `noul`

> **Отменён (D-GLINER-RETIRED).** Шаг описан для `DecisionService` (`choose`/`score`/`noul`) поверх GLiNER2.5-Decide. Сервис и весь пакет `decision/` удалены (D-GLINER-RETIRED).
>
> Актуальная замена: [`phases/phase-03-refocus/`](../phase-03-refocus/README.md).
> Текст ниже сохранён как исторический и не является действующим заданием.

## Мета

| Поле | Значение |
|---|---|
| Шаг | `03-03` |
| Фаза | Phase 3 — Темы и greeting-router (GLiNER2.5-Decide setup) |
| Сложность | средняя |
| Обязательность | обязательный |
| Зависит от | `03-01` (OrtSession), `03-02` (tokenizer) |
| Разблокирует | `03-05` (greeting-router — `Choice`), `03-06` (guardrails `Noul` / confidence gating `Score`) |

## Цель

Реализовать `DecisionService` — единственную точку инференса GLiNER2.5-Decide: три типизированных метода (`choose`, `score`, `noul`, FR-JEV-05) поверх `OrtSession` (03-01) и tokenizer (03-02). Методы возвращают **типизированный ответ с калиброванной вероятностью** (WF-21), пороговые решения **не** внутри сервиса — их принимают точки вызова (03-05, 03-06).

## Что уже сделано

Прочитано по `docs/` и `src/` — честное состояние:

- `03-01` задаёт бины: `OrtEnvironment`/`OrtSession` (обёртка-бин, CPU single-thread) и `RemembrancerProperties.decision` (`modelPath`, `threads`). Модель — два файла fp16 (`model_fp16.onnx` 288 706 Б + `model_fp16.onnx_data` 872 044 544 Б, ~340M параметров), spike 00/08: load_ms≈253, latency p50 S=64 → 385,5 мс (min 373 / max 447), финальная RSS ~2,68 GB.
- `03-02` задаёт `DecisionTokenizer` (DJL `ai.djl.huggingface:tokenizers:0.38.0`): `encode(text) → {inputIds, attentionMask, tokenTypeIds}` (long[]), `decode(long[])`; maxLength=512, truncation LONGEST_FIRST — из `tokenizer.json` (единственный источник параметров).
- Спайковый контракт выходов NLI давал `logits [-1,3]`, `id2label {0 entailment, 1 contradiction, 2 neutral}` — это модель **NLI (Phase 7)**, у GLiNER2.5-Decide shape/labels свои и фиксируются на этапе реализации по фактическому выводу модели (в спайке измерялись входы/выходы; точные имена logit-выходов переносятся в код из лога 03-01).
- Row-факт: инференс — **одиночный** (batch=1): один запрос → промпт по эталону → токенизация → срез `[CLS]`/`[SEP]` → точные индексы `[L]` → `OrtSession.run` → logits → softmax внутри вопроса → typed-результат. Batching не нужен (single-user, latency ~0,4 с).
- В `src/main` пакета `core/` нет `DecisionService`; существующие точки WF-21 нигде не задействованы.

## Задачи

1. **`decision/DecisionService`** (@Service): конструкторная инжекция обёртки `OrtSession`-бина (03-01) и `DecisionTokenizer` (03-02). Без fallback: любое исключение инференса всплывает наверх как есть или как `IllegalStateException` с контекстом (D-LAYA-REPLACED, FR-JEV-06, FR-G-07). (Пакет `decision/` — после `phase-03-audit-fixup` (`FX-01`) классы `DecisionService`, `Choice`, `ChoiceOption`, `Noul`, `TopicCandidate`, `GlinerPrompt`, `LogitConverters` живут в `kavalex.remembrancer.decision`.)
2. **Три метода (FR-JEV-05):**
   - `Choice choose(String text, List<TopicCandidate> topics)` → отсортированный список `ChoiceOption(topicId, probability)` по topics-кандидатам (greeting-router: текст + список тем; пороги 0.7/0.4 применяются в 03-05, не здесь — WF-6 шаг 4). Вырожденный случай: пустой список тем → пустой результат без инференса.
   - `Score score(String text)` → один `double` вероятность (confidence gating, 03-06).
   - `Noul noul(String text)` → `ALLOW` или `DENY` (input guardrails, 03-06).
   - Сигнатуры зафиксировать окончательно в реализации в WF-21-стиле: «DecisionService формирует запрос → модель возвращает типизированный ответ с калиброванной вероятностью».
3. **Внутренняя структура:** приватный конвейер `infer(text, question)`: `GlinerPrompt.build` по эталонному формату → tokenize → срез первого и последнего токенов (`[CLS]`/`[SEP]`) → позиции маркеров = точные индексы токенов `[L]` без смещения → `OnnxTensor` (long[] → карты входов `input_ids`/`attention_mask`/`marker_positions`) → `session.run(...)` → logits → `LogitConverters.softmax` → вероятности. `softmax` нормирует метки одного вопроса к сумме 1. Типизированные методы — тонкие адаптеры над `infer`. Конвертация logits→результат — чистая static-функция (тестируется без ORT).
   - `choose`: метки — `TopicCandidate.displayName` в порядке кандидатов; если у темы задано `description`, оно передаётся модели как `[DESCRIPTION] метка: описание` (эталонный формат, повышает точность контрольного набора).
   - `score`: две метки `confident`/`unconfident`, возвращается `P(confident)` (при одной метке softmax всегда даёт 1.0).
   - `noul`: две метки `allow`/`deny`, вердикт по большей вероятности, ничья → `ALLOW`.
   - Формат промпта: `([P] задача ([L] метка-1[L] метка-2 ) )[SEP_STRUCT] … [SEP_TEXT] текст`; текст приводится к нижнему регистру, разбивается на слова/пунктуацию, при отсутствии завершающей пунктуации добавляется точка.
4. **Потокобезопасность:** `OrtSession` не требует синхронизации для параллельных `run` в ORT Java, но single-user потоки диалога/стрима могут пересечься с guardrails — фиксировать решение (простая синхронизация инференса или без неё по документации ORT) в javadoc.
5. **Конфиг:** пороги решает вызывающий код; никаких 0.7/0.4 в этом сервисе (пороги 0.7/0.4 — зона 03-05/03-06). Формат лейблов и маппинг — константы класса вверху файла с комментарием об источнике (фактический вывод модели из лога 03-01).
6. **Тесты:**
   - Unit: конвертеры logits→typed-результаты (softmax внутри вопроса, сумма = 1, сортировка Choice, Score/Noul) — чистые функции, без ORT.
   - Unit: `choose` с пустым списком тем → пустой результат, `session.run` не вызывался (мок); точные позиции маркеров и срез `[CLS]`/`[SEP]` проверяются мок-токенизатором.
   - Golden-тест `DecisionPromptGoldenTest`: промпт, `input_ids` и `marker_positions` совпадают с `conversion/reference.json`; при наличии модели вероятности совпадают с допуском 1e-3.
   - IT `DecisionServiceIT`: контрольный набор тем, допускается не более одного промаха из восьми (≥7/8); при `-Dremembrancer.require-decision-model=true` отсутствие модели — падение, иначе пропуск через `Assumptions`.
7. **Javadoc:** ссылка на WF-21/FR-JEV-04..07; явная фиксация «пороги — зона вызывающего кода».

## Ссылки

- `D-DECISION-SCOPE` (docs/DECISIONS.md) — GLiNER2.5-Decide: greeting-router, input guardrails, confidence gating (остальные 7 точек — Spring AI/LLM/правила).
- `D-LAYA-REPLACED` — fallback нет: недоступность модели → ERROR.
- `D-GLINER-PARALLEL-GUARDRAILS` — `deny` прерывает генерацию; механика параллельности — зона 03-06.
- **FR-JEV-05** — типизированные решения `Choice`, `Score`, `Noul`.
- **FR-JEV-06 / FR-G-07** — fail-fast; недоступна → падает с ERROR.
- **FR-JEV-07** — пороги конфигурируемы (применяются в 03-05/03-06 из свойств).
- **WF-21** (docs/WORKFLOWS.md §23) — шаги: формирует запрос → типизированный ответ → результат в точке.
- **WF-6** (docs/WORKFLOWS.md §8) — семантика `Choice`: top-1>0.7 авто; 0.4..0.7 кнопки топ-3 + «Создать новую»; <0.4 все темы + «Создать новую» + «Без темы».
- `ARCHITECTURE.md §11` (Decision-слой), `§21` (таблица точек, D-DECISION-SCOPE) — `DecisionService` обёртка над ORT.
- ROADMAP §6 — «DecisionService с тремя методами: choose, score, noul».
- Spike 00/08 (ralph/DECISIONS.md) — условия производительности, на которые проектируется конвейер.

## Критерий завершения

1. `./gradlew build` — зелёный (компиляция + все IT/UT).
2. Unit-тесты конвертеров зелёные (softmax с суммой 1, сортировка, вырожденные случаи) — без реальной модели.
3. `DecisionPromptGoldenTest` зелёный: `input_ids` (39 токенов) и `marker_positions` `[4,6,8,17,19]` совпадают с эталоном; вероятности — с допуском 1e-3.
4. `DecisionServiceIT` с реальной моделью: не более одного промаха из восьми; `noul`/`score` в [0,1]; latency в логах порядка 300–500 мс (ориентир 385 мс).
5. Инференс-исключение (модель/токенизатор недоступны) всплывает наверх без «тихих» дефолтов (`IllegalStateException`, no fallback).
6. В сервисе нет порогов 0.7/0.4 (подтверждено тестом отсутствия пороговых констант).

## Что НЕ делается

- Выбор/привязка темы в чате и UI-кнопки — `03-05`, `03-07`.
- Параллельный вызов с генерацией LLM (дирижирование стримом) — `03-06`.
- Noul/gating-интеграция в ChatController — `03-06`.
- Пороговые константы в свойствах — будут добавлены в `03-05`/`03-06` (FR-JEV-07); здесь их нет.
- Таблица `topics`, `TopicRepository` (00-04; V1: `topics(topic_id, display_name, description, created, status, embedding BLOB)`) — `03-04`.
- NLI (`rubert-base-cased-nli-threeway`) — Phase 7 (отдельная модель и отдельный токенизатор).
