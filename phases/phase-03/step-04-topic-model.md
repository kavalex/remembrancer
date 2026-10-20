# Шаг 03-04: TopicRepository — темы на существующей таблице `topics`

## Мета

| Поле | Значение |
|---|---|
| Шаг | `03-04` |
| Фаза | Phase 3 — Темы и greeting-router (GLiNER2.5-Decide setup) |
| Сложность | низкая |
| Обязательность | обязательный |
| Зависит от | `00-04` (таблица `topics` создана Flyway), `01-03` (RawPersistService-стиль транзакций — не нужен здесь, но конвенции репозиториев), `03-03` (типы для контракта `TopicCandidate`) |
| Разблокирует | `03-05` (greeting-router: список тем, выбор, «Создать новую»), `03-07` (дерево UI), `03-08` (команды `/topic`, `/topics`) |

## Цель

Подключить `TopicRepository` к **существующей** таблице `topics` (создана Flyway в Phase 0, `V1__init.sql`) в стиле существующих JDBC-репозиториев; обеспечить минимальный CRUD + список дефолтных тем из конфигурации (`application.yml`) с однократным seeding пустой таблицы; место для кэша `topics.embedding` (заполняется в Phase 4, здесь только колонка).

## Что уже сделано

Прочитано по `src/` и миграции — честное состояние:

- **Схема уже есть** (`src/main/resources/db/migration/V1__init.sql:17-25`): `topics(topic_id TEXT PRIMARY KEY, display_name TEXT NOT NULL, description TEXT, created TEXT NOT NULL, status TEXT NOT NULL CHECK (status IN ('active','archived')), embedding BLOB)`. Изменений схемы не требуется (Flyway не трогаем).
- Репозитории в проекте пишутся по одному образцу: интерфейс + `JdbcTemplate`-реализация (writer-DS через `@Primary`), record-строка (`SummaryRow`-стиль), константа `COLUMNS`, `RowMapper` с парсингом `Instant` из ISO-строки.
- `RemembrancerProperties` — `@ConfigurationProperties(prefix="remembrancer")`, `@Validated`, вложенные `@Getter/@Setter`-классы.
- Ничего тем-специфичного в коде ещё нет (`topic_id` в summaries пишется как `NULL` — Phase 2, это допустимо и остаётся).
- GreetingService (`services/GreetingService`) — это персональное приветствие **после закрытия сессии** (Phase 2); к темам отношения не имеет — не переиспользуем имя.

## Задачи

1. **Интерфейс `TopicRepository`** + record `TopicRow(topicId, displayName, description, created, status)` в `storage`:
   - `List<TopicRow> findActive()` — `WHERE status='active' ORDER BY display_name` (для Choice-контекста 03-05 и дерева 03-07);
   - `Optional<TopicRow> findById(String topicId)`;
   - `void insert(TopicRow row)` — для «Создать новую» (03-05);
   - `void updateStatus(String topicId, String status)` — active/archived;
   - `void updateEmbedding(String topicId, byte[] embedding)` — кэш для retrieval (заполнение — Phase 4, здесь только метод + тест round-trip).
2. **`JdbcTopicRepository`** по стилю `JdbcSummaryRepository`: константа `COLUMNS`, `RowMapper` (parse `created` через `Instant.parse`), INSERT без `id` (PK задаётся свой `topic_id`).
3. **Дефолтные темы — единственный источник `application.yml`** (FR-G-06, ROADMAP §6: «список тем по умолчанию — в application.yml»). Чтобы не воспроизводить анти-паттерн «Дубль дефолта» (ENGINEERING §8): поля в `RemembrancerProperties` объявляются **без дефолта в классе** (валидация `@NotEmpty` на список), значения живут только в yml. Структура: новая секция `remembrancer.topics.defaults` — список `{topic_id, display_name, description}` (topic_id — kebab-case).
4. **Seeding при пустой таблице.** В `StartupInitializer` (существующий ApplicationRunner, после `flywayRunner.migrate()`, до `recoverCrashedSession`) добавить шаг: если `topics` пуста → INSERT дефолтных тем (status='active', `created`=now, `embedding`=NULL). Повторный старт НЕ дублирует (проверка count==0 под writer-lock через `ConcurrencyGuard` + `TransactionTemplate` — тем же шаблоном, что в SummaryService/SessionEndService).
5. **Генерация topic_id.** Утилита `TopicIds` (static, private ctor, в `storage` — рядом с репозиторием): `kebab(String displayName)` — lower-case, пробелы/`ё`→`e`, не-[a-z0-9]→`-`, схлопывание `-`, trim `-`. Используется «Создать новую» в 03-05; коллизия с существующим topic_id → `IllegalArgumentException` (fail-fast, D-FAIL-FAST), уникальность PK обеспечит БД.
6. **Тесты.**
   - IT (workspace-шаблон из SummaryReadIT): пустая таблица → seed вставил ровно N строк из yml; повторный ApplicationRunner-прогон не дублирует; `findActive` возвращает только active в алфавитном порядке; `findById` отсутствующей → empty; `updateStatus` скрывает (archived) строку из `findActive`; `updateEmbedding` round-trip byte[].
   - Unit `TopicIds`: kebab-ветки (пробелы, `ё`, регистр, дефисы, trim).
7. **i18n/DTO.** UI-дерево (03-07) и команды (03-08) берут `display_name`; для DTO/передачи в UI — record в `services`-слое по конвенциям Phase 2 (`SummaryRef`-стиль), здесь достаточно репозиторной row-модели.

## Ссылки

- **FR-G-06** (docs/REQUIREMENTS.md) — список дефолтных тем задаётся в конфигурации.
- **FR-D-06/FR-D-07** (docs/REQUIREMENTS.md) — автоопределение темы и заголовок (потребители репозитория в 03-05/03-07).
- **WF-6** (docs/WORKFLOWS.md §8) — шаги 1/8: список тем из `topics(topic_id, display_name, description)`; «Создать новую» → INSERT в `topics` (kebab-case topic_id, display_name, description, created, status='active').
- ROADMAP §6 — «TopicRepository подключается к существующей таблице topics (создана Flyway Phase 0)»; «кэш эмбеддингов темы в topics.embedding (для retrieval, не как fallback)».
- `D-FAIL-FAST`, ENGINEERING §8 («Дубль дефолта»), конвенции репозиториев/свойств — docs/ENGINEERING.md.
- `I-13`/`I-17` (docs/INVARIANTS.md) — upsert-модель индексации; колонка `embedding` — кэш, используется в Phase 4 (не fallback, D-EMBEDDINGS-LOCAL-ONLY).
- `V1__init.sql:17-25` — схема `topics` (источник истины колонок).

## Критерий завершения

1. `./gradlew build` — зелёный (UT + IT).
2. IT: seeding пустой таблицы → ровно N дефолтных строк; второй прогон — дубликатов нет (idempotent).
3. IT: `updateEmbedding` round-trip byte[]; `updateStatus` влияет на `findActive`.
4. Unit: `TopicIds.kebab` — набор кейсов (`Ёлки-Палки Ёлка` → допустимый kebab; пустая/blank строка → IllegalArgumentException).
5. Таблица тем читается тем же writer-DS; соединений/схемы не касаемся (никаких миграций в фазе).
6. `application.yml` — единственное место дефолтного списка; в классе свойств дефолта нет (grep-проверка).

## Что НЕ делается

- Векторный индекс тем и retrieval по темам — Phase 4 (`topics.embedding` только колонка/метод).
- Генерация эмбеддинга темы (nomic-embed-text) — Phase 4.
- Выбор темы через GLiNER (`Choice`/пороги) — `03-05`.
- Дерево тем в UI, заголовок чата — `03-07`.
- Команды `/topic`, `/topics`, `/new` — `03-08`.
- L2/L3 иерархия тем (Phase 8).
