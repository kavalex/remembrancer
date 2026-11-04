# 05-05. Retrieval по знаниям: `listKnowledge`, `readKnowledge`, `getProfile`

## Мета

| Поле | Значение |
|---|---|
| Шаг | `05-05` |
| Фаза | Phase 5 — Артефакты, знания, promotion, UI-редактор |
| Сложность | средняя |
| Обязательность | обязательный |
| Зависит от | `05-03` (`KnowledgeService`, `KnowledgeCategory`), `05-04` (инициализация) |
| Разблокирует | `05-06` (команды используют те же чтения), `05-09` (редактор профиля) |

## Цель

Дать LLM доступ к знаниям по требованию (FR-K-07, FR-K-08) и к профилю пользователя
(FR-K-13, D-D1), не раздувая контекст: в промпт попадает только оглавление, содержимое —
отдельным вызовом.

## Ссылки

**Требования:** FR-K-07, FR-K-08, FR-K-13.
**Решения:** D-D1, D-D4, D-FAIL-FAST, D-NO-VERIFIED-AT.
**Инварианты:** I-22.
**Разделы:** `ARCHITECTURE §6.1`, `§19.10`; `DATA_MODEL §3.6`, `§3.9`; `WORKFLOWS §WF-18`; `ENGINEERING §1`.

---

## Содержание

### 1. Что уже есть

- `services/KnowledgeService.catalog(int)`, `byCategory(...)`, `findDetail(...)` (`05-03`).
- `storage/KnowledgeRepository.findByScope(...)`, `findByCategory(...)`.
- `core/RetrievalService` — `@Tool listSummaries`, `readSummary`, `searchMemory`,
  `searchTopicMemory` (фазы 2, 4) и `saveArtifact`, `listArtifacts`, `readArtifact` (`05-01`);
  константы `DEFAULT_LIMIT = 10`, `MAX_LIMIT = 50`, `MAX_SEARCH_LIMIT = 20`.
- Таблицы `soul` и `user_profile` с seed-строками `id = 1` (Flyway Phase 0, `V1__init.sql`
  строки 348, 364); Java-кода, читающего их, **нет**.
- `storage/JdbcTemplateConfig` — writer/read-шаблоны (D-READ-POOL-JDBCTEMPLATE).

### 2. Задачи

1. **`storage/ProfileRepository`** — минимальный порт для seed-строк (в `services` его
   потребляют `KnowledgeService` и редактор `05-09`):
   ```java
   record Profile(String content, Instant updated) {}
   record Soul(String content, int version, Instant updated) {}

   Optional<Profile> findProfile();
   Optional<Soul> findSoul();
   int updateProfile(String content, Instant updated);
   int updateSoul(String content, int version, Instant updated);
   ```
   Реализация `storage/JdbcProfileRepository` — `SELECT content, updated FROM user_profile WHERE id = 1`
   через read-шаблон; `UPDATE ... WHERE id = 1` через writer. `updateSoul` пишет
   `version` явно (инкремент делает сервис, см. `05-09`).
   Порт объявляется здесь, потому что читать профиль впервые нужно в этом шаге;
   `updateProfile`/`updateSoul` пишет `05-09` (`EditService`). Оба метода живут в одном
   интерфейсе одной фазы — это не мёртвый код, а объявленный контракт шага, который
   используется через два шага (ENGINEERING §8 запрещает «поле на будущее» между
   фазами, но не внутри одной).

2. **`services/ProfileService`** — `@Service @Slf4j @RequiredArgsConstructor`:
   ```java
   public Optional<String> profileContent();
   public Optional<String> soulContent();
   ```
   Проброс `ProfileRepository` с DEBUG-логированием; отсутствие строки (её удалили) —
   `Optional.empty()`, не исключение (D-F6: pre-flight восстанавливает seed, но чтение
   не должно падать).

3. **`core/RetrievalService`** — три `@Tool`-метода + зависимости `KnowledgeService`,
   `ProfileService`:
   ```java
   @Tool(description = "Возвращает оглавление базы знаний (id, категория, область, название, "
                     + "признак «требует проверки»). Содержимое — отдельным вызовом readKnowledge.")
   public List<KnowledgeRef> listKnowledge(
           @ToolParam(required = false) String category,
           @ToolParam(required = false) Integer limit);

   @Tool(description = "Возвращает полный текст знания по идентификатору. Если знания нет — null.")
   public KnowledgeDetail readKnowledge(@ToolParam String knowledgeId);

   @Tool(description = "Возвращает профиль пользователя (интересы, стиль общения, предпочтения). Если профиля нет — null.")
   public String getProfile();
   ```
   - `listKnowledge`: `category == null` → `catalog(effectiveLimit)`; иначе
     `KnowledgeCategory.fromDb(category)` (неизвестная категория → `IllegalArgumentException`;
     ошибка ввода LLM, а не сбой) + фильтрация по лимиту. Лимит клампится
     `DEFAULT_LIMIT`/`MAX_LIMIT` — тот же приём, что в `listSummaries`.
     `KnowledgeCategory` живёт в `services/` (`05-03`), поэтому `core/` может импортировать
     её напрямую — ограничение ArchUnit `core ∤ storage` не затрагивается; в `storage/`
     категория остаётся строкой (`KnowledgeRow.category`).
   - `readKnowledge`: отсутствие → `null`, не исключение — ровно как `readSummary`;
     решение о формулировке принимает LLM.
   - `getProfile`: `null` при отсутствии строки; содержимое — как есть (Markdown),
     обрезка до 20 000 символов по WF-18 не требуется (профиль мал), но защитная
     обрезка допускается без изменения семантики.
   - `Optional` в `@Tool`-возвратах не используется: Spring AI сериализует результат
     инструмента в JSON, и обёртка даёт модели схему, которую она трактует непредсказуемо
     (`{present: true, value: ...}` вместо текста). `Optional` остаётся во внутренних
     API (`KnowledgeService.findDetail`, `ProfileService.*`).

4. **`services/KnowledgeService`** — при необходимости добавить `catalog(int limit)`-фильтр по
   категории без второго запроса:
   ```java
   public List<KnowledgeRef> catalog(KnowledgeCategory category, int limit);
   ```

5. **Автодополнение `/knowledge`** — источник подсказок для UI:
   ```java
   public List<String> commandHints();   // ["add", "self", "tools", "stale", "open", "verify",
                                          //  "postpone", "from", "refresh"]
   ```
   В `05-05` метод только объявляется и покрывается тестом (реальная привязка к UI —
   в `05-06`, где появляется сама команда); это позволяет `05-06` не менять контракт.

6. **`i18n`** — ключи подсказок не требуются (идентификаторы команд не переводятся);
   сообщения команд добавляются в `05-06`.

### 3. Критерий завершения

```bash
./gradlew build
# SUCCESS: ArchitectureTest, новые тесты
```

```bash
grep -n "user_profile" src/main/java/kavalex/remembrancer/core/
# пусто — core читает профиль только через services.ProfileService
```

**Тесты:**
- `RetrievalServiceTest` (расширить существующий): `listKnowledge(null, null)` → `catalog(10)`;
  `listKnowledge(null, 100)` → клампится до 50; `listKnowledge("self", 5)` → фильтр `SELF`;
  `listKnowledge("unknown", 5)` → `IllegalArgumentException`; `readKnowledge("missing")` →
  `null`; сбой `KnowledgeService` пробрасывается; `getProfile()` возвращает содержимое
  из `ProfileService`, при отсутствии — `null`. Отдельный тест: возвращаемый тип `@Tool`-методов
  не обёрнут в `Optional` (проверка через рефлексию сигнатур `RetrievalService`).
- `ProfileServiceTest` (unit, mocks): строки есть → содержимое; строки нет → `Optional.empty()`;
  сбой репозитория пробрасывается.
- `ProfileRepositoryIT` (реальный SQLite): seed-строки видны после миграций;
  `user_profile.id = 1` и `soul.id = 1` читаются без исключений.

**Ручная проверка (dev):** спросить в чате «что ты обо мне знаешь?» → LLM вызывает
`getProfile` и пересказывает содержимое; «какие у тебя знания?» → `listKnowledge` отдаёт
оглавление, затем `readKnowledge` по конкретному id.

### 4. Что НЕ делается

- Команды `/knowledge *` и парсинг аргументов — `05-06`.
- Promotion — `05-07`.
- Индексация знаний — `05-08`.
- Редактирование профиля/души — `05-09` (`EditService`).
- `@Tool getL3` — Phase 8 (`08-04`).
- Кэширование оглавления знаний в контексте диалога — оптимизация вне фазы.

### 5. Примечания

- **Только оглавление в контексте.** `KnowledgeRef` (без `content`) — прямое следствие
  FR-K-07 и WF-18: полный текст знаний в системный промпт не попадает никогда, только
  по явному вызову `readKnowledge`.
- **`getProfile` — не `@Tool`-поиск.** Профиль читается целиком, без семантики; это
  отдельный инструмент, чтобы LLM не смешивала его со знаниями (D-D1).
- **Категория как строка на входе.** LLM передаёт `"self"`, `"tool"` и т. п.; приведение
  к enum — в сервисе, а не в атрибуте `@ToolParam` (`enum` в описании схемы
  усложнил бы восприятие модели).
- **Почему порт профиля появился здесь, а не в `05-09`.** Чтение профиля нужно уже
  сейчас (`getProfile`); объявить сразу и writer-методы дешевле, чем менять интерфейс
  в следующем шаге.
- **Ошибки чтения** — ERROR + сообщение в чат (D-ERROR-NOT-WARN); `null` из `@Tool` —
  штатный «не найдено».

## Связанные шаги

- **Предыдущий:** `05-04`.
- **Следующий:** `05-06`.
- **Разблокирует:** `05-06`, `05-09`.
