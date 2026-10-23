# 00-08. Spike внешних зависимостей

## Мета

| Поле | Значение |
|---|---|
| Шаг | `00-08` |
| Фаза | Phase 0 — Скелет и spike внешних зависимостей |
| Сложность | средняя |
| Обязательность | обязательный |
| Зависит от | `00-01` … `00-07` (полный каркас Phase 0) |
| Разблокирует | Phase 1+; **предусловие** для Phase 3, 7, 13, 17, 18 |

## Цель

До начала Phase 1 выполнить короткие проверки **критичных для архитектуры внешних зависимостей**, у которых работоспособность в заявленном стеке не подтверждена априори. Ошибка обнаружения в поздних фазах дорого стоит: переписывать уже готовые компоненты. После шага:

- Каждая из 7 проверок имеет явный **PASS** или **FAIL**.
- При **FAIL** — соответствующая фаза пересматривается (`ROADMAP.md`, `DECISIONS.md`) **до** её начала.
- В `ralph/DECISIONS.md` зафиксирован отчёт по каждому пункту с фактическими результатами.

**Spike — не production-код.** Проверки выполняются как одноразовые Java-классы, JUnit-тесты или shell-команды в директории `spikes/`. Результаты — в `ralph/DECISIONS.md`; артефакты могут быть удалены после проверки.

## Ссылки

**Требования:** NFR-P-01 (Java 25, Spring Boot 4.x), NFR-P-03 (SQLite), NFR-P-04 (Docker не требуется), NFR-P-06 (Python, Node.js, uvx не требуются), NFR-R-04 (fail-fast), NFR-C-04 (Windows: Whisper требует AVX2/FMA/F16C).

**Решения:** D-SPIKE-EXTERNAL-DEPS (spike внешних зависимостей в Phase 0), D-GLINER-ONNX-SETUP (GLiNER2.5-Decide setup), D-SQLITE-VEC-EXTENSION (загрузка `vec0`), D-CHAT-MEMORY-SCHEMA-LOCK (фиксация версии Spring AI + интеграционный тест на `chat_memory`), D-PLANTUML-ELK (ELK встроен в `plantuml.jar` с 1.2024.6), D-WHISPER-JPACKAGE (Whisper JNI), D-MERMAID-REPLACED-ADDENDUM (JFreeSVG для SVG-экспорта), D-NLI-CRITICAL-IF-REFLECTION (NLI критична при `reflection.enabled=true`), D-EMBEDDINGS-LOCAL-ONLY (эмбеддинги всегда локальные).

**Инварианты:** — (spike — не про инварианты, а про подтверждение внешних фактов).

**Разделы:** `ROADMAP.md §3` (Phase 0), `ROADMAP.md §24` (порядок и зависимости), `ARCHITECTURE.md §11` (Decision-слой), `ARCHITECTURE.md §10` (NLI-слой), `ARCHITECTURE.md §12` (Media), `ARCHITECTURE.md §13` (Voice), `ARCHITECTURE.md §17` (ChatMemory и архив), `ARCHITECTURE.md §25` (упаковка).

**Вне области:** реализация сервисов на основе проверенных зависимостей — Phase 3, 7, 13, 17, 18. Spike не пишет код для production.

---

## Содержание

### Общие правила

1. **Изоляция.** Каждая проверка выполняется в отдельной директории `spikes/<name>/`, не в `src/main/`.
2. **Одноразовость.** Артефакты spike могут быть удалены после фиксации результатов в `ralph/DECISIONS.md`.
3. **Точки отказа.** При FAIL — не «пробуем обойти», а фиксируем FAIL и обновляем `DECISIONS.md` / `ROADMAP.md` до начала зависимой фазы.
4. **Формат отчёта.** Для каждой проверки:
   - **Гипотеза:** что должно работать.
   - **Метод:** что проверялось (код, команда).
   - **Результат:** PASS / FAIL + фактические значения (версия, latency, RAM).
   - **Следствие:** если FAIL — какое решение пересматривается.
5. **Время.** Spike не должен затягиваться. Максимум — 1–2 вечера на все 7 проверок. Если проверка не даёт результата за разумное время — фиксируется FAIL / «не подтверждено» с последствиями.

---

### Spike 1. GLiNER2.5-Decide: ONNX-модель, DeBERTa-v3 tokenizer, latency, RAM

**Зачем:** Phase 3 зависит от `DecisionService`; greeting-router, guardrails, confidence gating — критичны (FR-JEV-04, FR-G-02).

**Гипотеза** (D-GLINER-ONNX-SETUP):
- ONNX-модель `onnx-community/GLiNER2.5-Decide-ONNX` доступна и лицензирована под Apache-2.0.
- DeBERTa-v3-large энкодер совместим с ONNX Runtime Java API.
- Tokenizer DeBERTa-v3 работает в Java (DJL или собственная реализация).
- Latency `choose`/`score`/`noul` ~167 мс (p50, 64 токена, CPU) — гипотеза; измерено в spike 00/08: ~385 мс.
- Загрузка модели в память ~1.5 ГБ RAM.
- 340M параметров.

**Метод:**

1. Проверить доступность модели на Hugging Face: имя, лицензия, размер.
2. Скачать ONNX-файл (`model.onnx`, `tokenizer.json`, `config.json`).
3. Загрузить в ONNX Runtime Java (отдельный spike-класс с `OrtEnvironment`, `OrtSession`).
4. Прогнать 10–20 примеров на `choose` (topic selection), замерить latency.
5. Замерить RSS до и после загрузки модели.
6. Проверить работу DeBERTa-v3 tokenizer: если DJL — проверить, что модель есть в DJL Model Zoo; если нет — оценить объём собственной реализации.

**Артефакт:** `spikes/gliner/` — Java-класс + результаты (время, RAM).

**Возможные исходы:**

| Результат | Следствие |
|---|---|
| PASS | Phase 3 идёт по плану |
| FAIL (нет модели) | Пересмотреть `D-GLINER-ONNX-SETUP`; искать альтернативу: другая ONNX-модель, встроенные `ChatClient` решения, LLM-based router |
| FAIL (tokenizer) | Оценить объём реализации tokenizer; либо перейти на модель с более простым tokenizer |
| FAIL (latency / RAM) | Пересмотреть `D-GLINER-PARALLEL-GUARDRAILS` (может не работать при высокой latency); уточнить требования к RAM |

---

### Spike 2. `sqlite-vec` в jpackage-сборке

**Зачем:** Phase 2+ зависит от `vec_embeddings`; Phase 13 (`jpackage`) должен упаковать native-библиотеки так, чтобы `load_extension` работал в упакованном приложении.

**Гипотеза** (D-SQLITE-VEC-EXTENSION):
- Native-библиотеки `vec0.so` / `vec0.dylib` / `vec0.dll` могут быть загружены из `app/native/` (в jpackage).
- `enableLoadExtension(true)` + `load_extension("vec0")` работает в dev и в jpackage.
- На целевой ОС (Linux / macOS / Windows) загрузка проходит без SIP-ограничений, `\\?\`-префиксов, конфликтов кэша.

**Метод:**

1. **Dev-режим (проверено в `00-03`).** Уже работает.
2. **Jpackage-проба.** Собрать минимальный `jpackage`-образ с JavaFX-приложением + `vec0.*` в `app/native/`.
3. Запустить образ; проверить `SELECT vec_version()`.
4. Проверить на каждой ОС (если доступна).

**Артефакт:** `spikes/sqlite-vec-jpackage/` — минимальный build.gradle + Gradle-задача `jpackage`.

**Возможные исходы:**

| Результат | Следствие |
|---|---|
| PASS на всех ОС | Phase 13 идёт по плану |
| FAIL (Linux/macOS) | Проверить пути извлечения, права доступа; возможно — пересмотреть подход извлечения |
| FAIL (Windows: `\\?\`) | Нормализовать путь в `NativeLibraryLoader` перед `load_extension` |
| FAIL (macOS SIP) | Проверить подпись `.dylib`; может потребовать пересмотра `jpackage`-конфигурации |

---

### Spike 3. NLI ONNX: конвертация, tokenizer

**Зачем:** Phase 7 зависит от `NliService`; детекция противоречий — критична (FR-R-03, `D-NLI-CRITICAL-IF-REFLECTION`).

**Гипотеза:**
- Модель `cointegrated/rubert-base-cased-nli-threeway` доступна на Hugging Face.
- Может быть сконвертирована в ONNX (через `optimum` или аналог) — **на этапе сборки**, не в рантайме.
- Токенизация русских текстов работает в Java (DJL или собственная реализация).
- ONNX Runtime Java успешно исполняет инференс.

**Метод:**

1. Скачать модель с Hugging Face (PyTorch или safetensors).
2. Сконвертировать в ONNX (spike — вне Java; Python допустим в dev, **но не в рантайме приложения**).
3. Загрузить ONNX-модель в ONNX Runtime Java.
4. Токенизировать 5–10 пар русских текстов, получить классификацию `entailment` / `contradiction` / `neutral`.
5. Замерить latency на CPU.

**Артефакт:** `spikes/nli/` — конвертированная модель + Java-класс + примеры.

**Возможные исходы:**

| Результат | Следствие |
|---|---|
| PASS | Phase 7 идёт по плану |
| FAIL (модель недоступна) | Искать альтернативу: другая NLI-модель, LLM-based contradiction detection (противоречит D-NLI-CRITICAL-IF-REFLECTION) |
| FAIL (конвертация) | Использовать другую модель с готовым ONNX |
| FAIL (tokenizer) | Оценить объём реализации; возможно — использовать более простой токенизатор |

**Примечание:** конвертация — вне Java, но результат (ONNX-файл) — в `src/main/resources/models/nli/`. В рантайме приложения Python **не нужен** (NFR-P-06).

---

### Spike 4. PlantUML ELK

**Зачем:** Phase 17 зависит от `DiagramService`; Graphviz **не должен требоваться** (D-PLANTUML-ELK).

**Гипотеза:**
- ELK (Eclipse Layout Kernel) встроен в `plantuml.jar` с версии 1.2024.6.
- Graphviz не требуется для sequence/activity/gantt/mindmap.
- SVG-рендеринг работает headless.

**Метод:**

1. Подключить `plantuml.jar` версии ≥ 1.2024.6.
2. Сгенерировать несколько диаграмм:
   - sequence,
   - activity,
   - mindmap (требует ELK),
   - class (не требует ELK, но проверить).
3. Проверить, что ELK используется (логи `PlantUML` — не `graphviz`).
4. Убедиться, что Graphviz **не** установлен на машине.
5. Замерить latency рендеринга.

**Артефакт:** `spikes/plantuml/` — Java-класс + сгенерированные SVG.

**Возможные исходы:**

| Результат | Следствие |
|---|---|
| PASS | Phase 17 идёт по плану |
| FAIL (ELK не встроен) | Пересмотреть `D-PLANTUML-ELK`; либо включить ELK отдельно (`plantuml-epl` или аналог), либо принять требование Graphviz, либо сменить инструмент |
| FAIL (SVG) | Проверить `plantuml.jar` для headless; возможно — использовать `-Djava.awt.headless=true` |

---

### Spike 5. JFreeChart SVG через JFreeSVG

**Зачем:** Phase 17 зависит от `ChartService`; SVG **не поддерживается** JFreeChart из коробки; нужен `JFreeSVG` (D-MERMAID-REPLACED-ADDENDUM).

**Гипотеза:**
- JFreeChart + JFreeSVG работают вместе в headless-режиме.
- SVG-экспорт возможен для bar/line/pie.
- PNG-экспорт не требует дополнительных зависимостей.

**Метод:**

1. Подключить `jfreechart` и `jfreesvg`.
2. Сгенерировать диаграмму bar и line; экспортировать в SVG и PNG.
3. Проверить корректность SVG (открывается в браузере, рендерится).
4. Запустить без `DISPLAY` (`-Djava.awt.headless=true`).

**Артефакт:** `spikes/jfreechart/` — Java-класс + сгенерированные файлы.

**Возможные исходы:**

| Результат | Следствие |
|---|---|
| PASS | Phase 17 идёт по плану |
| FAIL (jfreesvg) | Найти альтернативу: Batik (заменён), другой SVG-экспорт, или ограничиться PNG |
| FAIL (headless) | Проверить `HeadlessException`; возможно — пересмотреть библиотеку |

---

### Spike 6. Whisper JNI на Java 25

**Зачем:** Phase 18 зависит от `SttService`; Whisper JNI — native-библиотека (D-WHISPER-JPACKAGE).

**Гипотеза:**
- `GiviMAD/whisper-jni` работает на Java 25.
- Модель `ggml-base` загружается, аудио распознаётся.
- Native-библиотеки извлекаются из JAR и загружаются через `System.load()`.
- Windows требует AVX2/FMA/F16C; на Linux/macOS — без ограничений.

**Метод:**

1. Подключить `whisper-jni` как `runtimeOnly`.
2. Загрузить модель `ggml-base` (через `ggml`).
3. Подать тестовое аудио (WAV 16 кГц моно).
4. Получить текст.
5. Проверить на целевой ОС (если доступна).

**Артефакт:** `spikes/whisper/` — Java-класс + тестовое аудио.

**Возможные исходы:**

| Результат | Следствие |
|---|---|
| PASS | Phase 18 идёт по плану |
| FAIL (Java 25) | Оценить совместимость `whisper-jni` с Java 25; возможно — ждать обновления библиотеки или использовать альтернативу |
| FAIL (модель) | Проверить доступность `ggml-base`; рассмотреть `ggml-small` или другие размеры |
| FAIL (Windows CPU) | Задокументировать требование AVX2/FMA/F16C (уже в NFR-C-04) |

---

### Spike 7. `chat_memory` с фиксированной версией Spring AI

**Зачем:** Phase 1 зависит от `chat_memory` (FR-D-02, I-15); схема создаётся Flyway (`D-FLYWAY-CHAT-MEMORY`), версия Spring AI зафиксирована (`D-CHAT-MEMORY-SCHEMA-LOCK`).

**Гипотеза:**
- Точная схема `chat_memory` для выбранной версии Spring AI доступна.
- Flyway создаёт совместимую схему.
- `JdbcChatMemoryRepository` корректно пишет и читает.
- Только роли `user`/`assistant` сохраняются (I-15).

**Метод:**

1. Зафиксировать точную версию Spring AI в Version Catalog.
2. Найти DDL `chat_memory` для этой версии (документация / release notes / исходники).
3. Включить DDL в `V1__init.sql` (`00-04`).
4. Написать интеграционный тест:
   - Flyway применяет миграцию,
   - `JdbcChatMemoryRepository` пишет два сообщения (`user`, `assistant`),
   - читает их в правильном порядке,
   - при попытке записи `tool` — не сохраняется или вызывает ошибку (по контракту).

**Артефакт:** `src/test/java/.../ChatMemoryIT.java`.

**Возможные исходы:**

| Результат | Следствие |
|---|---|
| PASS | Phase 1 идёт по плану |
| FAIL (schema mismatch) | Обновить `V1__init.sql` под фактическую схему Spring AI; зафиксировать в `DECISIONS.md` |
| FAIL (repository) | Проверить конфигурацию `JdbcChatMemoryRepository`; возможно — использовать свой репозиторий |
| FAIL (tool-calls сохраняются) | Проверить настройки фильтрации; иначе — кастомный `ChatMemory` |

---

### Формат отчёта в `ralph/DECISIONS.md`

После завершения всех 7 spike — добавить в `ralph/DECISIONS.md` раздел:

```markdown
## Spike внешних зависимостей (Phase 0, шаг 00-08)

Дата: YYYY-MM-DD
Окружение: <OS>, <RAM>, <CPU>

### 1. GLiNER2.5-Decide
- Гипотеза: модель, tokenizer, latency ~167 мс, RAM ~1.5 ГБ. Измерено: latency p50 ~385 мс.
- Результат: PASS / FAIL
- Факты: <версия модели, latency p50, RSS>
- Следствие: —

### 2. sqlite-vec в jpackage
- ...
```

**Правило:** если хотя бы один spike — FAIL, затронутая фаза **не начинается** до обновления `DECISIONS.md` / `ROADMAP.md`.

---

### Порядок выполнения

1. **Spike 7 (chat_memory)** — самый критичный, потому что Phase 1 сразу использует.
2. **Spike 1 (GLiNER)** — определяет Phase 3 (greeting-router).
3. **Spike 3 (NLI)** — определяет Phase 7 (рефлексия).
4. **Spike 2 (sqlite-vec в jpackage)** — определяет Phase 13.
5. **Spike 4 (PlantUML ELK)** — определяет Phase 17.
6. **Spike 5 (JFreeChart SVG)** — определяет Phase 17.
7. **Spike 6 (Whisper JNI)** — определяет Phase 18.

**Правило:** spike 1 и 3 — критические для MVP (Phase 3, 7). Spike 4–6 — для Phase 17, 18 (позже). Если spike 4–6 не пройдены, но Phase 1–16 реализованы — MVP может считаться частично завершённым; spike 1 и 3 должны быть PASS или иметь обновлённый план.

---

## Критерий завершения

1. Все 7 spike-проверок выполнены (PASS / FAIL).
2. Отчёт по каждой — в `ralph/DECISIONS.md`.
3. При FAIL — обновлены `DECISIONS.md` / `ROADMAP.md`; затронутые фазы пересмотрены.
4. `./gradlew build` по-прежнему работает.
5. Интеграционный тест `chat_memory` (spike 7) — в `src/test/`; входит в сборку.
6. `spikes/` может быть удалена после фиксации результатов (не входит в production).

---

## Что НЕ делается

- **Не реализуются** сервисы на основе проверенных зависимостей (`DecisionService`, `NliService`, `DiagramService`, `ChartService`, `SttService`, `TtsService`) — соответствующие фазы.
- **Не финализируется** `jpackage` — Phase 13.
- **Не создаются** production-промпты для задач — по мере разработки.
- **Не пишется** код в `src/main/`, кроме интеграционного теста `chat_memory` (spike 7).
- **Не добавляются** модели в `src/main/resources/models/` (кроме `chat_memory`-теста; модели NLI, GLiNER, Whisper — Phase 7, 3, 18).
- **Не подключается** `DecisionService`, `NliService` в оркестратор — соответствующие фазы.
- **Не создаётся** `ChatMemory` (Spring AI) — Phase 1.

---

## Примечания и риски

**Риск 1. Время.** Spike может затянуться. **Правило:** максимум 1–2 вечера. Если spike не даёт результата за это время — фиксируется FAIL, идёт пересмотр плана. Лучше обнаружить проблему сейчас, чем в середине Phase 3.

**Риск 2. Скачивание моделей.** Модели GLiNER, NLI, Whisper — сотни МБ. Проверить доступность Hugging Face, лицензии, стабильность. Если модель временно недоступна — отложить spike, зафиксировать в `ralph/BLOCKED.md`.

**Риск 3. Кросс-платформенность.** Spike 2 (jpackage) и 6 (Whisper) зависят от ОС. Если разработка — только на Linux, проверка на macOS/Windows откладывается. Но тогда риск в Phase 13 и 18 — выше.

**Риск 4. Python для конвертации.** Spike 3 (NLI) требует Python для конвертации модели. **В рантайме** Python не нужен (NFR-P-06). Конвертация — одноразовая операция на dev-машине; результат — ONNX-файл в ресурсах.

**Риск 5. Java 25 и native-библиотеки.** Все spike с native-библиотеками (`sqlite-vec`, Whisper, ONNX Runtime) зависят от совместимости с Java 25. Если что-то не работает — возможно, придётся ждать обновления библиотеки или искать альтернативу.

**Риск 6. GLiNER2.5-Decide — критичен.** Если spike 1 провален, весь `decision`-слой пересматривается: `D-LAYA-REPLACED`, `D-DECISION-SCOPE`, `D-GLINER-ONNX-SETUP`. Это большое изменение — затрагивает Phase 3, 19, `ARCHITECTURE §11`, `DECISIONS`, `REQUIREMENTS` (FR-JEV-*), `WORKFLOWS WF-21`.

**Риск 7. NLI — критичен.** Если spike 3 провален, `D-NLI-CRITICAL-IF-REFLECTION` пересматривается. Возможные варианты: другая NLI-модель, LLM-based contradiction detection (при этом падает `D-NLI-NOT-CRITICAL`-наследник, `FR-R-03`, `WORKFLOWS WF-3`).

**Риск 8. Отсутствие тестов.** Spike — не тесты. Он даёт **факт**: работает / не работает. Production-проверки (интеграционные тесты) появятся в Phase 6 (`06-01`), Phase 12 (`12-01`).

**Риск 9. Преждевременная оптимизация.** Не пытаться улучшать в spike. Задача — ответить «работает / не работает» и зафиксировать факты.

---

## Связанные шаги

- **Предыдущий:** `00-07-chat-form.md` — чат-форма с вызовом LLM.
- **Следующий:** Phase 1 (`01-01-chat-history.md`) — история в `chat_memory` и `messages`.
- **Разблокирует:** Phase 3, 7, 13, 17, 18 — при условии, что соответствующие spike пройдены.
- **При FAIL:** обновление `ralph/DECISIONS.md`, `DECISIONS.md`, `ROADMAP.md` до начала зависимой фазы.