# GLiNER2.5-Decide (ONNX)

Модель **`onnx-community/GLiNER2.5-Decide-ONNX`** (лицензия Apache-2.0) используется
Decision-слоем (greeting-router, input guardrails, confidence gating) через
ONNX Runtime Java API и DeBERTa-v3 токенизатор (DJL, шаг `03-02`).

Файл модели ≈832 МБ и **не хранится в git** (D-GLINER-ONNX-SETUP). Каноничное размещение —
этот каталог:

```
<workspace>/models/decision/model.onnx          # ONNX-модель (03-01)
<workspace>/models/decision/tokenizer.json      # DeBERTa-v3 токенизатор (03-02)
```

По умолчанию `<workspace>` = `~/.remembrancer`.

## Скачивание

Источник (HuggingFace): <https://huggingface.co/onnx-community/GLiNER2.5-Decide-ONNX>

Нужны файлы `model.onnx` (fp16, ~832 МБ) и `tokenizer.json` (≈8 МБ). Положите их в этот каталог.

Пример (huggingface-cli):

```bash
huggingface-cli download onnx-community/GLiNER2.5-Decide-ONNX model.onnx tokenizer.json \
  --local-dir ~/.remembrancer/models/decision
```

Пример (git LFS):

```bash
git lfs install
git clone https://huggingface.co/onnx-community/GLiNER2.5-Decide-ONNX \
  /tmp/gliner-decide
cp /tmp/gliner-decide/model.onnx /tmp/gliner-decide/tokenizer.json \
  ~/.remembrancer/models/decision/
```

## Настройка

Путь к модели — `remembrancer.decision.model-path`. Относительное значение разрешается
от корня workspace; абсолютное используется как есть. Дефолт:
`models/decision/model.onnx`.

Путь к токенизатору — `remembrancer.decision.tokenizer-path`. Дефолт:
`models/decision/tokenizer.json`.

Число intra-op потоков CPU — `remembrancer.decision.threads` (по умолчанию 1).

## Проверка

При наличии `model.onnx` приложение при старте загружает модель и прогревает её, выводя
в лог `load_ms`, latency и имена/формы входов-выходов. При наличии `tokenizer.json` —
загружает токенизатор и логирует `tokenizer_load_ms` (spike 00/08: ~277 мс). При отсутствии
файлов загрузка откладывается; критичность проверяется pre-flight (Phase 6).
