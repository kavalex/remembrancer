# 05-04. `KnowledgeInitializer` — первичная инициализация знаний

## Мета

| Поле | Значение |
|---|---|
| Шаг | `05-04` |
| Фаза | Phase 5 — Артефакты, знания, promotion, UI-редактор |
| Сложность | средняя |
| Обязательность | обязательный |
| Зависит от | `05-03` (`KnowledgeRepository`, `KnowledgeService`, `KnowledgeCategory`) |
| Разблокирует | `05-05` (retrieval по знаниям и `getProfile`), `05-06` (`/knowledge self|tools`) |

## Цель

Заполнить курируемую базу знаний при первом запуске: категория `self` из шаблонов
с фиксацией `commit_hash`, заготовки для whitelisted tools (`tool`), репозиториев (`repo`)
и общих записей (`general`). Повторный запуск не пересобирает ничего (D-F5, I-33).

## Ссылки

**Требования:** FR-K-05, FR-K-06, FR-K-14, FR-K-16.
**Решения:** D-F5, D-F6, D-COMMIT-HASH-NULLABLE, D-C1, D-NO-VERIFIED-AT, D-FAIL-FAST, D-CONCURRENCY.
**Инварианты:** I-8, I-33.
**Разделы:** `ARCHITECTURE §6.3`, `§20`; `DATA_MODEL §3.6`; `WORKFLOWS §WF-17`; `ENGINEERING §2`, `§3.3`, `§3.4`, `§5`.

---

## Содержание

### 1. Что уже есть

- `services/KnowledgeService.create(...)` (`05-03`) — INSERT одной записи под writer-lock.
- `storage/KnowledgeRepository.countAll()`, `findByCategory(...)`, `findBySlug(...)`,
  `updateCommitHash(...)`.
- `config/StartupInitializer` (`@Component implements ApplicationRunner`; deps `FlywayRunner`,
  `ProcessingRepository`, `SessionEndService`, `TopicSeedService`; `run()` =
  `flywayRunner.migrate(); topicSeedService.seedDefaultsIfEmpty();
  processingRepository.clearStaleProcessing(); sessionEndService.recoverCrashedSession();`).
  Это **единственное** место, где порядок «сначала миграции, потом seeding» гарантирован.
- `storage/PromptInitializer` — образец копирования classpath-шаблонов в workspace при старте
  (`@PostConstruct`, `TASKS = List.of("dialog", "summarize", "guard", "confidence")`).
- `services/TopicSeedService` — образец «seed только если пусто» с проверкой
  `countAll() > 0` **внутри** транзакции writer-lock (тот же приём нужен здесь).
- `constraints`: `knowledge.commit_hash` только для `category='self'` (CHECK в схеме),
  `verified_at` отсутствует (D-NO-VERIFIED-AT).
- Заготовок шаблонов знаний в `src/main/resources` **нет** — только `prompts-templates/`.

### 2. Задачи

1. **Шаблоны на classpath** — новый каталог `src/main/resources/knowledge-templates/`:
   ```
   knowledge-templates/self.md            # «кто я»: роль, ограничения, стиль
   knowledge-templates/tools.md           # заготовка оглавления инструментов
   knowledge-templates/repo.md            # заготовка знаний о репозитории
   knowledge-templates/general.md         # заготовка общих заметок
   ```
   Формат — Markdown с обязательным H1 внутри файла; `display_name` берётся из первой
   строки `# …`, тело — всё содержимое файла. Файлы **редактируемые** (как `prompts-templates`):
   копия живёт в workspace, classpath — дефолт.

2. **`storage/WorkspaceInitializer`** — расширить существующий класс: добавить `knowledge/`
   в `SUBDIRECTORIES` (новый `WorkspaceLayout` не вводится — один владелец структуры
   workspace, ENGINEERING §8). Копии шаблонов кладутся в `workspace/knowledge/` по образцу
   `prompts/`, копирование выполняет `PromptInitializer`-механизм (см. п. 6).

3. **`services/GitCommitReader`** — `@Component @Slf4j @RequiredArgsConstructor`, читает
   `git rev-parse HEAD` **без внешних зависимостей**:
   ```java
   public Optional<String> currentCommit();
   ```
   Реализация: `ProcessBuilder("git", "rev-parse", "HEAD")` с `directory(projectDir)`, где
   `projectDir` — **каталог запуска приложения** (`System.getProperty("user.dir")`), а не
   `workspaceRoot`. Это принципиально: `workspaceRoot` — `~/.remembrancer`, там git-репозитория
   нет, и `rev-parse` всегда падал бы, оставляя `commit_hash = NULL` даже в git-репозитории
   (FR-K-12 не выполнялся бы никогда). Для тестов путь переопределяется через конструктор
   (`GitCommitReader(Path projectDir)`); в бине — `@Value("${user.dir}")`.
   `redirectErrorStream(true)`, таймаут 3 секунды; при `IOException` / ненулевом exit code /
   таймауте — `log.debug(...)` и `Optional.empty()` (D-COMMIT-HASH-NULLABLE: вне git это
   штатная ситуация, не сбой). Строка результата валидируется как 40 hex-символов, иначе
   тоже `empty()`.

4. **`services/KnowledgeInitializer`** — `@Service @Slf4j @RequiredArgsConstructor`:
   ```java
   public int initializeIfEmpty();
   public int refreshSelf();     // используется /knowledge refresh self (05-06)
   ```
   `initializeIfEmpty()`:
   - `concurrencyGuard.withWriteLock(() -> transactionTemplate.execute(status -> { ... }))`;
   - **внутри** транзакции: если `knowledgeRepository.countAll() > 0` → `return 0`
     (D-F5: последующие запуски только проверяют существование);
   - записи создаются **напрямую через `knowledgeRepository.insert(...)`**, а не через
     `KnowledgeService.create(...)`. Причина: `create` сам берёт `withWriteLock` и
     `transactionTemplate.execute`, что дало бы вложенный lock (работает, `ReentrantLock`
     реентерабелен, но размывает границы транзакции и провоцирует будущие ошибки).
     `KnowledgeService` остаётся единственной точкой записи для интерактивных операций;
     инициализация — служебная операция одного владельца, у неё своя транзакция.
     Slug и валидация — через `KnowledgeService.slugFor(displayName)` (статический
     хелпер), чтобы правило kebab-case не дублировалось;
   - для категорий `self`, `tool`, `repo`, `general`: взять шаблон (`workspace/knowledge/<cat>.md`,
     при отсутствии — classpath), создать запись
     с `scope = "global"`, `reviewAfter = now + defaultReviewInterval`, `source = "template"`,
     `needsReview = false`;
   - для `self` — дополнительно `knowledgeRepository.updateCommitHash(id, commit)` при
     `gitCommitReader.currentCommit().isPresent()` (иначе `commit_hash` остаётся `NULL`);
   - `log.info("Инициализация знаний: добавлено {} записей", n)`.
   `refreshSelf()` — пересоздание категории `self` из шаблона: `findByCategory(SELF)`,
   `updateContent` + `updateCommitHash` (или insert, если записи нет), `review_after`
   **не меняется** (FR-K-16) — в отличие от `verify`.

5. **`config/StartupInitializer`** — добавить `KnowledgeInitializer` в конструктор и вызов
   **после** `flywayRunner.migrate()` и `topicSeedService.seedDefaultsIfEmpty()`:
   ```java
   flywayRunner.migrate();
   topicSeedService.seedDefaultsIfEmpty();
   knowledgeInitializer.initializeIfEmpty();
   processingRepository.clearStaleProcessing();
   sessionEndService.recoverCrashedSession();
   ```
   Новый `ApplicationRunner` **не создаётся** — иначе повторится дефект порядка из шага
   `04-01 audit-fixup` (порядок раннеров недетерминирован).

6. **`storage/PromptInitializer`** (файл живёт в `storage/`, не в `config/`) — добавить
   копирование knowledge-шаблонов рядом с промптами:
   `TEMPLATES_LOCATION = "prompts-templates/"` + `KNOWLEDGE_LOCATION = "knowledge-templates/"`.
   Переименование класса — отдельный шаг, здесь только расширение.

7. **`StartupChecker` не меняется.** Проверка «знания инициализированы» не добавляется:
   pre-flight по `I-24`/`WF-1` проверяет **ресурсы** (workspace, SQLite, `vec0`, LLM, модель,
   диск), а не содержимое БД; `D-ERROR-NOT-WARN` разрешает WARN только для ресурсов и
   устаревших знаний. Пустая таблица `knowledge` — не ресурс и не «устаревшее знание»,
   и в норме невозможна: `initializeIfEmpty()` вызывается из `StartupInitializer` до показа
   окна. Единственный реальный кейс («пользователь удалил все знания») восстанавливается
   `/knowledge refresh all`. Цена проверки (7-я строка прогресса в `SplashScreen`,
   i18n-ключ в 3 бандла) не оправдана.

### 3. Критерий завершения

```bash
./gradlew build
# SUCCESS: ArchitectureTest, новые тесты
```

```bash
grep -n "ApplicationRunner" src/main/java/kavalex/remembrancer/services/KnowledgeInitializer.java
# пусто — инициализация вызывается из StartupInitializer, не своим раннером
```

```bash
grep -rn "commit_hash" src/main/java/kavalex/remembrancer/services/KnowledgeInitializer.java
# только для категории self
```

**Тесты:**
- `KnowledgeInitializerTest` (unit, mocks): пустая таблица → 4 записи (`self`, `tool`,
  `repo`, `general`), все с `scope = "global"`; `countAll() > 0` → 0 вставок и ни одного
  `insert`; `GitCommitReader` вернул commit → `updateCommitHash` вызван **только** для `self`;
  пустой `Optional` → `updateCommitHash` не вызывается вовсе (не пишет `null`);
  `refreshSelf` меняет content и `commit_hash`, но не `review_after`.
- `KnowledgeInitializerIT` (реальный SQLite): первый запуск создаёт 4 строки, второй —
  не создаёт дублей (I-33); `slug` у всех непустой и уникален; `commit_hash` либо `NULL`,
  либо 40 hex; вне git-репозитория (`gitCommitReader` замокан на `empty()`) запись `self`
  создаётся с `NULL` и тест проходит (D-COMMIT-HASH-NULLABLE).
- `GitCommitReaderTest` (unit): отсутствие `git` в `PATH` / ненулевой код возврата →
  `Optional.empty()`, без исключения.

**Ручная проверка (dev):** удалить `remembrancer.db` в тестовом workspace → старт →
`SELECT category, display_name, commit_hash FROM knowledge` даёт 4 строки, у `self` — хеш
текущего коммита; повторный старт количество не меняет.

### 4. Что НЕ делается

- Git-проверка устаревания `self` (сравнение `commit_hash` с HEAD при старте) — Phase 7.
- `@Tool listKnowledge`/`readKnowledge`/`getProfile` — `05-05`.
- `/knowledge refresh <id>` с HTTP-фетчем `sources` — Phase 11 (`11-02`),
  здесь только `refresh self`/`refresh all` без сети.
- `reflect-knowledge` (обновление знаний рефлексией) — Phase 10.
- Индексация знаний в `vec_embeddings` — `05-08`.
- Переименование `PromptInitializer` — отдельная задача, не здесь.
- Новые миграции БД.

### 5. Примечания

- **Почему не отдельный `ApplicationRunner`.** Порядок раннеров в Spring Boot не определён
  (сортируется только по `@Order`/`Ordered`, а не по зависимостям) — именно это дало дефект
  в `EmbeddingBackfillRunner`. Инициализация знаний обязана идти **после** миграций,
  поэтому её место — в `StartupInitializer` (ENGINEERING §3.4: «упорядочивание через реальные
  зависимости»).
- **`ProcessBuilder` вместо JGit.** Одна команда `git rev-parse HEAD`; тянуть JGit ради неё
  означало бы +зависимость и +уязвимости. Отсутствие git — штатная ситуация (D-COMMIT-HASH-NULLABLE).
- **`source = "template"`.** В схеме `source` свободный текст; значение позволяет позже
  отличить инициализированные записи от `artifact:<id>` (promotion) и от ручных правок.
- **`review_after` для первоначальных записей.** Хоть знания из шаблона и «свежие»,
  проставляем `now + defaultReviewInterval` — иначе `/knowledge stale` их никогда не покажет
  и забытые записи не всплывут (FR-K-09).
- **`refreshSelf` не трогает `review_after`** — FR-K-16: правка содержимого (в том числе
  пересборка из шаблона) не является подтверждением актуальности; для этого есть `verify`.

## Связанные шаги

- **Предыдущий:** `05-03`.
- **Следующий:** `05-05`.
- **Разблокирует:** `05-05`, `05-06`.
