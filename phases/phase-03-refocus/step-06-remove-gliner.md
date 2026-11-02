# Шаг 03-06: Удаление GLiNER2.5-Decide из проекта

## Мета

| | |
|---|---|
| **Шаг** | 03-06 (refocus) |
| **Фаза** | 03 — Refocus |
| **Сложность** | L |
| **Обязательность** | Обязателен |
| **Зависит от** | 03-04, 03-05 |
| **Разблокирует** | 03-07, 03-08 |

## Цель

Убрать модель, её обвязку, зависимости, задачу загрузки, ресурсы и тесты — после того как все три точки применения (greeting-router, input guardrails, confidence gating) переведены на другие механизмы.

## Что уже сделано

Удалено из `src/main/java/kavalex/remembrancer/`:

- пакет `decision/` — 9 классов: `Choice`, `ChoiceOption`, `DecisionModel`, `DecisionService`, `DecisionTokenizer`, `GlinerPrompt`, `LogitConverters`, `Noul`, `TopicCandidate`;
- `config/DecisionModelConfig`, `DecisionModelInitializer`, `DecisionTokenizerConfig`, `DecisionTokenizerInitializer`;
- `services/GuardrailService`.

Удалено из тестов: пакет `decision/` (8 классов) и `services/GuardrailServiceTest`.

Удалены ресурсы: `src/main/resources/models/decision/README.md` (каталог `models/`), `src/test/resources/decision/reference-example.json`.

Сборка: из `build.gradle.kts` убраны `implementation(libs.djl.tokenizers)`, блок `systemProperty` с `remembrancer.test.decision-*`, вся секция `downloadDecisionModel` (`decisionModelDir`, `decisionModelFiles`, `sha256`, задача и неиспользуемые импорты). Из `gradle/libs.versions.toml` — версия `djlTokenizers` и алиас `djl-tokenizers`. В `.gitignore` каталог `models/decision/` убран, правила `*.onnx`/`*.onnx_data` сохранены.

Сохранено осознанно: `implementation(libs.onnxruntime)` (NLI, Phase 7) и `jvmArgs("--enable-native-access=ALL-UNNAMED")` в `Test`/`JavaExec`.

## Задачи

1. **Удалять после переключения, а не до.** Порядок шагов выбран так, чтобы каждый коммит собирался: сначала advisor'ы и `ConfidenceService`, затем координатор, затем роутер, и только потом — сама модель.
2. **Сохранить `onnxruntime`.** Это не часть GLiNER: NLI-модель Phase 7 работает на том же рантайме, а `--enable-native-access` нужен и Whisper.
3. **Убрать задачу загрузки модели.** `downloadDecisionModel` качала 872 МБ по sha256 из Hugging Face; без модели задача бессмысленна, а её наличие в сборке создавало бы ложное впечатление поддерживаемого артефакта.
4. **Не удалять `*.onnx` из `.gitignore`.** Правило общее для всех будущих моделей (NLI, Whisper), а не только для GLiNER.
5. **Зафиксировать причину в документации.** Удаление без записи в `docs/DECISIONS.md` выглядело бы как потеря функциональности; см. `D-GLINER-RETIRED` (шаг 03-09).

## Критерий завершения

- В `src/` и файлах сборки нет `decision/`, `Gliner`, `OrtSession`, `djl`.
- `./gradlew build` зелёный; `onnxruntime` остаётся в зависимостях.
- Каталог `src/main/resources/models/` отсутствует, `test/resources/decision/` отсутствует.
