# Шаг 03-01: ONNX Runtime Java API — загрузка GLiNER2.5-Decide-ONNX

> **Отменён (D-GLINER-RETIRED).** Шаг описан для загрузки GLiNER2.5-Decide через ONNX Runtime. Модель удалена из проекта (D-GLINER-RETIRED); `onnxruntime` остаётся только для NLI (Phase 7).
>
> Актуальная замена: [`phases/phase-03-refocus/`](../phase-03-refocus/README.md).
> Текст ниже сохранён как исторический и не является действующим заданием.

## Мета

| Поле | Значение |
|---|---|
| Шаг | `03-01` |
| Фаза | Phase 3 — Темы и greeting-router (GLiNER2.5-Decide setup) |
| Сложность | высокая |
| Обязательность | обязательный |
| Зависит от | `00-08` (spike внешних зависимостей, PASS), `01-01..01-05`, `02-01..02-06` (каркас) |
| Разблокирует | `03-02` (tokenizer), `03-03` (DecisionService) |

## Цель

Подключить ONNX Runtime Java API и научиться **загружать ONNX-модель `onnx-community/GLiNER2.5-Decide-ONNX` в память одним `OrtSession`** с повторяемыми измерениями (load_ms, RSS, latency), чтобы шаги 03-02/03-03 строились на готовом сессионном фундаменте. Без tokenizer (03-02) инференс ещё не возможен — на этом шаге проверяется именно **загрузка и lifecycle сессии**.

## Что уже сделано

Прочитано по `src/` и build-файлам — честное состояние:

- Зависимость **уже в build**: `implementation(libs.onnxruntime)` в `build.gradle.kts`; версия в Version Catalog (`gradle/libs.versions.toml`): `onnxruntime = "1.20.0"` (та же, что в spike 00/08).
- **Spike 00/08 Spike 1 — PASS** (ralph/DECISIONS.md «Spike внешних зависимостей»): ORT 1.20.0 CPU, модель — два файла fp16: `model_fp16.onnx` (288 706 Б, граф) и `model_fp16.onnx_data` (872 044 544 Б, внешние веса), ~340M параметров; `load_ms=253`, RSS после загрузки ~284 MB → после warm-up ~1.79 GB, финальная ~2.68 GB; latency p50: S=8 → 301 мс, **S=64 → 385,5 мс (min 373 / max 447)**, S=256 → 733 мс, S=512 → 1367 мс. Измеренная latency ~385 мс используется как ориентир (D-GLINER-PARALLEL-GUARDRAILS).
- Spike-артефакты (`spikes/`) удалены, модель в репозитории отсутствует — её нужно вернуть в рабочее размещение (см. Задачи).
- Ничего из Decision-слоя в `src/main` ещё нет: пакет `kavalex.remembrancer.core` используется только маркером `DialogToolProvider`-реализацией (`RetrievalService`, Phase 2); `DecisionService`, конфигурация сессии, pre-flight GLiNER-проверка отсутствуют.
- `StartupChecker` пока содержит 6 базовых проверок (00-06); GLiNER-проверка спланирована на Phase 6 (полный pre-flight), но сам факт загрузки модели на этом шаге должен быть observable (лог/метрика).

## Задачи

1. **Размещение модели.** Модель НЕ коммитится в git (DECISIONS 00/08: 1.7 GB моделей в git не попадают). Каноничное место — каталог workspace: `<workspace>/models/decision/`. Нужны **два файла**: граф `model_fp16.onnx` (288 706 Б, sha256 `5daddfd5d3af5d5c29c8380f1f14522167f45e5a49cd001d0221259e1addf871`) и внешние веса `model_fp16.onnx_data` (872 044 544 Б, sha256 `5a3250320f27f77a07f341432b91db5b185fe2305ed3727bb6d6306904c3f07b`), а также `tokenizer.json` (8 333 952 Б, sha256 `3ad87d9ffe669147063e70850927dd2da90249e2acc5c8527f1eb65df467bcc8`). Файлы обязаны лежать рядом и **не переименовываться**: граф ссылается на внешние веса по имени. fp32 `model.onnx` (1.62 GB inline weights) не используется. Итоговое размещение задаётся **одной** конвенцией в `RemembrancerProperties` (секция `decision`), дефолт только в свойствах (ENGINEERING §8). `.gitignore` покрывает `*.onnx`, `*.onnx_data` и каталог модели; в каталог положить `README.md` с инструкцией скачивания и проверки sha256 (HuggingFace `onnx-community/GLiNER2.5-Decide-ONNX`, Apache-2.0).
2. **Конфигурация сессии.** Новый класс в пакете `core` (например, `DecisionModelConfig` @Configuration): бин `OrtSession` — `OrtEnvironment` создаётся один раз, `OrtSession` из файла модели, `SessionOptions` с одним потоком CPU (по spike-факту); закрывается при остановке контекста (smart lifecycle/`@PreDestroy` на обёртке или destroyMethod у бина-обёртки). Жёстких зависимостей на tokenizer ещё нет — tokenizer придёт в 03-02.
3. **Warm-up + измерения.** При старте (после создания `OrtSession`, до первого запроса — например, bean-обёртка `DecisionModel` с методом `warmUp()`/@PostConstruct-инициализация) фиксировать в лог: load_ms, RSS (величина, как в spike), имена входов/выходов и их формы (входы: `input_ids` INT64 [batch, seq], `attention_mask` INT64 [batch, seq], `marker_positions` INT64 [batch, markers]; выход: `logits` FLOAT [batch, markers]).
4. **Поведение при отказе (fail-fast).** Файл модели не найден / ONNX-файл повреждён / ORT создаётся с ошибкой → `IllegalStateException` с однозначным сообщением и подсказкой пути (D-FAIL-FAST, FR-JEV-06; полный pre-flight и экран диагностики — Phase 6, здесь достаточно fail-fast со всплытием наверх при старте контекста).
5. **Тесты.**
   - Unit: свойства секции `decision` (путь, presence файла модели, сообщение об отсутствии — IllegalStateException с точным текстом подсказки).
   - IT (обязателен для закрытия шага): загрузить модель из workspace, выполнить warm-up и проверить IO сессии (`input_ids`, `attention_mask`, `marker_positions` → `logits`). При отсутствии файлов тест падает, если задан `-Dremembrancer.require-decision-model=true`, иначе пропускается через `Assumptions`. При недоступности сети для скачивания — запись в `ralph/BLOCKED.md`, а не `@Disabled`.
6. **Конфиг-файл.** `RemembrancerProperties`: подсекция `decision` (`modelPath`, опционально `threads`) — по конвенциям стиля `Tasks.Summarize` (@Validated/@NotBlank/@Positive).

## Ссылки

- `D-GLINER-ONNX-SETUP` (docs/DECISIONS.md) — ORT Java API, модель `onnx-community/GLiNER2.5-Decide-ONNX`, загрузка при старте ~1.5 ГБ RAM.
- `D-GLINER-FP16-EXTERNAL-DATA` (docs/DECISIONS.md) — два файла fp16, внешние веса, sha256, запрет переименования.
- `D-SPIKE-EXTERNAL-DEPS` (docs/DECISIONS.md) — spike 00/08 отчёт Spike 1: факты latency/RAM, DJL-токенизатор выбор — **не** влияет на этот шаг (только 03-02).
- `D-LAYA-REPLACED` (docs/DECISIONS.md) — fallback нет; недоступность модели → ERROR (fail-fast).
- **FR-JEV-04** (docs/REQUIREMENTS.md) — 340M параметров, ONNX Runtime Java API; загружается один раз при старте.
- **FR-JEV-06** (docs/REQUIREMENTS.md) — fail-fast; pre-flight-проверка модели — Phase 6.
- `NFR-R-04`, `NFR-P-01` (docs/REQUIREMENTS.md) — fail-fast; стек Java 25 + Spring Boot 4.x.
- **WF-21** (docs/WORKFLOWS.md §23) — Decision-слой: типизированный ответ с калиброванной вероятностью (после подключения tokenizer 03-02 + DecisionService 03-03).
- `ARCHITECTURE.md §11` (Decision-слой) — `DecisionService` как обёртка над ORT; модель размещается вне git и resources (см. Задачи 1).
- ROADMAP §6 — Phase 3 состав и критерий фазы.
- spike 00/08 факт-лист — в ralph/DECISIONS.md.

## Критерий завершения

1. `./gradlew build` — зелёный (компиляция + все IT/UT).
2. Запуск приложения (или отдельный IT) пишет в лог строку с загрузкой модели: источник (path), `load_ms`, RSS после warm-up, имена входов/выходов `OrtSession`.
3. Файл модели лежит в согласованном месте, **отсутствует в git** (`git status` не показывает модель), README-инструкция скачивания в месте размещения.
4. При заведомо неверном `modelPath` (unit-тест) — fail-fast `IllegalStateException` с путём в сообщении.
5. Повторная загрузка (IT-прогон/старт приложения) даёт воспроизводимые порядки load_ms (~250-400 мс) и RSS ~2-3 ГБ после warm-up — совпадает со spike-фактами 00/08.
6. Задача `./gradlew downloadDecisionModel` скачивает три файла и проверяет sha256; при несовпадении — падение с понятным сообщением.

## Что НЕ делается

- Tokenizer (DeBERTa-v3) — `03-02` (DJL `ai.djl.huggingface:tokenizers:0.38.0` выбран в spike).
- `DecisionService` с методами `choose`, `score`, `noul` — `03-03`.
- Любая интеграция в чат/greeting-router/guardrails — `03-05`, `03-06`.
- Pre-flight-проверка GLiNER (критичный чек StartupChecker) — Phase 6.
- NLI-модель (`cointegrated/rubert-base-cased-nli-threeway`) — Phase 7.
- Темы в UI, дерево, заголовок чата — `03-07`.
- Команды `/topic`, `/topics`, `/new` — `03-08`.
