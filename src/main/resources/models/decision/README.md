# GLiNER2.5-Decide (ONNX)

Модель **`onnx-community/GLiNER2.5-Decide-ONNX`** (лицензия Apache-2.0) используется
Decision-слоем (greeting-router, input guardrails, confidence gating) через
ONNX Runtime Java API и DeBERTa-v3 токенизатор (DJL `0.38.0`, шаг `03-02`).

Файлы модели суммарно ≈832 МБ и **не хранятся в git** (D-GLINER-ONNX-SETUP). Каноничное
размещение — этот каталог:

```
<workspace>/models/decision/model_fp16.onnx        # граф (288 706 Б)
<workspace>/models/decision/model_fp16.onnx_data   # внешние веса (872 044 544 Б)
<workspace>/models/decision/tokenizer.json         # DeBERTa-v3 токенизатор (8 333 952 Б)
```

По умолчанию `<workspace>` = `~/.remembrancer`.

> **Важно:** `model_fp16.onnx` и `model_fp16.onnx_data` обязательны **оба** и должны лежать
> рядом. Граф ссылается на внешние веса **по имени** — **не переименовывайте** файлы.
> fp32-вариант `model.onnx` (1.62 ГБ inline weights) не используется.

## Скачивание и проверка

Источник (HuggingFace): <https://huggingface.co/onnx-community/GLiNER2.5-Decide-ONNX>

```bash
./gradlew downloadDecisionModel
```

Задача качает три файла в `<workspace>/models/decision/` (каталог настраивается
`-PdecisionModelDir=...`), проверяет sha256 и пропускает уже корректные файлы:

| Файл | Размер, Б | sha256 |
|---|---|---|
| `model_fp16.onnx` | 288 706 | `5daddfd5d3af5d5c29c8380f1f14522167f45e5a49cd001d0221259e1addf871` |
| `model_fp16.onnx_data` | 872 044 544 | `5a3250320f27f77a07f341432b91db5b185fe2305ed3727bb6d6306904c3f07b` |
| `tokenizer.json` | 8 333 952 | `3ad87d9ffe669147063e70850927dd2da90249e2acc5c8527f1eb65df467bcc8` |

Проверить вручную: `shasum -a 256 <файл>`.

## Настройка

Путь к модели — `remembrancer.decision.model-path`. Относительное значение разрешается
от корня workspace; абсолютное используется как есть. Дефолт:
`models/decision/model_fp16.onnx`.

Путь к токенизатору — `remembrancer.decision.tokenizer-path`. Дефолт:
`models/decision/tokenizer.json`.

Число intra-op потоков CPU — `remembrancer.decision.threads` (по умолчанию 1).

## Проверка

При наличии обоих файлов модели приложение при старте загружает модель и прогревает её,
выводя в лог `load_ms`, latency и имена/формы входов-выходов. При наличии `tokenizer.json` —
загружает токенизатор и логирует `tokenizer_load_ms` (spike 00/08: ~277 мс). При отсутствии
файлов загрузка откладывается; критичность проверяется pre-flight (Phase 6).
