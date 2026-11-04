# 05-06. Команды `/knowledge *`

## Мета

| Поле | Значение |
|---|---|
| Шаг | `05-06` |
| Фаза | Phase 5 — Артефакты, знания, promotion, UI-редактор |
| Сложность | высокая |
| Обязательность | обязательный |
| Зависит от | `05-03` (`KnowledgeService`, `findBySource`), `05-04` (`refreshSelf`, `refreshTemplates`, `readTemplate`, `GitCommitReader`), `05-05` (`commandHints`), `03-08` (`ChatCommandHandler`) |
| Разблокирует | `05-07` (`/knowledge from`), `05-09` (открытие знания в редакторе) |

## Цель

Дать пользователю управлять базой знаний из чата: создание, просмотр по категориям,
список устаревших, точечное чтение, подтверждение, отсрочка и обновление (FR-K-09..FR-K-16),
с развилкой «без HTTP» для `refresh`.

## Ссылки

**Требования:** FR-K-09, FR-K-10, FR-K-11, FR-K-12, FR-K-14, FR-K-15, FR-K-16.
**Решения:** D-F5, D-NO-VERIFIED-AT, D-ERROR-NOT-WARN, D-FAIL-FAST, D-HTTP-KNOWLEDGE-FAILURE-MODES,
D-CONCURRENCY, D-UI-EDITOR.
**Инварианты:** I-22, I-33.
**Разделы:** `ARCHITECTURE §6.3`; `DATA_MODEL §3.6`; `WORKFLOWS §WF-17`; `ENGINEERING §1`, `§3.5`, `§3.6`.

---

## Содержание

### 1. Что уже есть

- `ui/ChatCommandHandler` — `@Slf4j @Component @RequiredArgsConstructor`; deps в порядке
  `SessionService`, `SearchService`, `ReindexService`, `TopicUiService`,
  `SessionLifecycleCoordinator`, `TopicPresenter`, `ChatView`, `I18n`,
  `@Qualifier("chatExecutor") TaskExecutor`; команды `/end`, `/topic`, `/topics`, `/new`,
  `/search`, `/reindex`; неизвестная → `showError(i18n.get("command.unknown", cmd))`;
  ответы команд **не** персистятся (I-22); все обращения к сервисам — на `chatExecutor`,
  все обновления UI — через `Platform.runLater`.
- `services/KnowledgeService` (`05-03`): `create`, `findDetail`, `catalog(int)`,
  `byCategory(...)`, `stale(int)`, `updateContent`, `verify`, `postpone`.
- `services/KnowledgeInitializer.refreshSelf()` и `refreshTemplates()` (`05-04`),
  `GitCommitReader.currentCommit()`.
- `services/KnowledgeService.commandHints()` (`05-05`).
- `ui/ChatView` — `showInfo`, `showError`, `setBusy`, `showTopicChoice` (образец списка
  кнопок для будущего редактора).
- `I18n.get(key)` и `I18n.get(key, Object...)` (через `MessageFormat`).

### 2. Задачи

1. **`ui/KnowledgeCommandHandler`** — отдельный `@Component` (как `ChatCommandHandler`
   выделен из `ChatController` в шаге `03-10`): десять подкоманд стали бы 200+ строк внутри
   `ChatCommandHandler`, который и без того держит 9 зависимостей.
   ```java
   @Slf4j @Component @RequiredArgsConstructor
   public class KnowledgeCommandHandler {
       public boolean handle(String[] parts);   // parts[0] == "/knowledge"
       public List<String> hints();             // прокси к KnowledgeService.commandHints()
   }
   ```
   deps: `KnowledgeService`, `KnowledgeInitializer`, `ChatView`, `I18n`,
   `@Qualifier("chatExecutor") TaskExecutor`.

2. **`ui/ChatCommandHandler`** — добавить `KnowledgeCommandHandler` последним
   конструкторным аргументом и диспетчеризацию до разбора аргументов:
   ```java
   private static final String KNOWLEDGE_COMMAND = "/knowledge";
   ...
   if (KNOWLEDGE_COMMAND.equals(cmd)) {
       return knowledgeCommandHandler.handle(parts);
   }
   ```
   Javadoc класса дополнить перечнем подкоманд.

3. **Синтаксис и семантика подкоманд** (WF-17, FR-K-09..FR-K-16):

   | Команда | Поведение |
   |---|---|
   | `/knowledge` | Оглавление: `KnowledgeService.catalog(limit=20)`, строки `id — [category] displayName (⚠ если needs_review)` |
   | `/knowledge add <category> <name>` | `create(category, "global", name, content="", reviewAfter = now + defaultReviewInterval, source="user")` → `showInfo` с id и подсказкой `/edit knowledge <id>`. `content` — пустая строка (легальное состояние «создано, не заполнено»): суррогат `"(пусто)"` попал бы в эмбеддинг и в поиск. Валидация «непустой content» применяется только к `updateContent`, не к `create` |
   | `/knowledge self` | `byCategory(SELF)` |
   | `/knowledge tools` | `byCategory(TOOL)` |
   | `/knowledge stale` | `stale(limit=20)`, пусто → `showInfo(knowledge.stale.empty)` |
   | `/knowledge open <id>` | `findDetail` → `showInfo` с содержимым + подсказка `/edit knowledge <id>` (редактор — `05-09`) |
   | `/knowledge verify <id>` | `verify(id)` → `review_after = now + 3m`, `needs_review = 0` |
   | `/knowledge postpone <id> <duration>` | `postpone(id, parse(duration))`, допустимо `1y\|6m\|3m\|1m\|1w`; иначе `showError(knowledge.duration.invalid)` |
   | `/knowledge refresh self` | `KnowledgeInitializer.refreshSelf()` — перечитывание локального шаблона `self`, `review_after` не меняется (FR-K-16) |
   | `/knowledge refresh all` | `KnowledgeInitializer.refreshTemplates()` — для `self`/`tool`/`repo`/`general` перечитать шаблон и обновить **только записи с `source='template'`**; отсутствующую шаблонную запись категории — вставить. Пользовательские записи (`source='user'`, `source='artifact:…'`) не трогаются — иначе команда молча затирала бы правки (WF-17, FR-K-15). Результат → `knowledge.refresh.done={0}` |
   | `/knowledge refresh <id>` | `findById` → если `source='template'`: перечитать шаблон этой категории и `updateContent(id, template)` (без сети, `review_after` не меняется); иначе — `showInfo(knowledge.refresh.deferred)`. HTTP-фетч `sources` относится к Phase 11 (`11-02`, `UrlFetchService` + jsoup + `MediaFetcher`, D-SSRF-SPRING-AI, I-30). Запись не найдена → `knowledge.notFound` |
   | `/knowledge from …` | реализуется в `05-07` (здесь — заглушка с сообщением `knowledge.from.notReady`); диспетчер уже готов |

   **Семантика `refresh` в Phase 5:** сети нет, поэтому `refresh all` — это перечитывание
   локальных шаблонов, а не обход `sources`. Так `FR-K-15` реализован в доступном объёме;
   Phase 11 (`11-02`) расширит команду HTTP-обновлением знаний с непустым `sources`.
   Отступление фиксируется в `ralph/DECISIONS.md`.

4. **Парсинг аргументов** — маленький внутренний разбор без библиотек:
   ```java
   private static final class Args {
       final String subcommand; final String param; final String rest;
   }
   private Args parse(String[] parts);   // parts.length проверяется по подкоманде
   ```
   Недостающие аргументы → `showError(i18n.get("knowledge.usage.<subcommand>"))`,
   команда считается обработанной (не уходит в LLM).

5. **Длительности** — `Duration` разбор остаётся в `KnowledgeService` (`05-03`);
   здесь только передача строки; невалидная длительность → `IllegalArgumentException`
   → `showError(knowledge.duration.invalid)` (ввод пользователя, не ERROR в лог).

6. **Исполнение на `chatExecutor`** — каждая подкоманда, читающая/пишущая БД,
   оборачивается в `executor.execute(() -> { try { ... } catch (RuntimeException e) {
   log.error(...); Platform.runLater(() -> chatView.showError(i18n.get("knowledge.error", e.getMessage()))); } })`;
   текст в UI — только через `Platform.runLater`.

7. **i18n** (три бандла): `knowledge.title`, `knowledge.empty`, `knowledge.stale.empty`,
   `knowledge.stale.marker`, `knowledge.added={0}`, `knowledge.usage.generic`,
   `knowledge.usage.add`, `knowledge.usage.open`, `knowledge.usage.verify`,
   `knowledge.usage.postpone`, `knowledge.usage.refresh`, `knowledge.duration.invalid`,
   `knowledge.verifying={0}`, `knowledge.verified={0}`, `knowledge.postponed={0}`,
   `knowledge.refresh.done={0}`, `knowledge.refresh.deferred`,
   `knowledge.from.notReady`, `knowledge.error={0}`, `knowledge.notFound={0}`,
   `knowledge.hint.open={0}`.
   **Паритет бандлов проверяется тестом** `I18nBundleParityTest`: `I18n.get` для
   отсутствующего ключа молча возвращает `"!key!"`, поэтому пропущенный перевод не ломает
   ни один тест. Тест сравнивает набор ключей в `messages.properties`,
   `messages_ru.properties` и `messages_en.properties` и должен появиться в этом шаге —
   здесь число ключей растёт сильнее всего.

8. **`ui/ChatView`** — если для списка знаний нужен выбор, переиспользовать существующий
   `showTopicChoice(List<TopicOption>)`-подобный механизм не следует (тип чужой);
   в этом шаге достаточно текстового вывода, кнопочный UI появится вместе с табом знаний
   и редактором (`05-09`).

### 3. Критерий завершения

```bash
./gradlew build
# SUCCESS: ArchitectureTest (ui ∤ storage), новые тесты
```

```bash
grep -n "jsoup\|UrlFetchService" src/main/java/kavalex/remembrancer/
# пусто — HTTP-фетч отложен до Phase 11 (11-02)
```

```bash
grep -n "vec_embeddings\|JdbcTemplate" src/main/java/kavalex/remembrancer/ui/KnowledgeCommandHandler.java
# пусто — UI работает только через сервисы
```

**Тесты:**
- `KnowledgeCommandHandlerTest` (unit, mocks, JavaFX `Platform.startup`):
  `/knowledge` без аргументов → `catalog(20)` и `showInfo`; `/knowledge add self "Моя роль"`
  → `create(SELF, "global", "Моя роль", ...)`; `/knowledge add unknown foo` →
  `showError(knowledge.usage.add)`; `/knowledge stale` пусто → `knowledge.stale.empty`;
  `/knowledge open kn-missing` → `knowledge.notFound`; `/knowledge verify id` → `verify(id)`;
  `/knowledge postpone id 1y` → `postpone(id, Duration.ofDays(365))`;
  `/knowledge postpone id 2x` → `knowledge.duration.invalid`;
   `/knowledge refresh self` → `refreshSelf()`; `/knowledge refresh all` → `refreshTemplates()`
   и `showInfo(knowledge.refresh.done, n)`;
   `/knowledge refresh kn-1`, где строка имеет `source='template'` → `updateContent(id, template)`,
   без HTTP-вызовов; где `source='user'`/`artifact:…` → `knowledge.refresh.deferred`;
   `/knowledge refresh kn-missing` → `knowledge.notFound`;
  `/knowledge from ar-1 self "X"` → `knowledge.from.notReady` (до `05-07`);
  сбой сервиса → `log.error` + `knowledge.error`;
  ни одна подкоманда не пишет в БД напрямую и не персистит реплику (I-22).
- `ChatCommandHandlerTest` (расширить): `/knowledge stale` распознаётся как команда
  (`handleCommand` → `true`) и делегируется `KnowledgeCommandHandler`; `/knowledgex` → неизвестная.
- `KnowledgeCommandsIT` (реальный SQLite): `/knowledge add` + `/knowledge verify` меняют
  `review_after` и `needs_review` в БД; `/knowledge refresh self` обновляет `content`
  и не меняет `review_after` (FR-K-16); `/knowledge refresh all` обновляет шаблонные записи
  всех четырёх категорий, не трогает строки с `source='user'` и восстанавливает удалённую
  шаблонную запись.

**Ручная проверка (dev):** `/knowledge` показывает 4 инициализированные записи;
`/knowledge stale` пусто на свежей базе; `/knowledge refresh all` перечитывает шаблоны
(счётчик в ответе > 0), а `/knowledge refresh <id>` для пользовательской записи отвечает,
что обновление из источников появится в Phase 11.

### 4. Что НЕ делается

- `/knowledge from` — `05-07` (диспетчер готов, реализация отдельным шагом).
- HTTP-фетч `sources` для `refresh <id>` — Phase 11 (`11-02`).
- Открытие знания в `MarkdownEditorDialog` и `/edit knowledge <id>` — `05-09`.
- Индексация знаний в `vec_embeddings` — `05-08`.
- Таб «Знания» в `MainWindow` — `05-09` (вместе с редактором; в этом шаге только команды).
- Настоящее автодополнение в поле ввода (Tab-completion) — требует доработки `ChatView`,
  выносится вместе с UI знаний.
- Git-проверка устаревания — Phase 7.

### 5. Примечания

- **Почему отдельный `KnowledgeCommandHandler`.** `ChatCommandHandler` уже держит 9
  зависимостей и ~200 строк; `03-10` показал, что разбиение по ответственности —
  правильный путь. Девятая команда с десятью подкомандами превратила бы класс в god-object
  (ENGINEERING §8).
- **`refresh <id>` без сети.** Для записей из шаблона команда реально работает — перечитывает
  локальный шаблон (это ровно то же обновление, что делает `refresh all`, только для одной
  записи). Для пользовательских записей и записей из артефактов единственный источник —
  `sources`, а его обход требует HTTP (Phase 11). Поэтому команда отвечает «отложено»:
  пользователь должен видеть, что она существует и почему не работает, а не считать её опечаткой.
- **`refresh all` — это не «обновить всё».** Правленые пользователем записи (`source='user'`)
  и знания, пришедшие из артефактов (`source='artifact:…'`), команда не трогает: иначе она
  молча затирала бы ручную работу. Шаблонные записи — единственное, что можно восстановить
  детерминированно.
- **Ошибки ввода vs сбои.** Неверная длительность, отсутствующий аргумент, неизвестная
  подкоманда — `showError` без `log.error` (ввод пользователя). Сбой БД — `log.error` +
  `showError` (D-ERROR-NOT-WARN).
- **`setBusy` не используется.** Команды знаний быстрые; блокировать чат на время
  `catalog` было бы хуже, чем показать ответ через секунду. `setBusy` остаётся для
  долгих операций (`/reindex`, стриминг ответа).
- **`/knowledge` не персистится** (I-22) — команда и её вывод живут только в UI.

## Связанные шаги

- **Предыдущий:** `05-05`.
- **Следующий:** `05-07`.
- **Разблокирует:** `05-07`, `05-09`.
