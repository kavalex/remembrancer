# 05-07. Promotion артефакта в знание

## Мета

| Поле | Значение |
|---|---|
| Шаг | `05-07` |
| Фаза | Phase 5 — Артефакты, знания, promotion, UI-редактор |
| Сложность | средняя |
| Обязательность | обязательный |
| Зависит от | `05-01` (`ArtifactService.findDetail`), `05-03` (`KnowledgeService.create`), `05-06` (`/knowledge` диспетчер) |
| Разблокирует | `05-09` (редактор знания, созданного promotion) |

## Цель

Превратить полезный артефакт в запись курируемой базы знаний — вручную (`/knowledge from`)
или по инициативе LLM (`@Tool promoteToKnowledge`), с сохранением происхождения
(`source = artifact:<id>`, URL в `sources`) и пометкой `needs_review = 1` (FR-A-09, WF-14).

## Ссылки

**Требования:** FR-A-09, FR-K-03.
**Решения:** D-C1, D-NO-VERIFIED-AT, D-D5, D-CONCURRENCY, D-FAIL-FAST.
**Инварианты:** I-13, I-17.
**Разделы:** `DATA_MODEL §3.6`, `§3.7`; `WORKFLOWS §WF-14`, `§WF-17`; `ENGINEERING §1`.

---

## Содержание

### 1. Что уже есть

- `services/ArtifactService.findDetail(String)` (`05-01`) → `Optional<ArtifactDetail>`
  с полями `artifactId`, `topicId`, `type`, `title`, `content`, `created`, `updated`.
- `services/KnowledgeService.create(KnowledgeCategory, String scope, String displayName,
  String content, Instant reviewAfter, String source)` (`05-03`); `slug` и коллизии — внутри.
- `storage/KnowledgeRepository` — колонки `sources` (JSON-массив URL), `source`
  (свободный текст, при promotion — `artifact:<id>`), `needs_review`.
- `ui/KnowledgeCommandHandler` (`05-06`) — диспетчер `/knowledge` с заглушкой
  `knowledge.from.notReady`.
- `core/RetrievalService` — `@Tool saveArtifact/listArtifacts/readArtifact` (`05-01`).

### 2. Задачи

1. **`services/KnowledgeService`** — метод promotion:
   ```java
   public String promoteFromArtifact(String artifactId, KnowledgeCategory category, String displayName);
   ```
   Поведение:
   - `artifactService.findDetail(artifactId)` → пусто → `EmptyResultDataAccessException`
     (для `@Tool` — оборачивается в сообщение, см. п. 3);
   - `displayName` при `null`/пустом — `artifact.title()` (FR-A-09 допускает выбор имени,
     но не требует его обязательности);
   - `scope` — `artifact.topicId()` при непустом, иначе `"global"` (знание наследует область
     артефакта; глобальный артефакт без темы → глобальное знание);
   - `sources` — URL, извлечённые из содержимого артефакта (регулярное выражение по
     `https?://\S+`, дедуплицированные, максимум 20); при отсутствии URL — `null`
     (колонка nullable, пустой JSON-массив создавать не нужно);
   - `source = "artifact:" + artifactId`;
   - `needsReview = true` (созданное знание требует проверки человеком);
   - `reviewAfter = now + defaultReviewInterval` (FR-K-09: иначе запись сразу попадёт в stale);
   - одна транзакция: `insert` знания + `embeddingService.indexKnowledge(...)`
     (I-17; метод индексации появится в `05-08` — см. п. 4 про порядок).
   Возвращает `knowledgeId`.
   **Важно:** артефакт при promotion **не удаляется** и не помечается — WF-14 не требует
   обратной связи; артефакт остаётся в своей теме.

2. **`ui/KnowledgeCommandHandler`** — заменить заглушку `knowledge.from.notReady`:
   ```
   /knowledge from <artifactId> <category> <displayName…>
   ```
   - `parts.length < 4` → `showError(knowledge.usage.from)`;
   - `<category>` через `KnowledgeCategory.fromDb`, ошибка → `knowledge.usage.from`;
   - `displayName` — всё, что после категории, склеенное пробелом (может содержать пробелы);
   - вызов `promoteFromArtifact` на `chatExecutor`, ответ — `showInfo(knowledge.promoted, id)`;
   - `EmptyResultDataAccessException` → `knowledge.notFound` (артефакт не найден).

3. **`core/RetrievalService`** — `@Tool promoteToKnowledge`:
   ```java
   @Tool(description = "Превращает артефакт в запись базы знаний (категория self/tool/repo/general).")
   public String promoteToKnowledge(@ToolParam String artifactId,
                                    @ToolParam String category,
                                    @ToolParam(required = false) String displayName);
   ```
   Семантика для LLM: при отсутствии артефакта возвращает **строку-ошибку**
   (`"artifact not found: <id>"`), а не исключение — иначе исключение ломает цикл
   tool-calling и пользователь видит технический текст. Это осознанное отличие от
   остальных инструментов (`readSummary` → `null`): здесь мутирующая операция, и
   молчаливый `null` LLM воспримет как успех.
   Неизвестная категория — тоже строка-ошибка с перечнем допустимых значений.

4. **Порядок относительно `05-08`.** `promoteFromArtifact` обязан индексировать знание
   (I-17), но `EmbeddingService.indexKnowledge` появляется только в `05-08`.
   Решение: в `05-07` вставка идёт **без** индексации, а `05-08` добавляет
   `embeddingService.indexKnowledge(...)` в ту же транзакцию. Это единственное место в фазе,
   где инвариант временно не выполняется; коммит `05-07` не считается закрытием фазы,
   критерий фазы 5 проверяется после `05-08`. Альтернатива (сначала `05-08`, потом `05-07`)
   отвергнута: команды и инструменты логичнее собрать до индексации, а `05-08` — последний
   шаг перед UI-редактором, где индекс проверяется интеграционно.
   В javadoc метода — ссылка на `05-08` и I-17.

5. **i18n** — `knowledge.usage.from`, `knowledge.promoted={0}`, `knowledge.from.error={0}`;
   удалить `knowledge.from.notReady` из всех трёх бандлов (стал не нужен).

### 3. Критерий завершения

```bash
./gradlew build
# SUCCESS: ArchitectureTest, новые тесты
```

```bash
grep -n "artifact:" src/main/java/kavalex/remembrancer/services/KnowledgeService.java
# ровно одно место — формирование source при promotion
```

**Тесты:**
- `KnowledgeServiceTest` (расширить): `promoteFromArtifact` без артефакта →
  `EmptyResultDataAccessException`; `displayName = null` → берётся `artifact.title()`;
  артефакт с `topicId` → знание в том же scope; артефакт без темы → `scope = "global"`;
  `source = "artifact:ar-…"`; `needsReview = true`; `reviewAfter` не `null`;
  URL из содержимого попадают в `sources` (2 URL → JSON-массив из 2 элементов,
  дубликаты схлопнуты); без URL → `sources = null`; артефакт после promotion не изменён
  (`verify(artifactService, never()).delete(...)` и `never()).reassign(...)`).
- `KnowledgeCommandHandlerTest` (расширить): `/knowledge from ar-1 self "Мой инструмент"`
  → `promoteFromArtifact("ar-1", SELF, "Мой инструмент")` и `showInfo(knowledge.promoted)`;
  `/knowledge from ar-1` (мало аргументов) → `knowledge.usage.from`;
  `/knowledge from ar-1 bogus X` → `knowledge.usage.from`;
  артефакт не найден → `knowledge.notFound`.
- `RetrievalServiceTest` (расширить): `promoteToKnowledge("ar-missing", "self", null)` →
  строка, содержащая `not found`, без исключения; `promoteToKnowledge("ar-1", "bogus", null)` →
  строка-ошибка с перечнем категорий; успешный вызов → `knowledgeId`.
- `PromotionIT` (реальный SQLite): артефакт → promotion → строка в `knowledge` с
  `source = artifact:<id>`, `needs_review = 1`, `scope` унаследован; артефакт на месте;
  после `05-08` — ещё и строка в `vec_embeddings` со `scope='knowledge'`.

**Ручная проверка (dev):** сохранить артефакт, выполнить `/knowledge from ar-… general "Мой вывод"`
→ `/knowledge` показывает новую запись с пометкой ⚠ (needs_review), `/knowledge verify <id>`
снимает пометку.

### 4. Что НЕ делается

- Автоматическое предложение promotion рефлексией — Phase 10.
- Удаление артефакта после promotion — WF-14 этого не требует.
- Индексация знания в `vec_embeddings` — `05-08` (см. п. 4 примечаний к порядку).
- Открытие созданного знания в редакторе — `05-09`.
- HTTP-проверка `sources` — Phase 11.
- Массовый promotion нескольких артефактов — вне фазы.

### 5. Примечания

- **Почему `needs_review = 1`.** Перенос текста в курируемую базу — это повышение статуса
  источника; человек должен подтвердить (`/knowledge verify`). Иначе база быстро заполняется
  непроверенными выдержками и `/knowledge stale` теряет смысл.
- **Почему `sources` извлекаются из контента.** Артефакт типа `search_result` содержит URL
  в теле, отдельной колонки для ссылок в `artifacts` нет (схема Phase 0). Регулярка —
  достаточный компромисс без изменения схемы.
- **Строка-ошибка в `@Tool`.** Spring AI передаёт исключение как ошибку инструмента, и
  модель часто повторяет вызов; текстовая ошибка позволяет LLM корректно
  переформулировать ответ пользователю.
- **`displayName` с пробелами.** Аргумент склеивается из остатка строки — иначе
  «Мой инструмент» развалилось бы на два токена и стало бы ошибкой парсинга.

## Связанные шаги

- **Предыдущий:** `05-06`.
- **Следующий:** `05-08`.
- **Разблокирует:** `05-09`.
