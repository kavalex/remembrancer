# GLiNER2.5-Decide (ONNX)

Модель **`onnx-community/GLiNER2.5-Decide-ONNX`** (лицензия Apache-2.0) используется
Decision-слоем (greeting-router, input guardrails, confidence gating) через
ONNX Runtime Java API.

Файл модели ≈832 МБ и **не хранится в git** (D-GLINER-ONNX-SETUP). Каноничное размещение —
этот каталог:

```
<workspace>/models/decision/model.onnx
```

По умолчанию `<workspace>` = `~/.remembrancer`.

## Скачивание

Источник (HuggingFace): <https://huggingface.co/onnx-community/GLiNER2.5-Decide-ONNX>

Нужен файл `model.onnx` (fp16, ~832 МБ). Положите его в этот каталог под именем
`model.onnx`.

Пример (huggingface-cli):

```bash
huggingface-cli download onnx-community/GLiNER2.5-Decide-ONNX model.onnx \
  --local-dir ~/.remembrancer/models/decision
```

Пример (git LFS):

```bash
git lfs install
git clone https://huggingface.co/onnx-community/GLiNER2.5-Decide-ONNX \
  /tmp/gliner-decide
cp /tmp/gliner-decide/model.onnx ~/.remembrancer/models/decision/
```

## Настройка

Путь к модели — `remembrancer.decision.model-path`. Относительное значение разрешается
от корня workspace; абсолютное используется как есть. Дефолт:
`models/decision/model.onnx`.

Число intra-op потоков CPU — `remembrancer.decision.threads` (по умолчанию 1).

## Проверка

При наличии `model.onnx` приложение при старте загружает модель и прогревает её, выводя
в лог `load_ms`, latency и имена/формы входов-выходов. При отсутствии файла загрузка
откладывается; критичность модели проверяется pre-flight (Phase 6).

Tokenizeр (DeBERTa-v3) подключается отдельным шагом (`03-02`).
