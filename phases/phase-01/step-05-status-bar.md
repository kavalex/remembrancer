# 01-05. Статус-бар с состоянием LLM

## Мета

| Поле | Значение |
|---|---|
| Шаг | `01-05` |
| Фаза | Phase 1 — Диалог и raw-persist |
| Сложность | низкая |
| Обязательность | обязательный |
| Зависит от | `01-01` … `01-04` (история, стриминг, raw-persist, завершение сессии) |
| Разблокирует | Phase 2 (`02-01` — суммаризация), `06-05` (отображение очереди в статус-баре), `06-04` (фоновая проверка LLM → статус-бар) |

## Цель

Добавить в `MainWindow` компонент `StatusBar` (нижняя панель окна), который показывает состояние LLM («Ollama: OK» / «Ollama: ERROR») и имя активной модели. Состояние обновляется при открытии окна (pre-flight уже пройден → OK) и по итогам каждого вызова LLM из диалога. **Последний шаг Phase 1.**

**Границы:** на этом шаге статус-бар отражает **только** состояние LLM и модель. Количество отложенных операций и шаг текущей операции (полный NFR-U-05) — Phase 6 (`06-04`, `06-05`); прогресс рефлексии — Phase 6/7.

## Ссылки

**Требования:** NFR-U-05 («Статус-бар: состояние LLM, модель, очередь, шаг текущей операции» — здесь реализуются первые два компонента), NFR-U-01 (всё в одном окне), NFR-U-07 / FR-I18N-01 (все UI-строки в `ResourceBundle`).

**Решения:** D-DIALOG-NO-QUEUE / I-22 (сбой LLM → ошибка в UI, **без** `pending_operations` — статус-бар лишь отражает состояние, не является очередью), D-FAIL-FAST (функциональный сбой → ERROR, не тихий WARN), D-A6 (провайдер/модель меняются настройкой — статус-бар показывает фактическую модель из конфигурации).

**Инварианты:** I-22 (диалог не ставится в очередь — статус-бар не создаёт фоновых повторов).

**Разделы:** `ARCHITECTURE.md §3` (компонент `StatusBar`: «Состояние LLM, модель, количество отложенных операций, шаг текущей операции»; обновление UI из фоновых потоков — только `Platform.runLater`), `ROADMAP.md §4` («Статус-бар с состоянием LLM»; критерий фазы — статус-бар «Ollama: OK»), `WORKFLOWS.md WF-1 §3.3` (LLM недоступна при отправке → ERROR), `REQUIREMENTS.md §2.1` (FR-D-01, FR-D-03), `REQUIREMENTS.md §2.19` (FR-I18N-01).

**Вне области:** счётчик очереди `pending_operations` и команды `/pending`/`/retry` (`06-05`), фоновый `ResourceMonitor` раз в 30 сек (`06-04`), отображение `processing.step` (`06-06`), прогресс рефлексии в статус-баре (Phase 6/7, D-REFLECTION-NON-BLOCKING-UI), `OverlayBlocker` (`06-06`), `DiagnosticScreen` (уже есть, `00-06`).

---

## Содержание

### 1. Что уже есть (после `01-01` … `01-04` и Phase 0)

- `MainWindow` (`ui/`): `BorderPane root`, `center = chatView.getRoot()`; **`bottom` свободен** — туда встанет статус-бар. Открывается по `MainWindowReadyEvent` только после **успешного** pre-flight (`00-06`).
- `StartupChecker` (`services/`) + `OllamaTagsClient`/`OllamaTags` (`web/`): проверка доступности Ollama (`GET /api/tags`) и наличия модели на старте; результат критичен — при FAIL окно не открывается (`DiagnosticScreen`).
- `ChatController` (`ui/`): стриминг (`01-02`), запись реплик через `RawPersistService` (`01-03`), `chatView.setBusy(true/false)` в обоих терминальных исходах; ошибки LLM — `chatView.showError(...)` внутри `Platform.runLater`.
- `ChatView` (`ui/`): `appendUser`, `appendAssistant`, `appendAssistantChunk`, `endAssistant`, `showError`, `clearError`, `setBusy`, кнопка «Завершить сессию» (`01-04`); ленивое построение контролов (`ensureBuilt()`).
- `SessionEndService` (`services/`) — завершение сессии (`01-04`); к статус-бару не подключается.
- Имя модели: `spring.ai.ollama.chat.options.model` (читается в `StartupChecker` через `@Value`); провайдер — `RemembrancerProperties.Llm.provider` (`properties/`, default `ollama`).
- i18n: `I18n` + `messages_ru.properties` / `messages_en.properties`; ключей с префиксом `status.*` **нет**.
- `StatusBar` **не существует** (отложено из `00-07`, подтверждено в `«Что НЕ делается»` шагей `01-02`/`01-03`).

### 2. `StatusBar` — компонент

**Расположение:** `src/main/java/kavalex/remembrancer/ui/StatusBar.java`.

**Контракт:**

```java
@Component
public class StatusBar {
    /** Панель для root.setBottom(...); ленивое построение — паттерн ChatView. */
    HBox getRoot();

    /** "Ollama: OK" (деталь — необязательно, напр. baseUrl). */
    void setLlmOk();

    /** "Ollama: ERROR: <message>". */
    void setLlmError(String detail);

    /** Имя модели, напр. "qwen2.5:14b-instruct". */
    void setModel(String model);
}
```

**Устройство:**

1. Ленивое построение контролов (`ensureBuilt()`), как в `ChatView`: Spring-бин создаётся до инициализации JavaFX toolkit — создание `Label` в конструкторе упадёт.
2. Поля: `Label llmLabel` (состояние LLM), `Label modelLabel` (модель). Компоновка — `HBox(12, llmLabel, modelLabel)` с `-fx-padding: 4 8 4 8`, разделитель `Label("|")` не обязателен.
3. Цветовая индикация (inline style, как `ChatView.errorLabel`): OK — `#2e7d32`, ERROR — `#b00020`.
4. Все тексты — через `I18n.get(...)`; параметры подставляются через `MessageFormat`-подход (`I18n` уже используется в `ChatView`).
5. Начальное состояние до первого вызова: текст из i18n `status.llm.unknown` (нейтральное), `model` пустой — компонент не должен «врать» OK до того, как его установили.

**Правило:** все публичные методы вызываются из JavaFX Application Thread (вызывающий код оборачивает в `Platform.runLater`).

### 3. Встраивание в `MainWindow`

**Изменения в `ui/MainWindow.java`:**

1. Инжектить `StatusBar statusBar`.
2. В `onMainWindowReady(...)`: `root.setBottom(statusBar.getRoot())`.
3. **Начальная инициализация:** окно открывается только после успешного pre-flight → сразу `statusBar.setLlmOk()` и `statusBar.setModel(modelName)`. Имя модели — `@Value("${spring.ai.ollama.chat.options.model:qwen2.5:14b-instruct}")` в `MainWindow` (тот же default, что в `StartupChecker`) — **не дублировать** чтение в новый бин.

`center` (`chatView.getRoot()`) не меняется; `bottom` был свободен — конфликта с вводом чата нет (`ChatView` держит свой `BorderPane` со строкой ввода внутри `center`).

### 4. Обновление состояния из диалога

**Изменения в `ui/ChatController.java`:** инжектить `StatusBar`.

| Событие | Действие |
|---|---|
| Ответ получен (успешный стрим, `onComplete`) | в существующем `Platform.runLater` → `statusBar.setLlmOk()` |
| Ошибка LLM (`onError`) | в существующем `Platform.runLater` → `statusBar.setLlmError(ex.getMessage())` вместе с `chatView.showError(...)` |
| Отмена подписки (shutdown, `01-02` §5) | без изменения статуса — не результат проверки LLM |

- Статус-бар — **вторичный** индикатор: `chatView.showError` остаётся источником подробностей (NFR-U-03); статус-бар краток («Ollama: ERROR»).
- Никаких фоновых повторов и записей в `pending_operations` (D-DIALOG-NO-QUEUE, I-22): статус-бар только отображает.
- Запись в `messages` при ошибке не меняется (уже обработано в `01-03`).

### 5. i18n — новые ключи

В `messages_ru.properties` / `messages_en.properties`:

| Ключ | RU | EN |
|---|---|---|
| `status.llm.ok` | `Ollama: OK` | `Ollama: OK` |
| `status.llm.error` | `Ollama: ERROR` | `Ollama: ERROR` |
| `status.llm.unknown` | `Ollama: —` | `Ollama: —` |
| `status.model` | `Модель: %s` | `Model: %s` |

- Текст `Ollama: OK` задан ROADMAP §4 (критерий фазы) — сохранить дословно в RU-версии.
- Прогресс-индикатор «думаю/стримится» в статус-бар **не** добавляется — busy-состояние уже у `sendButton`/`inputField` (`setBusy`).

### 6. Порядок инициализации

1. `StatusBar` создаётся как `@Component` (лениво строит контролы при первом `getRoot()`).
2. `MainWindow.onMainWindowReady` → `root.setBottom(statusBar.getRoot())` → `setLlmOk()` + `setModel(...)`.
3. `ChatController` инжектит `StatusBar` и обновляет его по итогам запросов.

`StatusBar` не зависит от Spring-контекста в рантайме (кроме `I18n`) — циклов нет.

### 7. Тестовые сценарии

**Сценарий А. Старт:**

1. `./gradlew run` при живой Ollama.
2. Внизу окна видна полоса: `Ollama: OK | Модель: qwen2.5:14b-instruct` (или из конфига).

**Сценарий Б. Сбой LLM:**

1. Остановить Ollama.
2. Отправить сообщение → ошибка в чате (`chatView.showError`), статус-бар → `Ollama: ERROR`.
3. В `pending_operations` записи нет (проверка SQL: таблица пуста).
4. Запустить Ollama, отправить снова → ответ приходит, статус-бар возвращается к `Ollama: OK`.

**Сценарий В. Смена модели:**

1. `./gradlew run --args="--spring.ai.ollama.chat.options.model=qwen2.5:7b-instruct"`.
2. В статус-баре имя новой модели.

---

## Критерий завершения

```bash
./gradlew run
# Ожидаемое поведение: внизу MainWindow — статус-бар «Ollama: OK» и имя модели
# (ROADMAP §4, критерий фазы: «статус-бар Ollama: OK»).
```

```bash
grep -rn "status.llm.ok" src/main/resources/messages_ru.properties src/main/resources/messages_en.properties
# Ожидание: по одному совпадению в каждом файле (i18n, FR-I18N-01).
```

```bash
grep -rn "setBottom" src/main/java/kavalex/remembrancer/ui/MainWindow.java
# Ожидание: непустой вывод — StatusBar встроен в корневой BorderPane.
```

Ручная проверка: остановить Ollama → отправить сообщение → статус-бар `Ollama: ERROR`; после восстановления Ollama и успешного ответа → снова `Ollama: OK`. Запись в `pending_operations` при сбое отсутствует (I-22).

---

## Что НЕ делается

- **Не реализуется** счётчик очереди в статус-баре — `06-05` (отображение `pending_operations`, команды `/pending`, `/retry`).
- **Не создаётся** фоновая периодическая проверка LLM (`ResourceMonitor`, раз в 30 сек) — `06-04`.
- **Не отображается** `processing.step` / прогресс текущей операции — `06-06` (`OverlayBlocker`); прогресс рефлексии в статус-баре — Phase 6/7.
- **Не создаётся** `OverlayBlocker` — `06-06`.
- **Не добавляется** запись в `pending_operations` при сбое диалога — никогда (D-DIALOG-NO-QUEUE, I-22).
- **Не меняется** логика ошибок в чате (`chatView.showError`) — статус-бар не заменяет `errorLabel` (NFR-U-03).
- **Не трогаются** `StartupChecker`, `DiagnosticScreen`, splash (`00-06`); интеграция статус-бара с pre-flight — `06-01`.
- **Не создается** переключатель языка/настроек в статус-баре — Phase 14 (`14-03`).
- **Не реализуются** `TopicTreeView` и заголовок темы в шапке — Phase 3 (`03-07`).

---

## Примечания и риски

**Риск 1. «Ollama: OK» после старта может устареть.** Pre-flight пройден на открытии окна; если Ollama упадёт до первого сообщения, статус останется OK до первой ошибки. Это осознанный компромисс шага: полный мониторинг — `ResourceMonitor` (`06-04`). Допустимо зафиксировать в `ralph/DECISIONS.md`, если потребуется уточнение.

**Риск 2. Провайдер ≠ Ollama.** D-A6 допускает смену провайдера настройкой; текст `status.llm.ok` захардкожен как «Ollama: …» (требование ROADMAP §4). Если появится не-Ollama провайдер — параметризовать префикс через i18n/конфиг; на этом шаге не делать.

**Риск 3. Ленивое построение.** `StatusBar` строит контролы в `getRoot()`/сеттерах, а не в конструкторе — иначе падение до инициализации JavaFX toolkit (паттерн и риск уже описаны в `ChatView`, `00-07`).

**Риск 4. Двойной источник имени модели.** `@Value` дублируется в `MainWindow` и `StartupChecker`. При смене default-значения править оба; вынос в общий бин — не усложнять шаг, при необходимости описать в `ralph/DECISIONS.md`.

---

## Связанные шаги

- **Предыдущий:** `01-04-end-session.md` — завершение сессии, ZIP, crash-сценарий.
- **Далее:** Phase 2 (`02-01-summarize-task.md`) — суммаризация после завершения сессии.
- **Связано:** `00-06-splash-llm.md` (pre-flight LLM — источник начального OK), `06-04-auto-retry.md` (`ResourceMonitor` → статус-бар), `06-05-pending-ui.md` (счётчик очереди в статус-баре), `06-06-overlay-blocker.md` (шаг операции в статус-баре), `14-02-i18n-polish.md` (полировка ключей `status.*`).
