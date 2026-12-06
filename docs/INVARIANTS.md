# INVARIANTS.md — Remembrancer

## 1. Область применения

Документ фиксирует **инварианты проекта** — утверждения, которые всегда истинны для корректно работающей системы. Инварианты:

- выводятся из нормативных решений (`DECISIONS.md`);
- используются при code review, в CI и при разработке;
- служат чек-листом при изменении схемы, workflow, документации;
- проверяются автоматически, где это возможно.

**Иерархия при конфликте:** `DECISIONS.md` → `INVARIANTS.md` → документ-владелец концепта.

**Уровни проверки:**
- **E1 (Enforcement):** `CHECK`-констрейнт в SQLite — нарушение невозможно физически.
- **E2 (Application):** валидация в приложении, транзакционная проверка.
- **E3 (Test):** интеграционный или unit-тест.
- **E4 (Script):** проверка в `tools/doc-consistency.sh`.
- **E5 (Review):** проверка при code review / ручной контроль.

Каждый инвариант имеет идентификатор `I-N` и владельца (`D-*`). Остальные документы ссылаются на `I-N`, а не пересказывают содержание.

---

## 2. Инварианты БД (schema-level)

Инварианты, которые можно обеспечить `CHECK`-констрейнтами в SQLite. Проверяются при каждом INSERT/UPDATE.

### I-1. Активная сессия — nullable end_reason

**Формулировка:** для любой строки в `sessions`:
```
(ended_at IS NULL) ⇔ (end_reason IS NULL)
```
Активная сессия: `ended_at IS NULL` и `end_reason IS NULL`. Завершённая: оба заполнены.

**Источник:** `D-SESSION-ACTIVE-NULLABLE`.
**Уровень:** E1.
**Реализация:**
```sql
CHECK ((ended_at IS NULL) = (end_reason IS NULL))
```

### I-2. Допустимые значения end_reason

**Формулировка:** если `end_reason` заполнен, его значение ∈ {`user_command`, `timeout`, `crash`, `shutdown`}.

**Источник:** `D-SESSION-ACTIVE-NULLABLE`, `DATA_MODEL §3.2`.
**Уровень:** E1.
**Реализация:**
```sql
CHECK (end_reason IS NULL OR end_reason IN ('user_command','timeout','crash','shutdown'))
```

### I-3. Единственная строка в single-row таблицах

**Формулировка:** таблицы `soul`, `user_profile`, `processing` содержат **не более одной** строки с `id = 1`.

**Источник:** `DATA_MODEL §3.8`, `§3.9`, `§3.15`.
**Уровень:** E1.
**Реализация:**
```sql
CHECK (id = 1)
```

### I-4. attempts в допустимом диапазоне

**Формулировка:** для любой строки в `pending_operations`: `attempts ∈ [1, 4]`.

**Источник:** `D-E8`.
**Уровень:** E1.
**Реализация:**
```sql
CHECK (attempts >= 1 AND attempts <= 4)
```
**Примечание:** после 4 попыток статус становится `failed`, дальнейшие инкременты не выполняются (E2 в `PendingOperationsService`).

### I-5. Статусы в перечислениях

**Формулировка:** значения `status` ограничены допустимыми множествами:

| Таблица | Поле | Допустимые значения |
|---|---|---|
| `summaries` | `status` | `saved`, `on_clarification` |
| `summaries` | `level` | `L1`, `L2`, `L3` |
| `knowledge` | `category` | `self`, `tool`, `repo`, `general` |
| `soul_proposals` | `status` | `pending`, `accepted`, `rejected`, `edited` |
| `reflection_runs` | `status` | `completed`, `partial`, `failed` |
| `pending_operations` | `status` | `pending`, `running`, `failed`, `cancelled` |
| `processing` | `step` | см. `DATA_MODEL §3.15` |
| `topics` | `status` | `active`, `archived` |
| `artifacts` | `type` | `note`, `excerpt`, `search_result`, `draft` |

**Источник:** `DATA_MODEL §3`.
**Уровень:** E1.
**Реализация:** `CHECK (field IN (...))` для каждой таблицы.

### I-6. revision ≥ 1

**Формулировка:** для любой строки в `summaries`: `revision >= 1`. Начальное значение — 1.

**Источник:** `D-L3-REVISION-HISTORY`.
**Уровень:** E1.
**Реализация:**
```sql
CHECK (revision >= 1)
```

### I-7. Календарные события — валидный диапазон

**Формулировка:** для любой строки в `calendar_events`:
- если `end` заполнен: `end >= start`;
- если `repeat_until` заполнен: `repeat_until >= start`.

**Источник:** `D-CALENDAR-VALIDATION`.
**Уровень:** E1 (проверка при INSERT/UPDATE), E2 (валидация до записи).
**Реализация:**
```sql
CHECK (end IS NULL OR end >= start)
CHECK (repeat_until IS NULL OR repeat_until >= start)
```

### I-8. commit_hash — только для self

**Формулировка:**
- `knowledge.commit_hash` заполняется только при `category = 'self'`;
- для остальных категорий `commit_hash IS NULL`.

Вне git-репозитория `commit_hash` для `self` также может быть `NULL`.

**Источник:** `D-COMMIT-HASH-NULLABLE`, `D-C1`.
**Уровень:** E1, E2.
**Реализация:**
```sql
CHECK (commit_hash IS NULL OR category = 'self')
```

### I-9. Одна активная операция processing

**Формулировка:** таблица `processing` содержит **ровно одну** строку (`id = 1`), где `active ∈ {0, 1}`.

**Источник:** `D-CONCURRENCY`, `DATA_MODEL §3.15`.
**Уровень:** E1.
**Реализация:** `CHECK (active IN (0, 1))` + `CHECK (id = 1)`.

### I-10. Идентификаторы — непустые

**Формулировка:** все PK-поля (`summary_id`, `session_id`, `topic_id`, `knowledge_id`, `artifact_id`, `event_id`, `proposal_id`, `run_id`, `brief_id`, `operation_id`) — `NOT NULL` и непустые.

**Источник:** `DATA_MODEL §3`, `GLOSSARY §6`.
**Уровень:** E1.
**Реализация:** `TEXT PRIMARY KEY` (в SQLite неявно `NOT NULL`).

---

## 3. Cross-table инварианты

Проверяются приложением (E2) и/или интеграционными тестами (E3).

### I-11. Ровно одна L3 на тему

**Формулировка:** для каждого `topic_id` в `summaries` существует **не более одной** строки с `level = 'L3'`.

**Источник:** `D-E7`, `D-L3-REVISION-HISTORY`, `DATA_MODEL §3.3`.
**Уровень:** E2, E3.
**Реализация:** `L3Generator` выполняет `UPDATE` (не `INSERT`); при отсутствии строки — создаёт. Уникальный частичный индекс:
```sql
CREATE UNIQUE INDEX idx_summaries_one_l3_per_topic
  ON summaries(topic_id) WHERE level = 'L3' AND topic_id IS NOT NULL;
```

### I-12. L3 не привязан к сессии

**Формулировка:** если `summaries.level = 'L3'`, то `session_id IS NULL`.

**Источник:** `D-B5`, `DATA_MODEL §3.3`.
**Уровень:** E1.
**Реализация:**
```sql
CHECK (level != 'L3' OR session_id IS NULL)
```

### I-13. vec_embeddings — уникальность по (scope, entity_id)

**Формулировка:** для любой пары `(scope, entity_id)` в `vec_embeddings` существует **не более одной** строки.

**Источник:** `D-VEC-UNIQUE-LOGICAL-KEY`.
**Уровень:** E2 (перед INSERT — DELETE), E3.
**Реализация:** `vec0` не поддерживает `UNIQUE`. Правило обеспечивается `EmbeddingRepository.upsert()`: перед INSERT выполняется `DELETE FROM vec_embeddings WHERE scope = ? AND entity_id = ?`.
**Тест:** после двойной индексации одной сущности в таблице одна строка.

### I-14. Размерность эмбеддингов = 768

**Формулировка:** `vec_embeddings.vector` имеет размерность 768, что соответствует модели `nomic-embed-text`.

**Источник:** `D-EMBEDDINGS-LOCAL-ONLY`, `D-VEC-EMBEDDINGS-ONE-TABLE`.
**Уровень:** E2, E3.
**Реализация:** схема `vec0(vector float[768] ...)`; `EmbeddingService` использует фиксированную модель.
**Тест:** попытка записать вектор другой размерности → исключение.

### I-15. chat_memory — только реплики

**Формулировка:** `chat_memory` содержит записи только с ролями `user` и `assistant`. Tool-calls, tool-responses и thinking в таблице отсутствуют.

**Источник:** `D-B1`, `D-FLYWAY-CHAT-MEMORY`.
**Уровень:** E2, E3.
**Реализация:** кастомный `ChatMemory` или фильтрация перед записью.
**Тест:** после диалога с tool-calls в `chat_memory` нет записей с ролью `tool`.

### I-16. Каждое саммари L1/L2 имеет эмбеддинг

**Формулировка:** для каждой строки `summaries` с `level ∈ {L1, L2}` существует ровно одна строка в `vec_embeddings` с `scope = 'summary'` и `entity_id = summary_id`.

**Источник:** `FR-S-04`, `FR-IDX-01`, `DATA_MODEL §3.18`.
**Уровень:** E2, E3.
**Реализация:** индексация в одной транзакции с записью саммари.
**Тест:** после `summarize` количество эмбеддингов совпадает с количеством L1/L2.

### I-17. Каждое знание и артефакт имеет эмбеддинг

**Формулировка:** для каждой строки `knowledge` (`artifacts`) существует ровно одна строка в `vec_embeddings` с `scope = 'knowledge'` (`'artifact'`) и соответствующим `entity_id`.

**Источник:** `FR-A-06`, `FR-K-16`, `FR-IDX-01`.
**Уровень:** E2, E3.
**Реализация:** `EditService`, `KnowledgeRepository`, `ArtifactRepository` — индексация в одной транзакции.

### I-18. summaries_fts синхронизирован с summaries

**Формулировка:** количество строк в `summaries_fts` совпадает с количеством строк в `summaries`.

**Источник:** `DATA_MODEL §3.4`, `D-ALL-IN-SQLITE`.
**Уровень:** E2 (триггеры), E3.
**Реализация:** триггеры `summaries_ai`, `summaries_ad`, `summaries_au`.
**Тест:** после серии INSERT/UPDATE/DELETE количества совпадают.

### I-19. Приоритет при retrieval — knowledge > summary > artifact

**Формулировка:** при равном `score` в результатах поиска порядок: `knowledge`, затем `summary`, затем `artifact`.

**Источник:** `D-D5`, `FR-SR-06`.
**Уровень:** E2.
**Реализация:** `SearchService.merge()` — стабильная сортировка с явным приоритетом.
**Тест:** при равных score в топе `knowledge`.

### I-20. Ссылочная целостность через FK

**Формулировка:** все FK-поля (`summaries.topic_id`, `artifacts.topic_id`, `knowledge.scope` (когда `<topic_id>`), `calendar_events.topic_id`, `soul_proposals.run_id`, `pending_briefs.run_id`, `pending_operations.session_id`) ссылаются на существующие записи.

**Источник:** `DATA_MODEL §3`.
**Уровень:** E1 (`PRAGMA foreign_keys=ON`), E2 (каскады).
**Реализация:** включить `PRAGMA foreign_keys=ON` в `connection-init-sql`. Для `summaries.topic_id` — `ON DELETE SET NULL` (тема удаляется, саммари остаётся без темы).

---

## 4. Инварианты процессов

Проверяются через тесты, логи, поведение UI.

### I-21. Рефлексия атомарна (fail-fast)

**Формулировка:** при недоступности NLI или LLM во время рефлексии — вся рефлексия завершается со `status = failed`, `failed_reason` заполнен. Никакие частичные результаты не сохраняются в `reflection_runs` как `completed`.

**Источник:** `D-NO-FALLBACK-REFLECTION`, `FR-R-08`.
**Уровень:** E2, E3.
**Реализация:** единая транзакция либо маркер `failed` до коммита частичных изменений.
**Тест:** при отключении NLI вызов `/reflect` → `failed_reason`, `summaries.contradicts` не изменяется.

### I-22. Диалог не ставится в очередь

**Формулировка:** при сбое LLM во время диалога не создаётся запись в `pending_operations`. Реплика пользователя остаётся в `messages`, ответ не откладывается.

**Источник:** `D-DIALOG-NO-QUEUE`.
**Уровень:** E2, E3.
**Реализация:** `DialogTask` не вызывает `PendingOperationsService.enqueue()`.
**Тест:** после сбоя LLM в `pending_operations` нет записей типа `dialog`.

### I-23. UI блокируется только на archive/summarize/persist

**Формулировка:** `OverlayBlocker` активен только при `processing.step ∈ {archive, summarize, persist}`. Шаги `reflect-*` не блокируют UI.

**Источник:** `D-REFLECTION-NON-BLOCKING-UI`, `D-CONCURRENCY`.
**Уровень:** E2, E5.
**Реализация:** `OverlayBlocker.activate()` проверяет `step`.
**Тест (вручную):** во время `/reflect` UI остаётся доступным.

### I-24. Pre-flight не пропускает критичные сбои

**Формулировка:** если хотя бы одна критичная проверка pre-flight провалена, приложение переходит в `DiagnosticScreen` и не открывает `MainWindow`.

**Критичные:** LLM, модели, workspace, SQLite, `sqlite-vec`, NLI (при `remembrancer.reflection.enabled=true`).

**Источник:** `D-NLI-CRITICAL-IF-REFLECTION`, `FR-PF-02`.
**Уровень:** E2, E3.

### I-25. attempts считается с 1

**Формулировка:** при добавлении операции в `pending_operations` значение `attempts = 1`. После каждой неудачной попытки — инкремент.

**Источник:** `D-E8`.
**Уровень:** E2, E3.

### I-26. Backoff соблюдается

**Формулировка:** `next_retry` для попыток 1, 2, 3 равен `last_attempt + {1 мин, 5 мин, 15 мин}`. После 4-й неудачи статус `failed`, `next_retry = NULL`.

**Источник:** `D-E8`.
**Уровень:** E2, E3.

### I-27. Идемпотентность WF-8

**Формулировка:** повторный запуск WF-8 для сессии, у которой уже есть архив и саммари, не создаёт дубликатов: повторная суммаризация того же содержимого возвращает существующее саммари (ключ идемпотентности — `content_hash`), а изменённое содержимое добавляет новое саммари рядом со старым (WF-8, шаг 4).

**Источник:** `D-E11`.
**Уровень:** E2, E3.
**Реализация:** проверка `sessions.archive_path IS NOT NULL` перед архивацией; проверка `summary_id` по `(session_id, content_hash)` c `superseded_by IS NULL` перед вставкой — `SummaryRepository.findBySessionAndHash`.

### I-48. Пути в БД и манифесте — относительные

**Формулировка:** всё, что хранится в БД или в манифесте профиля как путь (`sessions.archive_path`, компоненты `workspace-manifest.json`, `plan.json`), задаётся относительно корня рабочей директории. Абсолютные пути, `..` и буквы дисков запрещены.

**Источник:** `D-PORTABLE-RELATIVE-PATHS`.
**Уровень:** E2, E3.
**Реализация:** `WorkspaceLayout.isPortablePath()` — единая проверка; `resolvePortable()` не выпускает путь за корень (защита от zip-slip).
**Тест:** `WorkspaceLayoutTest.absoluteAndParentPathsAreNotPortable`, `RestoreServiceTest.unsafeEntryNameIsRejected`.

### I-49. Снимок БД для резервной копии — согласованный

**Формулировка:** резервная копия содержит БД, снятую `VACUUM INTO` на writer-соединении под `ConcurrencyGuard.withWriteLock`, а не копию файла: копирование файла на живой базе в режиме WAL даёт несогласованный снимок.

**Источник:** `D-PORTABLE-VACUUM-SNAPSHOT`.
**Уровень:** E2, E3.
**Тест:** `BackupServiceTest.snapshotIsValidSqliteWithData`, `snapshotRefusesExistingTarget`.

### I-50. Восстановление профиля двухфазное

**Формулировка:** замена `remembrancer.db` выполняется только при старте, до открытия первого соединения (`WorkspaceInitializer.initialize()` → `RestoreApplier.applyIfPending()`). На работающем приложении разрешена только подготовка в `.restore/`, после которой приложение обязано завершиться; команда запрещена при активной сессии и непустой очереди операций.

**Источник:** `D-PORTABLE-TWO-PHASE-RESTORE`.
**Уровень:** E2, E3, E5.
**Реализация:** `RestoreService.prepare()` (фаза A) + `RestoreApplier` (фаза B); текущая БД перед заменой копируется в `backups/workspace-backup-<timestamp>/` вместе с `-wal`/`-shm`.
**Тест:** `RestoreApplierTest.currentDatabaseIsBackedUpBeforeReplacement`, `PortabilityCommandHandlerTest.successfulPrepareEndsTheSession`, `restoreIsRefusedWhileSessionIsActive`.

---

### I-51. Движок речи не открывает аудиоустройства

**Формулировка:** микрофон и динамики открывает только ядро (`AudioService`, `javax.sound.sampled`). `SpeechToTextEngine` получает `AudioClip` и возвращает `Transcript`; `TextToSpeechEngine` получает текст и возвращает `AudioClip`. Плагин не имеет доступа к `javax.sound.sampled`, `javax.sound.midi` и не может читать чужой аудиопоток.

**Источник:** `D-PLUGIN-AUDIO-IN-CORE`, `FR-VO-07`.
**Уровень:** E2, E3, E5.
**Реализация:** контракты `plugin.api` не содержат ссылок на `javax.sound.*`; `AudioService` живёт в `services/voice/`.
**Тест:** канарейка ArchUnit — `plugin.api` не зависит от `javax.sound..`; `AudioServiceTest` — захват и воспроизведение только в ядре.

### I-52. Контракты `plugin.api` без вендорных типов

**Формулировка:** в `kavalex.remembrancer.plugin.api` и `...plugin.api.ui` нет типов Spring, Spring AI, ONNX, Whisper JNI, Jackson и внутренних пакетов приложения. Разрешены только JDK и сам `plugin.api`. Фильтрующий `PluginClassLoader` реализует то же правило во время выполнения.

**Источник:** `D-PLUGIN-NO-VENDOR-IN-API`.
**Уровень:** E2, E3, E4.
**Реализация:** `PluginClassLoader` пускает только `java.*`, `javax.swing..`-исключения нет, `javafx.*` для `plugin.api.ui` и `kavalex.remembrancer.plugin.api..`.
**Тест:** канарейка ArchUnit `pluginApiHasNoVendorTypes` + фикстурный плагин, который пытается импортировать `org.springframework.ai..` → `NoClassDefFoundError`.

### I-53. Вклады плагинов резолвятся в момент вызова

**Формулировка:** `ToolRegistry`, `CommandRegistry`, `UiExtensionRegistry` и `SpeechEngineRegistry` возвращают вклады по запросу, а не удерживают объекты плагина в постоянных ссылках ядра. Ключ адресации — `{pluginId, generation}`; при выключении плагина все его вклады исчезают из реестра без перезапуска.

**Источник:** `D-PLUGIN-RESTART-FOR-CODE`, `FR-PLG-06`.
**Уровень:** E2, E3.
**Реализация:** `PluginToolCallbackProvider.getToolCallbacks()` собирает свежий `MethodToolCallbackProvider` на каждый вызов.
**Тест:** `PluginToolCallbackProviderTest` — выключение между двумя запросами меняет набор инструментов.

### I-54. Замена кода плагина требует перезапуска

**Формулировка:** установка, обновление JAR и смена `ApiVersion` помечаются как «требуется перезапуск» и не применяются на работающем приложении. Класслоадер плагина не выгружается. Включение и выключение установленного плагина перезапуска не требуют.

**Источник:** `D-PLUGIN-RESTART-FOR-CODE`, `FR-PLG-05`.
**Уровень:** E2, E5.
**Реализация:** стейджинг `plugins/.pending/` + `plugins.pending_update`; применение — в `StartupInitializer.run()` перед активацией плагинов.
**Тест:** `PluginInstallServiceTest` — после установки `pending_update = 1` и статус «перезапуск»; до перезапуска реестр не меняется.

---

## 5. Инварианты безопасности

### I-28. Внешние инструменты — только из whitelist

**Формулировка:** `ExternalToolService` не запускает инструменты вне `remembrancer.external-tools.allowed`. Произвольные команды и интерпретаторы (`sh`, `bash`, `python`, `node`) в whitelist запрещены.

Код делится на **три категории доверия**, и правило у каждой своё:

1. **Ядро приложения** — полное доверие, ограничения whitelist и `FileAccessValidator` остаются в силе.
2. **Подписанный плагин с явно выданными разрешениями и согласием пользователя** — работает в процессе ядра, но в фильтрующем `PluginClassLoader` (I-52) и только в пределах объявленных `Permission`. Плагин **не снимает** защиту ядра и не отменяет whitelist внешних инструментов.
3. **Недоверенный код без подписи** — только в отдельном процессе по контракту result-marker фазы 15 (D-PLUGIN-SECURITY, `ARCHITECTURE §15`, `WORKFLOWS WF-16`). В процессе ядра не исполняется.

**Источник:** `FR-EXT-01`, `D-E9`, `NFR-S-03`, `D-PLUGIN-SECURITY`, `WORKFLOWS WF-16`.
**Уровень:** E2, E3, E5.

### I-29. Локальные пути — только через FileAccessValidator

**Формулировка:** любой локальный путь из `@Tool showImage` или result-marker проходит через `FileAccessValidator` (whitelist директорий, whitelist расширений, лимит 10 МБ).

**Источник:** `D-LOCAL-PATH-VALIDATOR`, `D-SSRF-SPRING-AI`.
**Уровень:** E2, E3.
**Тест:** путь вне whitelist (`/etc/passwd`) → отказ; файл > 10 МБ → отказ.

### I-30. URL — только через MediaFetcher

**Формулировка:** любой HTTP-fetch (Web Search, URL Fetch, URL из result-marker) проходит через `MediaFetcher` с `SsrfSafeDnsResolver`.

**Источник:** `D-SSRF-SPRING-AI`, `FR-SR-07`.
**Уровень:** E2, E3.
**Тест:** URL на localhost / 169.254.x.x → блокировка.

### I-31. Аудит внешних вызовов

**Формулировка:** каждый запуск внешнего инструмента оставляет запись в `workspace/logs/external/audit.jsonl`.

**Источник:** `FR-EXT-04`, `DATA_MODEL §6.3`.
**Уровень:** E2, E3.

### I-32. Душа меняется только с согласия

**Формулировка:** `soul.content` не изменяется автоматически. Изменение возможно только:
- через `/soul apply <id>` (`status = accepted`);
- через UI-редактор (`EditService`).

**Источник:** `D-E4`, `D-SOUL-EDIT-COMMAND`, `FR-SO-03`.
**Уровень:** E2, E3.

### I-33. Знания `self` не пересобираются автоматически

**Формулировка:** `KnowledgeInitializer` выполняет полную инициализацию только при первом запуске (если в `knowledge` нет записей с `category = 'self'`). При последующих запусках — только проверка существования.

**Источник:** `D-F5`, `FR-K-08`.
**Уровень:** E2, E3.

---

## 6. Инварианты документации

Проверяются скриптом `tools/doc-consistency.sh` (E4) и при code review (E5).

### I-34. Все D-* существуют

**Формулировка:** каждый идентификатор `D-XXX`, упомянутый в любом документе, существует в `DECISIONS.md`.

**Источник:** правило ссылок в `DECISIONS.md`.
**Уровень:** E4.

### I-35. Все Phase в диапазоне

**Формулировка:** каждая упомянутая «Phase N» существует в `ROADMAP.md`, `N ∈ [0, 20]`.

**Источник:** `D-PHASE-RESTRUCTURE`.
**Уровень:** E4.

### I-36. Все шаги в INDEX

**Формулировка:** каждый идентификатор вида `NN-MM`, упомянутый в документах, существует в `INDEX.md`. Общее число шагов совпадает с заявленным (108).

**Источник:** `D-H2`.
**Уровень:** E4.

### I-37. Все @Tool в ARCHITECTURE

**Формулировка:** каждое имя `@Tool`, упомянутое в `WORKFLOWS.md` и `REQUIREMENTS.md`, присутствует в `ARCHITECTURE.md §4` или `§6`.

**Уровень:** E4.

### I-38. Все команды в README

**Формулировка:** каждая `/command`, упомянутая в любом документе, присутствует в `README.md §Команды`.

**Уровень:** E4.

### I-39. Все поля в DATA_MODEL

**Формулировка:** каждая ссылка вида `table.field`, упомянутая в документах, разрешается в `DATA_MODEL.md`.

**Уровень:** E4.

### I-40. Нет запрещённых имён

**Формулировка:** в документах не встречаются запрещённые термины: `file_schema_version`, `db_schema_version` (как имя таблицы), `/soul edit`, `frontmatter`, `Laya`, `Jev`, `Mermaid`, `GraalJS`, `Batik`, `SsrfFilter`, `pandoc`.

**Источник:** `GLOSSARY §7`, `D-C3`, `D-SOUL-EDIT-COMMAND`.
**Уровень:** E4.

### I-41. Размерность эмбеддингов согласована в документах

**Формулировка:** значение `float[768]` в `DATA_MODEL §3.18` согласовано с реестром моделей (`ARCHITECTURE §18`) и `CONCEPT §Стек`. Упоминания облачных эмбеддингов отсутствуют.

**Источник:** `D-EMBEDDINGS-LOCAL-ONLY`.
**Уровень:** E4.

---

## 7. Инварианты именования

### I-42. Форматы идентификаторов

**Формулировка:** все ID соответствуют форматам из `GLOSSARY §6`:

| ID | Формат |
|---|---|
| `summary_id` | 8 hex |
| `session_id` | `session-` + 6 hex |
| `topic_id` | kebab-case, латиница |
| `operation_id` | `op-` + 6 hex |
| `event_id` | `ev-` + 8 hex |
| `artifact_id` | `ar-` + 8 hex |
| `knowledge_id` | `kn-` + 8 hex |
| `proposal_id` | `sp-` + 8 hex |
| `run_id` | `run-` + 8 hex |
| `brief_id` | `br-` + 8 hex |

**Источник:** `GLOSSARY §6`.
**Уровень:** E2, E3.

### I-43. Slug ≤ 50 символов, kebab-case

**Формулировка:** `knowledge.slug` — kebab-case, латиница, ≤ 50 символов; при коллизии — суффикс `-2`, `-3`.

**Источник:** `GLOSSARY §6`.
**Уровень:** E2.

---

## 8. Инварианты Decision-слоя

### I-44. Guardrails работают внутри цепочки `ChatClient`

**Формулировка:** input guardrails реализованы Spring AI-советниками (`RulesGuardAdvisor`, `LlmJudgeGuardAdvisor`)
и стоят **снаружи** `MessageChatMemoryAdvisor`. Отклонённый запрос не вызывает модель и не попадает в историю диалога.

**Источник:** `DECISIONS D-GUARDRAILS-IN-CHAIN`.
**Уровень:** E2, E3.

### I-45. Отклонённый запрос не сохраняется как ответ ассистента

**Формулировка:** при `GuardrailDeniedException` `ChatStreamCoordinator` показывает `guard.deny`, не персистит
реплику ассистента и не оставляет активной подписки. Синтетический ответ модели вместо исключения запрещён.

**Источник:** `DECISIONS D-GUARDRAILS-IN-CHAIN`.
**Уровень:** E2, E3.

### I-46. Низкая уверенность не удаляет ответ

**Формулировка:** при `ConfidenceService.isLowConfidence(вопрос, ответ) == true` показывается пометка
`confidence.low`, ответ сохраняется. Сбой судьи логируется и **не** теряет ответ.

**Источник:** `DECISIONS D-GUARDRAILS-IN-CHAIN`.
**Уровень:** E2, E3.

### I-47. Судья не проходит через собственные guardrails

**Формулировка:** клиенты судьи `judgeInputChatClient` и `judgeAnswerChatClient` создаются без advisors
и без памяти; вызов судьи не может рекурсивно попасть в `RulesGuardAdvisor`/`LlmJudgeGuardAdvisor`.
Клиентов два, потому что у задач разный объём входа (D-JUDGE-PER-TASK-CONTEXT).

**Источник:** `DECISIONS D-GUARDRAILS-IN-CHAIN`.
**Уровень:** E3.

---

## 9. Проверка в CI

Скрипт `tools/doc-consistency.sh` запускается:
- в pre-commit hook (локально);
- в CI на каждый push и PR.

**Что проверяет:**

| Инвариант | Метод |
|---|---|
| I-34 | grep `D-[A-Z0-9-]+` в документах → сверить с `DECISIONS.md` |
| I-35 | grep `Phase [0-9]+` → проверить диапазон |
| I-36 | grep `[0-9]{2}-[0-9]{2}` → сверить с `INDEX.md` |
| I-37 | grep `@Tool \w+` → сверить с `ARCHITECTURE.md` |
| I-38 | grep `/command` → сверить с `README.md` |
| I-39 | grep `\w+\.\w+` в контексте полей → сверить с `DATA_MODEL.md` |
| I-40 | grep запрещённых терминов |
| I-41 | grep `float\[\d+\]` → ожидаем `768` |

**Порядок исправления при провале:** PR не мёржится; правка вносится в owner-документ, downstream-документы обновляются ссылками (см. `DECISIONS §1`).

---

## 10. Порядок применения при изменении

При изменении любого owner-документа:

1. **Проверить затрагиваемые инварианты.** Если изменение ломает инвариант — либо обновить инвариант (с новым `D-*`), либо пересмотреть изменение.
2. **Найти все входящие ссылки** на изменённый раздел.
3. **Заменить пересказы на ссылки.**
4. **Прогнать `tools/doc-consistency.sh`.**
5. **Обновить `INDEX.md`,** если меняется число шагов.
6. **Прогнать интеграционные тесты,** соответствующие E2/E3-инвариантам затронутой области.

---

## 11. Связанные документы

- `CONCEPT.md` — общее видение, принципы.
- `DECISIONS.md` — нормативные решения (`D-*`), источники инвариантов.
- `GLOSSARY.md` — термины и именование.
- `DATA_MODEL.md` — схема SQLite, форматы.
- `REQUIREMENTS.md` — FR/NFR.
- `ARCHITECTURE.md` — слои, задачи, модели.
- `WORKFLOWS.md` — бизнес-процессы.
- `ROADMAP.md` — фазы.
- `INDEX.md` — шаги.
- `README.md` — команды, установка.

---

## Приложение A. Сводная таблица

| ID | Инвариант | Источник | Уровень |
|---|---|---|---|
| I-1 | `(ended_at IS NULL) ⇔ (end_reason IS NULL)` | D-SESSION-ACTIVE-NULLABLE | E1 |
| I-2 | `end_reason ∈ {...} ∪ {NULL}` | D-SESSION-ACTIVE-NULLABLE | E1 |
| I-3 | Single-row таблицы: `id = 1` | DATA_MODEL §3 | E1 |
| I-4 | `attempts ∈ [1, 4]` | D-E8 | E1 |
| I-5 | Все перечисления ограничены | DATA_MODEL §3 | E1 |
| I-6 | `revision ≥ 1` | D-L3-REVISION-HISTORY | E1 |
| I-7 | `end ≥ start`, `repeat_until ≥ start` | D-CALENDAR-VALIDATION | E1 |
| I-8 | `commit_hash` только для `self` | D-COMMIT-HASH-NULLABLE | E1, E2 |
| I-9 | Один `processing` с `active ∈ {0,1}` | D-CONCURRENCY | E1 |
| I-10 | PK непустые | DATA_MODEL §3 | E1 |
| I-11 | Ровно одна L3 на тему | D-E7 | E2, E3 |
| I-12 | `L3 ⇒ session_id IS NULL` | D-B5 | E1 |
| I-13 | `vec_embeddings` уникален по `(scope, entity_id)` | D-VEC-UNIQUE-LOGICAL-KEY | E2, E3 |
| I-14 | Размерность эмбеддингов = 768 | D-EMBEDDINGS-LOCAL-ONLY | E2, E3 |
| I-15 | `chat_memory` — только реплики | D-B1 | E2, E3 |
| I-16 | L1/L2 имеют эмбеддинг | FR-S-04 | E2, E3 |
| I-17 | Knowledge/artifact имеют эмбеддинг | FR-A-06, FR-K-16 | E2, E3 |
| I-18 | `summaries_fts` синхронизирован | DATA_MODEL §3.4 | E2, E3 |
| I-19 | Приоритет knowledge > summary > artifact | D-D5 | E2 |
| I-20 | FK-целостность | DATA_MODEL §3 | E1, E2 |
| I-21 | Рефлексия атомарна | D-NO-FALLBACK-REFLECTION | E2, E3 |
| I-22 | Диалог не в очереди | D-DIALOG-NO-QUEUE | E2, E3 |
| I-23 | UI-блокировка только на archive/summarize/persist | D-REFLECTION-NON-BLOCKING-UI | E2, E5 |
| I-24 | Pre-flight не пропускает критичное | FR-PF-02 | E2, E3 |
| I-25 | `attempts` с 1 | D-E8 | E2, E3 |
| I-26 | Backoff соблюдается | D-E8 | E2, E3 |
| I-27 | WF-8 идемпотентен | D-E11 | E2, E3 |
| I-28 | Whitelist; интерпретаторы запрещены; три категории доверия (ядро / подписанный плагин / недоверенный процесс) | FR-EXT-01, D-PLUGIN-SECURITY | E2, E3, E5 |
| I-29 | Локальные пути через FileAccessValidator | D-LOCAL-PATH-VALIDATOR | E2, E3 |
| I-30 | URL через MediaFetcher | D-SSRF-SPRING-AI | E2, E3 |
| I-31 | Аудит внешних вызовов | FR-EXT-04 | E2, E3 |
| I-32 | Душа меняется только с согласия | D-E4 | E2, E3 |
| I-33 | Знания `self` не пересобираются автоматически | D-F5 | E2, E3 |
| I-34 | Все `D-*` существуют | DECISIONS | E4 |
| I-35 | Все Phase ≤ 20 | D-PHASE-RESTRUCTURE | E4 |
| I-36 | Все шаги в INDEX | D-H2 | E4 |
| I-37 | Все `@Tool` в ARCHITECTURE | — | E4 |
| I-38 | Все команды в README | — | E4 |
| I-39 | Все `table.field` в DATA_MODEL | — | E4 |
| I-40 | Нет запрещённых имён | GLOSSARY §7 | E4 |
| I-41 | Размерность эмбеддингов согласована | D-EMBEDDINGS-LOCAL-ONLY | E4 |
| I-42 | Форматы ID | GLOSSARY §6 | E2, E3 |
| I-43 | Slug ≤ 50, kebab-case | GLOSSARY §6 | E2 |
| I-44 | Guardrails внутри цепочки `ChatClient` | D-GUARDRAILS-IN-CHAIN | E2, E3 |
| I-45 | Отклонённый запрос не сохраняется как ответ | D-GUARDRAILS-IN-CHAIN | E2, E3 |
| I-46 | Низкая уверенность не удаляет ответ | D-GUARDRAILS-IN-CHAIN | E2, E3 |
| I-47 | Судья вне собственных guardrails | D-GUARDRAILS-IN-CHAIN | E3 |
| I-48 | Пути в БД и манифесте относительные | D-PORTABLE-RELATIVE-PATHS | E2, E3 |
| I-49 | Снимок БД согласованный (`VACUUM INTO`) | D-PORTABLE-VACUUM-SNAPSHOT | E2, E3 |
| I-50 | Восстановление профиля двухфазное | D-PORTABLE-TWO-PHASE-RESTORE | E2, E3, E5 |
| I-51 | Движок речи не открывает аудиоустройства | D-PLUGIN-AUDIO-IN-CORE | E2, E3, E5 |
| I-52 | `plugin.api` без вендорных типов | D-PLUGIN-NO-VENDOR-IN-API | E2, E3, E4 |
| I-53 | Вклады плагинов резолвятся в момент вызова | D-PLUGIN-RESTART-FOR-CODE | E2, E3 |
| I-54 | Замена кода плагина требует перезапуска | D-PLUGIN-RESTART-FOR-CODE | E2, E5 |

**Итого:** 54 инварианта.
- E1 (schema): 12.
- E2 (application): 35.
- E3 (test): 30.
- E4 (script): 9.
- E5 (review): 5.

Один инвариант может относиться к нескольким уровням, поэтому сумма по уровням больше числа инвариантов.

---

## Приложение B. Связанные `D-*`

Все `D-*`, порождающие инварианты, перечислены в `DECISIONS.md`. Ниже — прямые ссылки на новые решения, введённые по итогам ревизии документации:

- `D-SESSION-ACTIVE-NULLABLE` → I-1, I-2.
- `D-L3-REVISION-HISTORY` → I-6, I-11, I-12.
- `D-EMBEDDINGS-LOCAL-ONLY` → I-14, I-41.
- `D-NLI-CRITICAL-IF-REFLECTION` → I-24.
- `D-RESOLUTIONS-UPDATE` → (WF-5, не инвариант).
- `D-EDIT-SERVICE-SUMMARY` → (WF-23, не инвариант).
- `D-SOUL-EDIT-COMMAND` → I-40.
- `D-LOCAL-PATH-VALIDATOR` → I-29.
- `D-DIALOG-NO-QUEUE` → I-22.
- `D-GUARDRAILS-IN-CHAIN` → I-44, I-45, I-46, I-47.
- `D-PORTABLE-RELATIVE-PATHS` → I-48.
- `D-PORTABLE-VACUUM-SNAPSHOT` → I-49.
- `D-PORTABLE-TWO-PHASE-RESTORE` → I-50.
- `D-COMMIT-HASH-NULLABLE` → I-8.
- `D-CHAT-MEMORY-SCHEMA-LOCK` → I-15 (через тест).
- `D-VEC-UNIQUE-LOGICAL-KEY` → I-13.
- `D-CALENDAR-VALIDATION` → I-7.
- `D-REFLECTION-NON-BLOCKING-UI` → I-23.
- `D-SPIKE-EXTERNAL-DEPS` → (Phase 0, не инвариант).
- `D-PLUGIN-SECURITY` → I-28.
- `D-PLUGIN-AUDIO-IN-CORE` → I-51.
- `D-PLUGIN-NO-VENDOR-IN-API` → I-52.
- `D-PLUGIN-RESTART-FOR-CODE` → I-53, I-54.