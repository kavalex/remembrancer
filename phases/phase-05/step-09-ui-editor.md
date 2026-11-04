# 05-09. UI-редактор `MarkdownEditorDialog` и `EditService`

## Мета

| Поле | Значение |
|---|---|
| Шаг | `05-09` |
| Фаза | Phase 5 — Артефакты, знания, promotion, UI-редактор |
| Сложность | высокая |
| Обязательность | обязательный |
| Зависит от | `05-02` (`ArtifactService`), `05-03` (`KnowledgeService`), `05-05` (`ProfileService`), `05-08` (пересчёт эмбеддингов знаний), `04-01`/`04-02` (`SummaryService`, `SummaryView`) |
| Разблокирует | `08-04` (L3-ветка `EditService` тестируется там), Phase 6 (кнопка «В редактор» у саммари уже есть) |

## Цель

Дать пользователю единый редактор Markdown для души, профиля, знаний, артефактов и саммари
(включая L3) с живым превью и сохранением через одну транзакцию (FR-EDIT-01..08,
D-UI-EDITOR, D-EDIT-SERVICE-SUMMARY), а также реализовать **FR-M-04** — кнопку «В редактор»
в списке саммари.

## Ссылки

**Требования:** FR-EDIT-01, FR-EDIT-02, FR-EDIT-03, FR-EDIT-04, FR-EDIT-05, FR-EDIT-06,
FR-EDIT-07, FR-EDIT-08, FR-M-04.
**Решения:** D-UI-EDITOR, D-EDIT-SERVICE-SUMMARY, D-SOUL-EDIT-COMMAND, D-REFLECTION-NON-BLOCKING-UI,
D-CONCURRENCY, D-FAIL-FAST, D-ALL-IN-SQLITE.
**Инварианты:** I-17, I-23, I-32.
**Разделы:** `ARCHITECTURE §6.3`; `DATA_MODEL §3.3`, `§3.6`, `§3.7`, `§3.8`, `§3.9`;
`WORKFLOWS §WF-23`; `ENGINEERING §1`, `§3.5`, `§4`, `§8`.

---

## Содержание

### 1. Что уже есть

- `build.gradle.kts` — `implementation(libs.richtextfx)` и `implementation(libs.commonmark)`
  уже подключены (`// --- UI Editor ---`), JavaFX-модуль `javafx.web` включён (WebView).
  **Новых зависимостей не требуется.**
- `services/ProfileService` (`05-05`): `profileContent()`, `soulContent()`; writer-методов нет —
  их добавляет этот шаг (см. п. 4).
- `storage/ProfileRepository` (`05-05`): `findProfile()`, `findSoul()`, `updateProfile(...)`,
  `updateSoul(content, version, updated)` — используется только из `ProfileService`.
- `services/KnowledgeService`: `findDetail`, `updateContent` (пересчитывает эмбеддинг, `05-08`);
  `KnowledgeDetail` содержит `content`.
- `services/ArtifactService`: `findDetail`, `reassign`, `delete`; индексация при записи — `05-02`;
  метода обновления содержимого **нет** — добавляет этот шаг (см. п. 4).
- `storage/SummaryRepository`: `findById`, `deleteById`; обновления содержимого **нет**;
  `storage/SummaryRow` — 16 компонентов, `revision`, `contentHash`, `level`, `status`.
- `services/SummaryService`: `findDetail` → `SummaryDetail(summaryId, created, level, status,
  revision, content)`; `renderMarkdown`, `sha256Hex` — package-private static.
- `ui/SummaryView`: `ListView<SummaryRef>`, `showDetail`, `refresh()`, кнопки
  «Обновить / Удалить / Перепривязать / Перегенерировать», `updateActionButtons()`;
  кнопки «В редактор» **нет**.
- `ui/SessionListView`, `ui/ArtifactListView` (`05-02`) — образцы табов.
- `ui/UiFormats.formatDateTime(Instant)` — единый форматтер.
- `ui/ChatCommandHandler` + `ui/KnowledgeCommandHandler` — диспетчеры команд.
- `ProcessingRepository.getStep()` — строки шагов `"archive"`, `"summarize"`
  (`SessionEndService.STEP_ARCHIVE`/`STEP_SUMMARIZE` — по `fixup/05` расширяются до
  `public static final`, добавляется `STEP_PERSIST`; `EditService` переиспользует их,
  а не дублирует литералы).
- Seed-строки `soul` (`version = 1`) и `user_profile` (`id = 1`) — Flyway Phase 0.

### 2. Задачи

1. **`services/EditEntity`** — enum редактируемых сущностей:
   ```java
   public enum EditEntity { SOUL, PROFILE, KNOWLEDGE, ARTIFACT, SUMMARY }
   ```
   С `parse(String)` (регистронезависимо, `"profile"`/`"user_profile"` → `PROFILE`,
   `"soul"` → `SOUL` и т. д.), неизвестное → `IllegalArgumentException`.

2. **`services/EditService`** — единая точка записи правок:
   ```java
   @Service @Slf4j @RequiredArgsConstructor
   public class EditService {

       public Optional<String> load(EditEntity entity, String entityId);   // текущее содержимое
       public void save(EditEntity entity, String entityId, String content);

       public boolean isEditingBlocked();   // processing.step ∈ {archive, summarize, persist}
   }
   ```
   `isEditingBlocked()` сравнивает `processingRepository.getStep()` с константами
   `SessionEndService.STEP_ARCHIVE` / `STEP_SUMMARIZE` / `STEP_PERSIST` (расширяются до
   `public static final` в этом шаге); литералы в `EditService` не дублируются.
   `persist` сегодня нигде не выставляется, но проверяется — его называет I-23.
   `save` — одна транзакция под `withWriteLock`, ветвление по сущности:

   | Сущность | Действие |
   |---|---|
   | `SOUL` | `validator.validateSoul(content)` → `profileService.updateSoul(content)` (внутри читает текущую `version`, пишет `version + 1`, `updated = now`; I-32) |
   | `PROFILE` | `validator.validateProfile(content)` → `profileService.updateProfile(content)` (`updated = now`; версии у профиля нет) |
   | `KNOWLEDGE` | `validator.validateKnowledge(...)` → `knowledgeService.updateContent(id, content)` — `updated = now`, **`review_after` не меняется** (FR-K-16), эмбеддинг пересчитывается (I-17, `05-08`) |
   | `ARTIFACT` | `validator.validateArtifact(...)` → `artifactService.updateContent(id, content)` — `updated = now` + пересчёт эмбеддинга в той же транзакции (I-17, п. 4) |
   | `SUMMARY` | `summaryService.applyEdit(id, content)` — `level = L1/L2` → только `content` без смены `status`/`revision`; `level = L3` → `content` + `revision + 1` + `content_hash = sha256(content)` (D-EDIT-SERVICE-SUMMARY) |

   **`EditService` не ходит в репозитории.** Он роутер: валидирует и делегирует ровно один
   вызов в сервис-владелец сущности. Транзакция, `withWriteLock`, пересчёт эмбеддинга —
   ответственность этого сервиса, поэтому «единственная точка записи» (ENGINEERING §8)
   сохраняется, а `EditService` не дублирует конкурентную обвязку.
   - `0` изменённых строк → `EmptyResultDataAccessException` (его бросает сервис-владелец).
   - `entityId` игнорируется для `SOUL`/`PROFILE` (singleton-строки `id = 1`);
     для `SUMMARY`/`KNOWLEDGE`/`ARTIFACT` — обязателен, пустой → `IllegalArgumentException`.
   - **L3 и `l3_history`:** история ревизий L3 по `D-L3-HISTORY-LOCATION` живёт в
     `reflection_runs.l3_history`, а у правки из UI нет `run_id`. В этом шаге пишутся только
     `revision++` и `content_hash`; запись истории отложена до Phase 8 (`08-04`), где появится
     прогон рефлексии и полный механизм. Отступление фиксируется в javadoc и в
     `ralph/DECISIONS.md`.
   - **Валидация душ** — обязательные секции `## Характер`, `## Ценности`, `## Стиль`
     (DATA_MODEL §3.8); отсутствие секции → `IllegalArgumentException`.
     **Валидация профиля** — `## Интересы` (минимально необходимая); остальные секции
     опциональны.

3. **`storage/SummaryRepository`** — точечные обновления (вместо `UPDATE` всего ряда):
   ```java
   int updateContent(String summaryId, String content);
   int updateContentAndRevision(String summaryId, String content, int revision, String contentHash);
   ```
   Реализация — на writer-шаблоне, `UPDATE summaries SET ... WHERE summary_id = ?`.
   Триггер `summaries_au` сам обновляет FTS5 (I-18). Порт вызывает только `SummaryService`.

4. **Методы записи в сервисах-владельцах** (по принципу «одна точка записи на сущность»):
   - `storage/ArtifactRepository` — `int updateContent(String artifactId, String content, Instant updated)`;
   - `services/ArtifactService.updateContent(String artifactId, String content)` —
     `@Transactional(MANDATORY)`-часть под `concurrencyGuard.withWriteLock(...)`:
     `embed(title + "\n\n" + content)` **до** взятия лока (writer-pool = 1 коннект, `05-08` §5),
     затем `updateContent(...)` + `storeArtifactEmbedding(id, vector)` в одной транзакции;
     `0` строк → `EmptyResultDataAccessException`;
   - `services/ProfileService.updateProfile(String content)` / `updateSoul(String content)` —
     `withWriteLock` + `transactionTemplate`: `updateProfile(content, now)`;
     `updateSoul(content, currentVersion + 1, now)` (текущую версию читает `findSoul()`);
   - `services/SummaryService.applyEdit(String summaryId, String content)` —
     `findById` (уровень решает ветку) → `withWriteLock` + `transactionTemplate`:
     L1/L2 — `updateContent`; L3 — `updateContentAndRevision(id, content, revision + 1,
     sha256Hex(renderMarkdown(content)))`; отсутствующая строка → `EmptyResultDataAccessException`.
     `SummaryService` уже владеет `sha256Hex`/`renderMarkdown` (package-private static),
     дублировать хеширование в `EditService` не нужно.

5. **`services/EditorValidator`** — `@Component` с чистыми методами без состояния
   (`validateSoul`, `validateProfile`, `validateKnowledge`, `validateArtifact`), чтобы валидация
   не размазывалась по `EditService` и тестировалась отдельно. Проверки минимальны:
   `validateSoul` — обязательные секции; `validateProfile` — `## Интересы`;
   `validateKnowledge`/`validateArtifact` — непустой `content` (пустая правка бессмысленна;
   при создании знания пустой `content` допустим — `05-06`).

6. **`ui/MarkdownEditorDialog`** — JavaFX-диалог:
   ```java
   @Component @Slf4j @RequiredArgsConstructor
   public class MarkdownEditorDialog {
       public void show(String title, String markdown, Consumer<String> onSave);
   }
   ```
   - `Stage` с `Modality.WINDOW_MODAL`, `SplitPane`: слева `CodeArea` (RichTextFX,
     `setStyleSpans` для подсветки не требуется), справа `WebView` с HTML из отрендеренного Markdown;
   - живое превью: listener на `textProperty()` с дебаунсом ~250 мс — рендер через
     `org.commonmark.parser.Parser` + `HtmlRenderer`, обёрнутый в минимальный CSS;
   - кнопки «Сохранить» / «Отмена»; `onSave` вызывается на FX-потоке,
     сохранение в БД выполняет вызывающий через `chatExecutor` (диалог БД не знает);
   - размер 900×650; `Stage` модален (`WINDOW_MODAL`), чтобы не редактировать две
     сущности одновременно;
   - рендеринг HTML — только из Markdown, без внешних ресурсов (`WebView` без загрузки URL);
     вставляемый текст экранируется рендерером commonmark; raw HTML в заметках не нужен,
     поэтому `HtmlRenderer.builder().escapeHtml(true)` (см. §5).

7. **`ui/EditCoordinator`** — связка «загрузить → показать диалог → сохранить»:
   ```java
   @Component @Slf4j @RequiredArgsConstructor
   public class EditCoordinator {
       public void open(EditEntity entity, String entityId);
   }
   ```
   deps: `EditService`, `MarkdownEditorDialog`, `ChatView`, `I18n`,
   `@Qualifier("chatExecutor") TaskExecutor`.
   - `editService.isEditingBlocked()` → `showError(i18n.get("edit.blocked"))`, диалог не открывается;
   - `load(...)` на `chatExecutor`, `Platform.runLater` → `dialog.show(title, content, text -> saveAsync(...))`;
   - `saveAsync` — `executor.execute` с `try/catch` → `showInfo(edit.saved)` /
     `log.error` + `showError(edit.error, message)`;
   - пустой результат `load` → `showError(edit.notFound)`.

8. **Точки вызова:**
   - `ui/ChatCommandHandler` — `/edit <entity> <id>` (+ `/edit soul`, `/edit profile` без id)
     → `editCoordinator.open(...)`; NL-аналог покрывается LLM-инструментом, отдельной команды
     не вводится;
   - `ui/SummaryView` — кнопка **«В редактор»** (`summary.edit`) → `editCoordinator.open(SUMMARY, id)`
     (**FR-M-04**);
   - `ui/ArtifactListView` (`05-02`) — кнопка «Редактировать»;
   - `ui/KnowledgeCommandHandler` — `/knowledge open <id>` дополняется подсказкой
     и кнопкой/командой `/edit knowledge <id>`;
   - таб «Знания» (`ui/KnowledgeListView`) — список знаний + кнопка «Редактировать»
     (нужен для FR-EDIT-01: знания редактируются из UI, а не только командой);
   - `ui/SoulView`/`ui/ProfileView` — **не создаются**: `/edit soul` и `/edit profile`
     достаточны (D-SOUL-EDIT-COMMAND прямо не вводит `/soul edit`; отдельные экраны
     не требуются INDEX/ROADMAP).

9. **`/export` и `/import`** — опциональны по FR-EDIT-08; в этом шаге **не реализуются**
   (см. §4), чтобы не раздувать объём. Если останется время — `EditService` уже даёт
   `load`/`save`, и команды добавляются поверх без изменения контракта.

10. **i18n** (три бандла): `edit.title.soul`, `edit.title.profile`, `edit.title.knowledge`,
    `edit.title.artifact`, `edit.title.summary`, `edit.save`, `edit.cancel`,
    `edit.saved`, `edit.error={0}`, `edit.notFound`, `edit.blocked`,
    `edit.validation.soul`, `edit.validation.profile`, `summary.edit`,
    `knowledge.tab.title`, `knowledge.list.title`, `knowledge.list.empty`,
    `knowledge.list.edit`, `artifact.list.edit`, `edit.usage`.

11. **Документация** — помета, что FR-M-04 закрыт этим шагом, вносится в `ralph/DECISIONS.md`.
    `docs/INDEX.md` правит только ralph-цикл (`ralph/GENERATE_PROMPT.md` запрещает агенту
    менять `docs/*.md` на этапе генерации).

### 3. Критерий завершения

```bash
./gradlew build
# SUCCESS: ArchitectureTest (ui ∤ storage, services ∤ ui), новые тесты
```

```bash
grep -rn "JdbcTemplate\|vec_embeddings\|Repository" src/main/java/kavalex/remembrancer/ui/
# пусто — UI работает только через EditService
```

```bash
grep -n "Repository\|JdbcTemplate" src/main/java/kavalex/remembrancer/services/EditService.java
# пусто — EditService делегирует в сервисы-владельцы, а не в репозитории
```

```bash
grep -n "l3_history" src/main/java/kavalex/remembrancer/services/EditService.java
# пусто (отложено до 08-04); в javadoc — ссылка на D-L3-HISTORY-LOCATION
```

**Тесты:**
- `EditServiceTest` (unit, mocks): `save(SOUL, null, content)` → `profileService.updateSoul(content)`;
  `save(SOUL, ...)` без секции `## Характер` → `IllegalArgumentException` и сервис не вызван;
  `save(PROFILE, ...)` → `profileService.updateProfile(content)`, версия не участвует;
  `save(KNOWLEDGE, "kn-1", ...)` → `knowledgeService.updateContent` и **не** трогает
  `review_after`; `save(ARTIFACT, "ar-1", ...)` → `artifactService.updateContent(id, content)`
  (эмбеддинг и транзакция — внутри сервиса, в `EditService` их нет);
  `save(SUMMARY, id, ...)` → `summaryService.applyEdit(id, content)` независимо от уровня
  (ветка L1/L3 — в `SummaryServiceTest`); `save(SUMMARY, "missing", ...)` →
  `EmptyResultDataAccessException`; `save(KNOWLEDGE, "", ...)` → `IllegalArgumentException`;
  `verifyNoInteractions` по репозиториям — `EditService` в них не ходит;
  `isEditingBlocked()` истинно для `archive`/`summarize`/`persist`, ложно для `null`/`reflection`.
- `SummaryServiceTest` +: `applyEdit` для L1 → `updateContent` (ревизия та же);
  для L3 → `updateContentAndRevision(id, content, revision+1, sha256)`; отсутствующий id →
  `EmptyResultDataAccessException`.
- `ArtifactServiceTest` +: `updateContent` пересчитывает вектор и пишет его в той же транзакции;
  `embed(...)` вызван до `withWriteLock`; `0` изменённых строк → `EmptyResultDataAccessException`.
- `EditServiceIT` (реальный SQLite): правка знания меняет `content` и `updated`, не меняет
  `review_after`, эмбеддинг пересчитан (одна строка в `vec_embeddings`, `entity_id` тот же);
  правка L1 не меняет `revision`; правка L3 увеличивает `revision` и меняет `content_hash`;
  правка артефакта обновляет `updated` и вектор; правка души увеличивает `version`.
- `EditorValidatorTest` (unit): обязательные секции души и профиля; лишние секции допустимы.
- `EditCoordinatorTest` (JavaFX): сохранение идёт на `chatExecutor`, а не на FX-потоке;
  `isEditingBlocked()` → `showError(edit.blocked)` и диалог не открывается; ошибка сохранения →
  `edit.error`.
- `MarkdownEditorDialogTest` (JavaFX): `onSave` не вызывается при «Отмена»;
  превью обновляется после изменения текста (проверка через `WebView.getEngine()` или
  счётчик рендеров, если движок недоступен в headless).

**Ручная проверка (dev):** `/edit soul` открывает редактор с текущим содержимым; правка
и сохранение увеличивают `version`; `/edit knowledge kn-…` сохраняет и `/search` находит
новый текст; кнопка «В редактор» в списке саммари открывает диалог (FR-M-04);
во время завершения сессии (шаг `summarize`) редактор отвечает «недоступно».

### 4. Что НЕ делается

- `/export` / `/export l3 <topic>` / `/import` — опциональны по FR-EDIT-08, выносятся
  в отдельный шаг/фазу; контракт `EditService.load/save` их уже поддерживает.
- Запись `l3_history` — Phase 8 (`08-04`), вместе с прогоном рефлексии.
- L3-генерация — Phase 8.
- Отдельные экраны `SoulView`/`ProfileView` — не требуются.
- Подсветка синтаксиса в `CodeArea`, сплит-скролл «редактор↔превью» — UX-улучшения вне фазы.
- Сетевые ресурсы в превью (`WebView.load` внешних URL) — запрещены (D-ALL-IN-SQLITE,
  приватность): превью рендерится из строки.
- Автосохранение и история правок сущностей — вне фазы.

### 5. Примечания

- **Почему `EditService` в `services`, а не в `ui`.** Он реализует сценарий правки
  (валидация + маршрутизация к владельцу сущности), а `ui` лишь вызывает его
  (ENGINEERING §1: `ui → services`).
- **Почему `EditService` не ходит в репозитории.** Пять разных таблиц с разными инвариантами
  (I-17, I-32, D-EDIT-SERVICE-SUMMARY) — это пять разных владельцев. Если бы `EditService`
  писал сам, инвариант знания нарушался бы вторым путём мимо `KnowledgeService`. Роутер
  плюс методы записи в сервисах-владельцах оставляют ровно одну точку записи на сущность
  (ENGINEERING §8) и дают каждому сервису собственные тесты.
- **Почему `embed` вне транзакции.** Тот же аргумент, что в `05-08`: writer-pool = один
  коннект, HTTP в Ollama внутри транзакции остановил бы все записи.
- **L3-ветка без истории.** `revision++`/`content_hash` дают корректный учёт версий;
  история правок без `run_id` некуда писать, а искусственный `run_id` загрязнял бы
  `reflection_runs`. Phase 8 добавит запись в рамках реального прогона.
- **D-REFLECTION-NON-BLOCKING-UI / I-23.** Блокируется только `processing.step ∈
  {archive, summarize, persist}`; во время рефлексии (`Phase 10`) редактор доступен,
  потому что рефлексия не держит writer-lock на всё время.
- **Санитизация HTML.** commonmark `HtmlRenderer` по умолчанию пропускает raw HTML из
  Markdown. Так как превью показывает содержимое, введённое самим пользователем, риск
  ограничен; но для гигиены включить `escapeHtml(true)` при сборке `HtmlRenderer`
  (raw HTML не нужен в заметках) — это одна строка и снимает класс проблем с `<script>`.
- **`CodeArea` из RichTextFX** даёт производительность на больших документах; для превью
  достаточно `WebView`, отдельный `RichTextFX`-viewer не нужен.

## Связанные шаги

- **Предыдущий:** `05-08`.
- **Следующий:** `06-01` (Phase 6).
- **Разблокирует:** `08-04` (L3-ветка), Phase 6.
