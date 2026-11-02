# Шаг 03-02: DeBERTa-v3 tokenizer (по итогам spike 00-08 — DJL)

> **Отменён (D-GLINER-RETIRED).** Шаг описан для DeBERTa-v3 tokenizer (DJL) под GLiNER2.5-Decide. Модель и зависимость `djl-tokenizers` удалены из проекта (D-GLINER-RETIRED); для NLI Phase 7 используется собственная реализация `BertWordPieceTokenizer`.
>
> Актуальная замена: [`phases/phase-03-refocus/`](../phase-03-refocus/README.md).
> Текст ниже сохранён как исторический и не является действующим заданием.

## Мета

| Поле | Значение |
|---|---|
| Шаг | `03-02` |
| Фаза | Phase 3 — Темы и greeting-router (GLiNER2.5-Decide setup) |
| Сложность | средняя |
| Обязательность | обязательный |
| Зависит от | `03-01` (OrtSession/Decision-модель загружена), `00-08` (spike) |
| Разблокирует | `03-03` (DecisionService) |

## Цель

Реализовать DeBERTa-v3-large tokenizer. Реализация фиксируется по итогам spike `00-08`: в DECISIONS уже зафиксирован выбор **DJL `ai.djl.huggingface:tokenizers`** (следствие Spike 1: «собственная реализация не требуется»). Результат шага: тип-безопасный компонент, который переводит строку → `input_ids`/`attention_mask` (+ `token_type_ids`, если требует модель — по spike так и есть) **точно так же, как это ожидает GLiNER2.5-Decide-ONNX**, длина обрезки 512, truncation `LONGEST_FIRST`, round-trip работает.

## Что уже сделано

Прочитано по src/build/DECISIONS — честное состояние:

- Зависимость DJL **ещё нет** в `build.gradle.kts`/`libs.versions.toml` — будет добавлена на этом шаге.
- Spike 00/08 (ralph/DECISIONS.md Spike 1): **DJL `ai.djl.huggingface:tokenizers:0.38.0`** грузит `tokenizer.json`, `tokenizer_load_ms=277`, `maxLength=512`, `truncation=LONGEST_FIRST`; корректные DeBERTa-v3 BPE-id и special-токены (CLS/SEP/PAD, mask attention), decode round-trip работает. Из факта следует: собственная реализация (спека допускала «DJL или собственная») не выбирается — DJL выбран.
- Никакой tokenizer-сущности в коде ещё нет (`kavalex.remembrancer.core` содержит только RetrievalService с Phase 2).
- Модель GLiNER2.5-Decide-ONNX загружается шагом `03-01` — на этом шаге добавляется совместимый токенизатор; словари (`tokenizer.json`/`vocab.txt`) — та же модель-поставка (HuggingFace `onnx-community/GLiNER2.5-Decide-ONNX`), НЕ в git (см. 03-01 § Размещение модели).

## Задачи

1. **Зависимость.** `gradle/libs.versions.toml` + `build.gradle.kts`: `djlTokenizers = "0.38.0"` (`ai.djl.huggingface:tokenizers`). Версия — в Version Catalog, только из toml (правило 00-01).
2. **Компонент.** Новый класс `core/DecisionTokenizer` (имя можно уточнить в 03-03): конструктор принимает путь к `tokenizer.json` (из той же секции `RemembrancerProperties.decision` — путь поставки модели/токенизатора вместе, с согласованностью 03-01); методы: `encode(String) -> Encoding` (`inputIds` long[], `attentionMask` long[], `tokenTypeIds` long[] — форма записи соответствует входам модели), `decode(long[])` (для отладки/тестов); параметры как в spike: `maxLength=512`, `truncation=LONGEST_FIRST`; стратегия паддинга — простой одиночный инференс (batch для parallel-guardrails не нужен, решение за 03-03).
3. **Fail-fast.** Отсутствующий/битый `tokenizer.json` → `IllegalStateException` с путём (аналогично 03-01, D-FAIL-FAST).
4. **Жизненный цикл.** tokenizer — финализующий ресурс DJL (`HuggingFaceTokenizer` implements AutoCloseable) — закрывать при остановке контекста (та же конвенция, что OrtSession в 03-01).
5. **Тесты.** Unit-тесты против реального `tokenizer.json` (если файл присутствует локально; иначе пометить `@Disabled` отсутствием ресурса — честный изолированный тест):
   - BPE-id стабильны: повторный `encode` той же строки даёт те же ids; decode round-trip идентичен исходной строке без special-token мусора.
   - Special-токены: `[CLS]` в начале, `[SEP]` в конце, `[PAD]` в паддинге; attention адекватен маскировке.
   - Обрезка: строка > 512 токенов обрезается; процедура truncation `LONGEST_FIRST` (по spike-критерию; проверяемую строчку можно не воспроизводить в тесте — фиксируем в javadoc).
   - Отсутствие файла → `IllegalStateException` с путём.
6. **Док. Размещение.** `tokenizer.json` в тех же каталогах, что модель (03-01); `.gitignore` уже покрывает каталог.

## Ссылки

- `D-GLINER-ONNX-SETUP` — DeBERTa-v3 tokenizer, критерий выбора «работает на Java 25 + воспроизводимая latency».
- `D-SPIKE-EXTERNAL-DEPS` — spike результат: **DJL выбран; своя реализация не требуется**.
- **FR-JEV-04** — DeBERTa-v3-large энкодер на Java.
- `NFR-P-01`, `NFR-P-06` — Java 25, Python/uvx в runtime не требуются.
- **WF-21** — Decision-слой: tokenizer → OrtSession → типизированный ответ (03-03).
- Spike 00/08 факт-лист — ralph/DECISIONS.md.
- ROADMAP §6 — Phase 3 состав.

## Критерий завершения

1. `./gradlew build` — зелёный.
2. `libs.versions.toml` содержит `djlTokenizers = "0.38.0"` (там же — только версии, не в build.gradle.kts).
3. Unit-тесты: round-trip, special-токены, обрезка 512, fail-fast-сообщение при отсутствующем `tokenizer.json`.
4. Производительность: при загрузке tokenizer логирует `tokenizer_load_ms` (по spike-ориентиру ~277 мс).
5. Дубликатов строк-констант нет: `maxLength=512`, `LONGEST_FIRST` — единственный источник (код константы javadoc'а), а параметры tokenizer.json — источник истины; двойных настроек длины (и в коде, и в config) не появилось.

## Что НЕ делается

- `DecisionService` (`choose`/`score`/`noul`) — `03-03`.
- Интеграция в чат-цепочку и guardrails — `03-05`, `03-06`.
- Нужные инференс-оптимизации: batching, инференс session options, quantization — не в этом шаге (только добавление одного потока CPU было в 03-01).
- NLI-токенизатор (`cointegrated/rubert-base-cased-nli-threeway`, чисто-Java `BertWordPieceTokenizer` по spike) — Phase 7, отдельная собственная реализация (не DJL!) — не смешивать два токенизатора.
