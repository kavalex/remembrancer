# Шаг 03-07: Темы в UI — дерево тем, заголовок чата, кнопки выбора

## Мета

| Поле | Значение |
|---|---|
| Шаг | `03-07` |
| Фаза | Phase 3 — Определение темы (Topics, GLiNER) |
| Сложность | высокая |
| Обязательность | обязательный |
| Зависит от | `03-04` (TopicRepository, данные), `03-05` (TopicRouter, контракт `TopicDecision`), `01-05` (MainWindow/StatusBar раскладка), `02-05` (SummaryView слева) |
| Разблокирует | `03-08` (команды `/topic` `/topics` `/new`), Phase 4+ (retrieval по темам, L2/L3) |

## Цель

Привязать темы к интерфейсу (WF-6 §8 шаги 6–8, FR-D-07, FR-G-03, FR-G-05):

1. **Дерево тем слева** (ROADMAP §6: «слева в UI дерево тем»): список активных тем, выбор темы — подсказка/навигация.
2. **Заголовок чата с темой** (FR-D-07): текущая тема сессии видна над чатом; обновляется при привязке (авто или выбором).
3. **Кнопки выбора темы** (FR-G-03): когда `TopicRouter` вернул `NeedsSelection(options)` — поверх чата появляется ряд кнопок с кандидатами и спец-опциями «Создать новую тему»/«Без темы» (тексты спец-опций — из WF-6 §8).

## Что уже сделано

- `MainWindow` (ui/MainWindow.java:41-45) — `BorderPane`: `setLeft(summaryView.getRoot())`, `setCenter(chatView.getRoot())`, `setBottom(statusBar.getRoot())`. Слева **занято** `SummaryView` с Phase 2 — раскладку менять нельзя «поверх», нужно честное решение (см. п.1 задач).
- `ChatView` (ui/ChatView.java): `root` — `BorderPane`, реальные методы `getRoot()`, `consumeInput()`, `appendUser/appendAssistant/appendAssistantChunk/endAssistant`, `showError/showInfo/showSessionError/clearError`, `setBusy(boolean)`, билд ленивый (`ensureBuilt` — контекст поднимается в `init()` до старта FX-toolkit, решение 00/07, DECISIONS ≤253). Заголовка (top) в `ChatView` сейчас нет.
- `TopicRouter.route(...)` → `TopicDecision` (03-05): запечатанный контракт `KeepExisting` / `AutoAssign(topicId)` / `NeedsSelection(options)`, где `options` — упорядоченные кандидаты (топ-3 или все темы) + спец-опции текстово ложатся на UI; на шаге 03-05 `NeedsSelection` обработан как NO-OP (INFO-лог) — здесь заменяем NO-OP на полноценный UI.
- `SessionRepository.assignTopic(sessionId, topicId)` (03-05) — UPDATE `sessions.topic_id`; `topicRepository.insert(...)` / `TopicIds.kebab(...)` (03-04) — INSERT `topics` для «Создать новую».
- Темы хранятся только в БД; дефолтный список — seed в `StartupInitializer` (03-04); `topics.display_name` — источник человекочитаемого текста для дерева/кнопок.
- Слой уже выдержан: services/core не форматируют UI-строки; все подписи — ключи i18n (`messages.properties` / `messages_ru.properties` / `messages_en.properties` ×3).

## Задачи

1. **Раскладка левой колонки (явное решение противоречия):** `RootLayout` уточняем через `SplitPane`: `root.setLeft(левая колонка)` — `SplitPane(Orientation.VERTICAL)` с двумя элементами: новая `TopicTreeView` (top) и `SummaryView` (bottom). Уплотнение: пропорция разделителя `TopicTreeView`/`SummaryView` — 0.4/0.6; сохранение пропорции между запусками НЕ требуется. `MainWindow` после этого: `setLeft(topicTreeView.getRoot())` — где `topicTreeView.getRoot()` возвращает готовый `SplitPane` (ui-слой собирает колонку, именно в ui — services ничего о SplitPane не знают).
2. **`ui/TopicTreeView`** (новый компонент, `@Component`, ленивый ensureBuilt как `ChatView`/`SummaryView`):
   - `TreeView<String>` (значение — `display_name` темы; человекочитаемое, из БД — i18n не нужен для самих тем);
   - `refresh()`: `topicRepository.findActive()` → корень («Темы» через i18n-ключ `topic.tree.title`) + вложения-темы; клик по теме — временное выделение/подсветка, привязка к сессии кликом — НЕ требование шага (команды привязки — 03-08 через чат), поэтому двойной клик — NO-OP с INFO в будущем; всё в `Platform.runLater` из фонового чтения БД (чтение через writer-pool, как весь проект — репозитории не переключаются на `readDataSource`, это зафиксировано аудитом фаз 00–02).
   - метод `refresh()` дергается после assign (см. п.4).
3. **Заголовок чата** (FR-D-07): в `ChatView` добавить `top`-часть `BorderPane`: `Label topicLabel` (i18n-ключи `topic.header.none` = «Без темы» / `topic.header` = «Тема: %s`). Метод `setTopicHeader(String displayName | null)`; вызывается из `ChatController` после assign/при открытии сессии. Параметр — `display_name` (человекочитаемое, из БД — НЕ форматировать i18n-оболочкой `topic.header` в services; формат в ui, `String.format(i18n.get("topic.header"), name)` прямо в `ChatView`).
4. **Кнопки выбора темы** (FR-G-03, WF-6 шаги 3/7): в `ChatView` — временный ряд `HBox` кнопок над входом (после `inputRow` или отдельная строка над `inputRow` в том же `BorderPane.center` через `VBox`-обертку: [buttonsRow, inputRow]):
   - `showTopicChoice(List<TopicOption> options)`: кнопка на каждую из `options` (текст — `display_name`) + спец-кнопки: «Создать новую тему» (`topic.choice.create`), «Без темы» (`topic.choice.none`);
   - `hideTopicChoice()` — убрать ряд; вызывается после любого выбора, подтверждения авто-привязки или `/end` (при закрытии сессии).
   - `TopicOption` — ui-видение контракта 03-05 (`NeedsSelection(options)`): record(topicId, displayName) — собирается в ui/обвязке из действия `TopicDecision` (без правки `services/TopicRouter`; `TopicDecision` остаётся запечатанным контрактом, ui читает его и маппит в `TopicOption`). После `phase-03-audit-fixup` (`FX-02`) элементы `NeedsSelection` — `services.TopicChoice(topicId, displayName, probability)` (не `decision.ChoiceOption`), маппинг вынесен в `ui/TopicPresenter`.
5. **`ChatController`-обвязка** (в продолжение интеграции 03-05, п.3 этого шага):
   - `NeedsSelection(options)` → `Platform.runLater(() -> chatView.showTopicChoice(map(options)))`; отправка не дожидается выбора — чат продолжается в фоне («пока выбор не сделан»);
   - обработчики кнопок (FX-поток получает только UI-обновления; `assignTopic`/insert — это тоже SQL, но быстрые UPDATE <1 мс) — выполнять через `chatExecutor.execute(...)` для единообразия с остальным I/O;
     - клик по кандидату → `sessionRepository.assignTopic(sessionId, topicId)` + `chatView.setTopicHeader(displayName)` + `topicTreeView.refresh()` + `chatView.hideTopicChoice()`;
     - «Создать новую тему» → диалог ввода имени `TextInputDialog` (i18n `topic.create.title`/`topic.create.prompt`), `TopicIds.kebab(name)` + `topicRepository.insert(topicId, name, "", now)` (description пустая) + assign + header + `topicTreeView.refresh()` + `hideTopicChoice()`; `IllegalArgumentException` от kebab (пустое имя/дубль PK) → `chatView.showSessionError`-стиль показ (i18n `topic.create.error`), кнопки остаются открытыми (можно переименовать ввод);
     - «Без темы» → `hideTopicChoice()` + header «Без темы»; `topic_id` остаётся NULL (допустимо, FR-G-05) — assignTopic НЕ вызывать;
   - `AutoAssign(topicId)` (авто-порог 03-05) → те же `assignTopic` + `setTopicHeader` + `topicTreeView.refresh()` — БЕЗ кнопок;
   - при `sessionService.getOrCreateActiveAtomicId()` в `send()`: если у сессии тема есть → `setTopicHeader(displayName)` (re-read `sessionRepository.findById(...).topicId` → `topicRepository.findById`); Примечание: чтение текущей темы при КАЖДОМ первом сообщении сессии — достаточно, не при каждом сообщении.
6. **i18n-ключи** (все три properties-файла: ru/en/base — RU в base и ru, EN в en): `topic.tree.title`, `topic.header.none`, `topic.header`, `topic.choice.create`, `topic.choice.none`, `topic.create.title`, `topic.create.prompt`, `topic.create.error`. Кнопки-кандидаты НЕ i18n-ключи (`display_name` из БД — пользовательские данные).
7. **Тесты**:
   - `ChatViewTest`-стиль (Mockito JavaFX-loom-паттерн ChatControllerTest, Platform.startup раз на JVM): `showTopicChoice_создаёт кнопки по числу options + 2 спец-кнопки`, `hideTopicChoice_cleaned`, `setTopicHeader_formats_i18n`, `setTopicHeader_null_showsNone`;
   - `ChatControllerTest`: авто-assign → verify `assignTopic` вызван, `setTopicHeader` показан, кнопок нет; выбор кандидата → verify assign + hide + refresh; «Создать новую» с некорректным именем → `showSessionError` вызван, кнопки НЕ скрыты; «Без темы» → проверка: `assignTopic` НЕ вызван, header none показан;
   - ручной прогон: авто-порог 0.7 — первая реплика «давай обсудим поездку в Сан-Франциско» → header/кнопки появляются согласованно; выбор/создание меняют дерево в левой колонке.

## Ссылки

- ROADMAP §6 (Phase 3 строки: TreeView слева, заголовок чата, кнопки выбора, «Создать новую», «Без темы»).
- WF-6 §8 (WORKFLOWS.md:303-345): шаги 3 (список кандидатов/кнопки), 6 (заголовок обновлён), 7 («Без темы»), 8 («Создать новую» → INSERT).
- REQUIREMENTS: FR-D-06 (что отображать при низкой уверенности), FR-D-07 (заголовок чата), FR-G-03 (кнопки + «Создать новую»), FR-G-05 («Без темы» — тема не привязана, продолжаем без неё).
- DECISIONS: D-DECISION-SCOPE (контракт TopicDecision — core/, UI-обвязка в ui/ поверх него); DECISIONS ≤253 (ленивая инициализация контролов, 00/07).
- ARCHITECTURE §23 (точка управления UI), ENGINEERING §1 (ui не тянет зависимости из services внутрь; services не форматируют UI-строки), D-FAIL-FAST (ошибка insert/kebab — показ ошибки, НЕ молчаливое проглатывание).
- INVARIANTS: I-22 (не персистим отказ/кнопки как реплики), topic_id NULL допустим (INDEX).
- Шаги 03-04 (репозитории/kebab/seed), 03-05 (TopicRouter/assignTopic/пороги).

## Критерий завершения

- `./gradlew build` зелёный; ArchUnit-правила не нарушены (ui→services/core допустимые направления; services/core не трогают ui).
- Новые юнит-тесты зелёные; существующие `ChatControllerTest`/`ChatMemoryIT`/`SessionEndServiceIT` не сломаны.
- Ручная проверка: тема появляется в заголовке после авто-привязки и после выбора кнопкой; создание темы кладёт строку в `topics` (видно в `sqlite3 workspace/remembrancer.db "SELECT topic_id, display_name FROM topics"` — PK kebab-case); дерево слева отражает insert; «Без темы» оставляет `sessions.topic_id` NULL; «Создать новую» с пустым вводом показывает ошибку, кнопки открыты.
- i18n: переключение языка свопом properties — ключевые заголовки локализованы (не показывается raw-ключ `!topic.header!`).

## Что НЕ делается

- Клик по теме в дереве → НЕ привязывает сессию к теме (навигация/фокус — будущие фазы), никакого drag&drop.
- Поиск/фильтрация по темам, автодополнение ввода имени, иконки/раскрывающиеся деревья L2/L3 — Phase 4/8.
- Эмбеддинговые кэши `topics.embedding` — не трогаем (Phase 4, retrieval).
- Контекстное меню (переименовать/архивировать тему) — не на этом шаге.
- Хранение ID выбранной темы в UI-состоянии между запусками — только читаем сессию при старте.
- Команды `/topic`/`/topics`/`/new` — 03-08.
