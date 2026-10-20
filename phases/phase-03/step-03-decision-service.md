# Шаг 03-03: DecisionService — типизированные методы `choose`, `score`, `noul`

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

- `03-01` задаёт бины: `OrtEnvironment`/`OrtSession` (обёртка-бин, CPU single-thread) и `RemembrancerProperties.decision` (`modelPath`, `threads`). Файл модели `GLiNER2.5-Decide-ONNX` ≈832 MB fp16 (~340M параметров), spike 00/08: load_ms≈253, latency p50 S=64 → 385,5 мс (min 373 / max 447), финальная RSS ~2,68 GB.
- `03-02` задаёт `DecisionTokenizer` (DJL `ai.djl.huggingface:tokenizers:0.21.0-0.38.0`): `encode(text) → {inputIds, attentionMask, tokenTypeIds}` (long[]), `decode(long[])`; maxLength=512, truncation LONGEST_FIRST — из `tokenizer.json` (единственный источник параметров).
- Спайковый контракт выходов NLI давал `logits [-1,3]`, `id2label {0 entailment, 1 contradiction, 2 neutral}` — это модель **NLI (Phase 7)**, у GLiNER2.5-Decide shape/labels свои и фиксируются на этапе реализации по фактическому выводу модели (в спайке измерялись входы/выходы; точные имена logit-выходов переносятся в код из лога 03-01).
- Row-факт: инференс — **одиночный** (batch=1): один запрос → токенизация → `OrtSession.run` → logits → нормировка (softmax по типу задачи) → typed-результат. Batching не нужен (single-user, latency ~0,4 с).
- В `src/main` пакета `core/` нет `DecisionService`; существующие точки WF-21 нигде не задействованы.

## Задачи

1. **`core/DecisionService`** (@Service): конструкторная инжекция обёртки `OrtSession`-бина (03-01) и `DecisionTokenizer` (03-02). Без fallback: любое исключение инференса всплывает наверх как есть или как `IllegalStateException` с контекстом (D-LAYA-REPLACED, FR-JEV-06, FR-G-07).
2. **Три метода (FR-JEV-05):**
   - `Choice choose(String text, List<TopicCandidate> topics)` → отсортированный список `ChoiceOption(topicId, probability)` по topics-кандидатам (greeting-router: текст + список тем; пороги 0.7/0.4 применяются в 03-05, не здесь — WF-6 шаг 4). Вырожденный случай: пустой список тем → пустой результат без инференса.
   - `Score score(String text)` → один `double` вероятность (confidence gating, 03-06).
   - `Noul noul(String text)` → `ALLOW` или `DENY` (input guardrails, 03-06).
   - Сигнатуры зафиксировать окончательно в реализации в WF-21-стиле: «DecisionService формирует запрос → модель возвращает типизированный ответ с калиброванной вероятностью».
3. **Внутренняя структура:** приватный конвейер `infer(text, labels)`: tokenize → подготовка `OnnxTensor` (long[] → карты входов по именам из лога 03-01) → `session.run(...)` → logits → softmax → `label, probability`. Типизированные методы — тонкие адаптеры над `infer` с наборами лейблов для `Choice`/`Score`/`Noul`. Конвертация logits→результат — чистая static-функция (тестируется без ORT).
4. **Потокобезопасность:** `OrtSession` не требует синхронизации для параллельных `run` в ORT Java, но single-user потоки диалога/стрима могут пересечься с guardrails — фиксировать решение (простая синхронизация инференса или без неё по документации ORT) в javadoc.
5. **Конфиг:** пороги решает вызывающий код; никаких 0.7/0.4 в этом сервисе (пороги 0.7/0.4 — зона 03-05/03-06). Формат лейблов и маппинг — константы класса вверху файла с комментарием об источнике (фактический вывод модели из лога 03-01).
6. **Тесты:**
   - Unit: конвертеры logits→typed-результаты (softmax, сортировка Choice, отсечка Score/Noul) — чистые функции, без ORT.
   - Unit: `choose` с пустым списком тем → пустой результат, `session.run` не вызывался (мок).
   - IT (`@Disabled` при отсутствии файла модели — конвенция 03-01): реальный инференс сервисных запросов, фиксация latency в логе; проверка, что `Noul` даёт ALLOW для обычной реплики-текста и DENY для реплики с известным deny-лексиконом (спайковый образец-набор перенести в тестовые данные).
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

1. `./gradlew build` — зелёный (компиляция + все IT/UT, включая `@Disabled`-логика IT инференса).
2. Unit-тесты конвертеров зелёные (softmax/сортировка/отсечка/вырожденные случаи) — без реальной модели.
3. IT с реальной моделью (при её наличии): `choose` на наборе текст/темы даёт распределение вероятностей (сумма ≈ 1, сортировка по убыванию); `noul` корректно классифицирует тестовые пары allow/deny; `score` в [0,1]; latency в логах согласована со спайком (порядок 300–500 мс на CPU).
4. Инференс-исключение (модель/токенизатор недоступны) всплывает наверх без «тихих» дефолтов (проверка мок-тестом: `IllegalStateException` наружу, no fallback).
5. В сервисе нет порогов 0.7/0.4 (гейт-логика (пороги) внутри сервиса запрещена конвенцией — подтвердить в тесте отсутствие пороговых констант).

## Что НЕ делается

- Выбор/привязка темы в чате и UI-кнопки — `03-05`, `03-07`.
- Параллельный вызов с генерацией LLM (дирижирование стримом) — `03-06`.
- Noul/gating-интеграция в ChatController — `03-06`.
- Пороговые константы в свойствах — будут добавлены в `03-05`/`03-06` (FR-JEV-07); здесь их нет.
- Таблица `topics`, `TopicRepository` (00-04; V1: `topics(topic_id, display_name, description, created, status, embedding BLOB)`) — `03-04`.
- NLI (`rubert-base-cased-nli-threeway`) — Phase 7 (отдельная модель и отдельный токенизатор).
