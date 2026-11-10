# WORKFLOWS.md — Remembrancer

## 1. Область применения

Документ описывает сквозные бизнес-процессы системы: последовательности шагов, точки принятия решений, обработка ошибок. Связывает `REQUIREMENTS.md` и `DATA_MODEL.md` в исполнимые сценарии.

**Правило ссылок.** `WORKFLOWS.md` — владелец пошаговых сценариев (WF-*). Каждая задача, схема, поле, команда и `@Tool` описаны в других документах:

| Что | Где искать |
|---|---|
| Задачи, сервисы, `@Tool`-наборы | `ARCHITECTURE.md §4–6` |
| Схемы SQLite, форматы архивов | `DATA_MODEL.md` |
| Требования и AC | `REQUIREMENTS.md` |
| Технические решения (D-*) | `DECISIONS.md` |
| Инварианты (I-*) | `INVARIANTS.md` |
| Термины | `GLOSSARY.md` |
| Принципы (Fail-fast, Lazy retrieval) | `CONCEPT.md` |
| Фазы и шаги | `ROADMAP.md`, `INDEX.md` |

Принципы, обязательные для всех workflow, здесь не дублируются. Ссылки на конкретные `D-*` и `I-*` даются только там, где правило неочевидно из контекста шага.

---

## 2. Карта workflow

| # | Workflow | Триггер | Результат |
|---|---|---|---|
| WF-1 | Обычный диалог | Открытие UI + сообщение | Ответ LLM, запись в `messages` |
| WF-2 | Завершение сессии | `/end`, таймаут, shutdown, crash | Архив, саммари, приветствие/бриф |
| WF-3 | Ночная рефлексия | Расписание, `/reflect` | Конфликты, L3, профиль, душа, знания |
| WF-4 | Утренний бриф | Открытие UI при наличии брифа | Разбор конфликтов и предложений |
| WF-5 | Разрешение противоречия | Клик в брифе | Обновление `saved`/удаление, `resolutions[]` |
| WF-6 | Greeting-router | Первое сообщение без темы | Тема или список |
| WF-7 | Управление саммари | Клик в дереве | Просмотр/удаление/перегенерация/правка |
| WF-8 | Ручной перезапуск | Сбой или желание | Повторная суммаризация |
| WF-9 | Поиск по памяти | `/search`, `@Tool searchMemory` | Ранжированный топ-K |
| WF-10 | Миграция схемы | Расхождение версии `schema_version` | Обновлённая SQLite |
| WF-11 | Очередь операций | Сбой, retry | Успех или `failed` |
| WF-12 | Pre-flight | Запуск приложения | Главное окно или диагностика |
| WF-13 | Календарь | Событие, напоминание | Сообщение в чате |
| WF-14 | Артефакт и promotion | Запрос пользователя | Запись в БД или знание |
| WF-15 | Душа | Рефлексия, `/soul apply`, UI-редактор | Обновлённая душа |
| WF-16 | Внешний инструмент | `@Tool runExternalAgent` | Результат в чате |
| WF-17 | Работа со знаниями | `/knowledge *`, UI-редактор | Запись в БД, обновление `review_after` |
| WF-18 | Retrieval | LLM вызывает `@Tool` | Содержимое в контекст |
| WF-19 | Голос | «🎤», «🔊» | Текст или аудио |
| WF-20 | Диаграммы и графики | `@Tool generateDiagram/Chart` | SVG/PNG в чате |
| WF-21 | Decision-слой | 10 точек | Типизированный ответ |
| WF-22 | Векторный индекс | Создание сущности, `/reindex` | Обновлённые `vec_embeddings` |
| WF-23 | Редактирование через UI | Кнопка «Редактировать», `/edit` | Транзакционное обновление сущности |

---

## 3. WF-1: Обычный диалог

### 3.1 Шаги

**1.** Pre-flight check (WF-12).

**2.** Открытие `MainWindow`. Загрузка агрегатов тем и сессий из SQLite. Дерево тем в левой панели.

**3.** Проверка `processing`:
- `active=1`, `pid` не существует → WF-8;
- `active=1`, `pid` существует, `step ∈ {archive, summarize, persist}` → `OverlayBlocker` («Идёт обработка…»), UI заблокирован (D-CONCURRENCY, D-REFLECTION-NON-BLOCKING-UI, I-23);
- `active=1`, `pid` существует, `step ∈ {reflect-*}` → UI **не блокируется**, статус в статус-баре (D-REFLECTION-NON-BLOCKING-UI);
- `active=0` → продолжить.

**4.** Проверка `pending_operations`: есть `pending`/`failed` → WF-11.

**5.** Проверка `pending_briefs`: есть необработанный бриф (`deferred=0`) → WF-4; иначе — приветствие.

**6.** Выбор темы (или без темы).

**7.** При первом сообщении без темы — WF-6.

**8.** Задача `dialog` формирует ответ:
- контекст сессии — из `chat_memory` (только реплики);
- системный промпт — из таблицы `soul` и сжатой версии `user_profile` (**обе seed-строки `id=1` созданы Flyway Phase 0**, см. WF-12);
- lazy-контекст — L3 темы, список названий саммари, оглавление знаний;
- input guardrails (`RulesGuardAdvisor` + `LlmJudgeGuardAdvisor`) выполняются **внутри цепочки `ChatClient` до вызова модели** (D-GUARDRAILS-IN-CHAIN);
- вызов LLM через `dialogChatClient`;
- LLM по необходимости вызывает `@Tool` (полный набор — `ARCHITECTURE §4`);
- стриминг через `Platform.runLater`.

**9.** Каждая реплика сразу (в одной транзакции через writer-pool):
- добавляется в `chat_memory` (только `user.content` / `assistant.content`);
- сохраняется в `messages`.

**10.** Диалог продолжается до WF-2 или таймаута.

### 3.2 Точки решений

- Тема не задана → WF-6.
- Есть незакрытая сессия → предложить завершить/продолжить.
- Есть `pending` → WF-11.
- Есть необработанный бриф → WF-4.
- Guardrail вернул `deny` → генерация прерывается, пользователь видит отказ.
- Confidence gating (`ConfidenceService`, LLM-судья) ниже порога → пометка «Низкая уверенность, проверьте» в UI (пост-обработка).

### 3.3 Обработка ошибок

| Ситуация | Действие |
|---|---|
| LLM недоступна при отправке | ERROR + сообщение; реплика пользователя сохранена в `messages`. **Ответ в очередь не ставится** (D-DIALOG-NO-QUEUE, I-22) |
| LLM вернула ошибку | ERROR + сообщение. Без отложенного повтора |
| Соединение разорвано | Сохранить частичный ответ, ERROR + уведомление |
| `@Tool` retrieval не сработал | ERROR + сообщение |
| Guardrail вернул `deny` | Генерация прерывается; пользователь видит отказ |
| Ошибка записи в `messages` | ERROR. Транзакция откатывается |

**Принципиально:** диалоговые реплики **не** ставятся в `pending_operations` ни при каких сбоях (D-DIALOG-NO-QUEUE, I-22).

---

## 4. WF-2: Завершение сессии

### 4.1 Триггеры

`/end`, таймаут (1 час), shutdown hook, явное завершение через UI, аварийное завершение (обрабатывается при следующем старте, §4.5).

### 4.2 Шаги

**1.** `processing`: `active=1`, `step=archive`. UI блокируется (`OverlayBlocker`, I-23).

**2.** `raw-persist`: читает `messages` по `session_id`.
- **реплик нет** (D-SESSION-WITHOUT-MESSAGES): сессия закрывается (`ended_at=now`, `end_reason`, `message_count=0`); архив не создаётся; `processing` очищается; UI разблокируется; переход к шагу 14.
- **иначе** → `messages.json` + `metadata.json` (см. `DATA_MODEL §4`) → `.zip.tmp` → атомарное переименование в `.zip`; `sessions` обновляется: `ended_at`, `end_reason`, `archive_path`, `message_count`.

**3.** `processing: step=analyze`.

**4.** `summarize` этап 1: LLM определяет затронутые темы с уверенностью.

**5.** Для каждой темы: выше порога → привязка; ниже → список на уточнение.

**6.** `processing: step=summarize`.

**7.** `summarize` этап 2: для каждой темы structured output → запись в `summaries` (`on_clarification`, `revision=1`) → обновление `summaries_fts` (триггеры, I-18) и `vec_embeddings` (`scope='summary'`, I-16, I-13) — **в одной транзакции**.

**8.** `processing: step=persist`.

**9.** Обновление агрегатов UI.

**10.** `processing: step=cleanup`.

**11.** Очистка `chat_memory` (`conversationId = session_id`).

**12.** Удаление записи из `processing`.

**13.** UI разблокируется.

**14.** Показ брифа (если есть) или приветствия: обновлённые темы, созданные темы, краткое содержание саммари, кнопки для тем на уточнении.

**Инвариант:** после завершения `(ended_at IS NULL) = (end_reason IS NULL)` → оба заполнены (I-1).

### 4.3 Обработка сбоев

**Сбой на шаге 2 (архивация):** `messages` остаются, `processing` остаётся, UI разблокируется, ERROR + сообщение. При следующем старте — WF-8.

**Сбой на шагах 4–7 (суммаризация):** архив сохранён; операция в `pending_operations` (тип `summarize`, I-4); UI разблокируется; ERROR + сообщение. При следующем старте — WF-11.

### 4.4 Точки решений

- Тема не определена → `topic_id = null`.
- LLM вернула ошибку → архив сохранён, операция в очередь (тип `summarize`).
- Приложение убито → при следующем старте WF-8.

### 4.5 Обработка crash при следующем старте

**1.** Pre-flight находит `sessions.ended_at IS NULL` (или `processing.active=1`, `pid` не существует).

**2.** Сессия закрывается с `end_reason=crash` (I-1, I-2).

**3.** Запускается WF-2 с шага 2, далее стандартно.

**4.** В `sessions` пишется `end_reason=crash`.

---

## 5. WF-3: Ночная рефлексия

### 5.1 Триггер

Расписание (02:00) или `/reflect`. Отдельно `/reflect user` — только этап reflect-user (D-G2).

### 5.2 Предусловия

- `processing` не активна.
- Доступны NLI, LLM.
- Git доступен (если проект в git-репозитории). Если проект не в git — не сбой (D-COMMIT-HASH-NULLABLE, I-8).
- Если `remembrancer.reflection.enabled=false` — рефлексия не запускается.

### 5.3 Шаги

**1.** `processing: step=reflect-L1`. **UI не блокируется** (D-REFLECTION-NON-BLOCKING-UI, I-23). Прогресс — в статус-баре.

**2.** **L1:** для каждой темы — пары `on_clarification`-саммари с близостью > порога → NLI → запись `contradicts` (I-21 в части атомарности).

**3.** `processing: step=reflect-L2`.

**4.** **L2 (cross-topic):** `saved`-саммари сгруппированы по тегам → эмбеддинг + NLI → `contradicts`. **L2 выделена в отдельную Phase 10** (D-F8) — реализуется после Phase 7; до этого шаг пропускается (см. `ROADMAP §13`, `INDEX Phase 10`).

**5.** `processing: step=reflect-L3`.

**6.** **L3:** для темы с ≥ 3 L1 и изменениями с прошлого прогона → LLM → `UPDATE summaries` (`level='L3'`). **При изменении содержимого:**
- `revision++`;
- `content_hash = sha256(content)`;
- запись `{topic_id, revision, updated_at, content_hash}` в `l3_history` внутри `reflection_runs` (D-L3-REVISION-HISTORY, D-L3-HISTORY-LOCATION, I-6, I-11).

**7.** Обновление статусов: без `contradicts` → `saved`; с `contradicts` → `on_clarification`.

**8.** `processing: step=reflect-user`.

**9.** **reflect-user:** сообщения пользователя за 7 дней → чанки по дням → LLM по каждому дню → merge → **UPDATE seed-строки** `user_profile` (`id=1`, создана Flyway Phase 0) в одной транзакции.

**10.** `processing: step=reflect-soul`.

**11.** **reflect-soul:** запись из `soul` + `user_profile` → LLM → INSERT в `soul_proposals` (`status=pending`). Правки души — **UPDATE seed-строки** `soul` (`id=1`, создана Flyway Phase 0).

**12.** `processing: step=reflect-knowledge`.

**13.** **reflect-knowledge:** для знаний с `review_after < now` → `pending_briefs.reviews[]`; для категории `self` — git-check `commit_hash` → `pending_briefs.self_stale[]`. Содержимое знаний не меняется. HTTP-проверка `sources` не выполняется.

**14.** INSERT в `reflection_runs` (`status=completed`, `failed_reason=NULL`, счётчики, `l3_history`, `resolutions='[]'` — заполняется позже в WF-5 через `UPDATE`, D-RESOLUTIONS-UPDATE).

**15.** INSERT в `pending_briefs` (`deferred=0`).

**16.** Удаление `processing`. UI остаётся разблокированным.

### 5.4 Обработка сбоев (fail-fast)

Любой из ресурсов недоступен → вся рефлексия падает. Без «продолжаем без L1/L2» и без частичных результатов (D-NO-FALLBACK-REFLECTION, I-21).

| Ресурс | `failed_reason` | Действие |
|---|---|---|
| NLI | «NLI недоступна» | Операция `reflect` в `pending_operations`, запись в `reflection_runs` со `status=failed`, бриф с `failed_reason` |
| LLM | «LLM недоступна» | То же |
| Git (проект в git) | «git недоступен» | То же |
| Git (проект не в git) | — | `self_stale[]` пустой, **не сбой** (D-COMMIT-HASH-NULLABLE) |
| Дольше N часов | — | Прервать, `status=partial`, бриф с пометкой |

Пользователь исправляет причину и запускает `/reflect` вручную.

### 5.5 Особенности

- **Рефлексия не блокирует UI** (D-REFLECTION-NON-BLOCKING-UI, I-23). `OverlayBlocker` не активируется; прогресс — в статус-баре.
- Рефлексия **не мешает** фоновым `pending_operations` (WF-11) и работе пользователя с UI.
- Запись в `summaries`/`knowledge`/`soul`/`user_profile` во время рефлексии сериализуется через writer-pool.
- Идемпотентна (I-27).
- Содержимое знаний не меняется.
- Guardrails (WF-21) выполняются внутри цепочки `ChatClient` и не влияют на рефлексию.
- Рефлексия **не запускается** при `remembrancer.reflection.enabled=false`.
- **L2 реализуется в отдельной Phase 10** (D-F8), не в Phase 7.

---

## 6. WF-4: Утренний бриф

### 6.1 Триггер

Открытие UI при наличии в `pending_briefs` записей с `deferred=0`.

### 6.2 Шаги

**1.** UI читает `pending_briefs` (`SELECT ... WHERE deferred=0 ORDER BY created_at`).

**2.** Из истории чата удаляется предыдущее приветствие.

**3.** В чат добавляется бриф (состав — `DATA_MODEL §3.12`):
- статистика;
- конфликты: «Принять новое» / «Оставить старое» / «Отложить» → WF-5;
- `soul_proposals[]`: «Принять» / «Отклонить» → WF-15;
- `reviews[]`: «Проверить» / «Отложить на N» / «Пропустить» → WF-17;
- `self_stale[]`: «Обновить сейчас» → WF-17;
- `failed_reason`, если рефлексия падала.

**4.** После обработки всех пунктов запись удаляется из `pending_briefs` (или помечается `deferred=1`).

### 6.3 Точки решений

- Отложить → `deferred=1`, `deferred_at=now`; доступ через `/brief` (D-E5).
- Новая рефлексия при отложенном брифе → старый сохраняется, новый добавляется в таблицу.
- `self_stale[]` повторяется в каждом брифе, пока не обновлено (NFR-R-07).

---

## 7. WF-5: Разрешение противоречия

**Триггер:** клик в брифе или в UI саммари.

**Сценарий А. «Принять новое»:** новое → `saved`; старое удаляется (`summaries`, `summaries_fts`, `vec_embeddings`); ссылки обновляются; добавление решения в `reflection_runs.resolutions` (`action=accept_new`).

**Сценарий Б. «Оставить старое»:** старое остаётся `saved`; новое удаляется; `resolutions[]: keep_old`.

**Сценарий В. «Отложить»:** оба `on_clarification`; `contradicts` сохраняется; `resolutions[]: deferred`.

**Правило обновления `resolutions`** (D-RESOLUTIONS-UPDATE): `reflection_runs.resolutions` создаётся в WF-3 как `[]`; WF-5 добавляет решение через `ReflectionRunRepository.addResolution(run_id, resolution)` — то есть `UPDATE reflection_runs SET resolutions = ...`.

**Обновления:** агрегаты UI; запись в `reflection_runs.resolutions`; при отсутствии конфликтов — запись удаляется из `pending_briefs`.

---

## 8. WF-6: Greeting-router

**Триггер:** первое сообщение без заданной темы.

**Шаги:**

**1.** Список тем из таблицы `topics` (`topic_id`, `display_name`, `description`).

**2.** Показ списка активных тем: кнопки + «Создать новую» + «Без темы».

**3.** Авто-выбор темы по эмбеддингам (`nomic-embed-text`, cosine) — **Phase 4** (D-GLINER-RETIRED). До этой фазы тема выбирается только вручную.

**4.** Решение: выбор пользователя → привязка темы к сессии.

**6.** Выбор темы → заголовок чата обновлён.

**7.** «Без темы» → `topic_id = NULL`.

**8.** «Создать новую» → INSERT в `topics` (`topic_id` — kebab-case, `display_name`, `description`, `created`, `status='active'`). **Таблица `topics` создана Flyway Phase 0**; `TopicRepository` подключается к ней в Phase 3 (`03-04`).

**Особенности:** пороги конфигурируемы; список тем по умолчанию — в `application.yml`.

---

## 9. WF-7: Просмотр и управление саммари

**Триггер:** клик на тему или саммари.

**Сценарий А. Одинарный клик:** чтение из `summaries` → отображение в чате; кнопки «Удалить», «Перегенерировать», «Перепривязать», «В редактор». **Кнопка «В редактор» появляется в Phase 5 (`05-09`, FR-M-04) — в Phase 4 её нет.**

**Сценарий Б. «В редактор»:** открывается `MarkdownEditorDialog` (RichTextFX + commonmark + WebView) с текущим содержимым саммари. Сохранение — через `EditService` (D-EDIT-SERVICE-SUMMARY):
- для L1/L2: `UPDATE summaries.content` без смены статуса и `revision`;
- для L3: `UPDATE summaries.content`, `revision++`, обновление `content_hash`, запись в `l3_history` (D-L3-REVISION-HISTORY);
- пересчёт эмбеддинга — в той же транзакции.

**Сценарий В. Удалить:** подтверждение; удаление из `summaries`, `summaries_fts` (триггеры, I-18), `vec_embeddings` (I-16); ссылки в `contradicts`/`supersedes` убираются. Архив не трогается.

**Сценарий Г. Перегенерировать:** чтение архива → повторная суммаризация; старое помечается `superseded_by` (по умолчанию) или удаляется (по выбору).

**Сценарий Д. Перепривязать:** выбор темы → UPDATE `topic_id` → агрегаты.

**Обработка ошибок:** ошибки чтения/записи → ERROR + сообщение, изменения откатываются (транзакция).

---

## 10. WF-8: Ручной перезапуск обработки

**Триггер:** сбой автообработки или желание пользователя.

**Шаги:**

**1.** Выбор архива в UI.

**2.** UI показывает существующие саммари + кнопки «Суммаризировать заново» / «Добавить саммари».

**3.** «Заново» → WF-2 с шага 4 (без архивации).

**4.** «Добавить» → новые саммари рядом со старыми.

**5.** Обновление агрегатов.

**Идемпотентность** (D-E11, I-27): проверка по `session_id` — архив есть → пропустить архивацию; саммари по теме есть → пропустить суммаризацию.

---

## 11. WF-9: Поиск по памяти

**Триггер:** `/search`, `@Tool searchMemory` / `searchTopicMemory`.

**Шаги:**

**1.** Область: тема → её саммари/артефакты/знания; глобальные знания — всегда; без темы → всё.

**2.** Поиск:
- саммари — RRF по двум каналам (FTS5 BM25 + cosine по `vec_embeddings` `scope='summary'`);
- знания/артефакты — cosine по `vec_embeddings` (`scope='knowledge'`/`'artifact'`), но cosine
  задаёт только порядок **внутри** вида; в итоговый `score` идёт тот же RRF-вклад
  `1 / (k + rank + 1)`, поэтому шкалы всех видов сопоставимы и приоритет I-19 работает.

**3.** Сортировка: по `score` (fused RRF-ранг, не сырое cosine-расстояние), при равенстве —
knowledge > summary > artifact (I-19), внутри — `created DESC`.

**4.** Топ-K: 📚 знания, 📝 саммари, 📄 артефакты; для знаний — `sources`.

**5.** В `dialog` — подстановка в контекст LLM.

**Особенности:** RRF — CPU-операция, LLM не участвует. Цель — < 150 мс при 5000 саммари (NFR-PF-04).

> **Объём Phase 4 (`04-05`).** Реализован канал `summary` (FTS5 + cosine) и приоритет I-19;
> каналы `knowledge`/`artifact` подключаются в Phase 5 — до этого `/search` возвращает только
> саммари (📝), а `@Tool searchTopicMemory` фильтрует по `topic_id` саммари.

---

## 12. WF-10: Миграция схемы

**Триггер:** расхождение версии в таблице `schema_version` с ожидаемой Flyway-версией. **Имя `db_schema_version` как таблицы/поля не используется** (унификация с `FR-V-01`, `DATA_MODEL §10`).

**Шаги:**

**1.** Диалог «Мигрировать?».

**2.** Бэкап `workspace/remembrancer.db` в `workspace-backup-<timestamp>/`.

**3.** Flyway-миграции из `src/main/resources/db/migration/` (D-ALL-IN-SQLITE).

**4.** Обновление `schema_version`.

**5.** При сбое — откат из бэкапа + ERROR.

**Особенности:** файловые миграции не выполняются (`file_schema_version` не существует).

**Миграция `chat_memory`** (D-CHAT-MEMORY-SCHEMA-LOCK): при обновлении версии Spring AI — обязательная проверка схемы `chat_memory` до мёржа; интеграционный тест входит в сборку.

**Миграция `vec_embeddings`** (D-VEC0-ALTER-DESTRUCTIVE, I-14): `vec0` не поддерживает `ALTER`. Изменение схемы (размерность, метрика, набор metadata columns) — только через:
1. `DROP TABLE vec_embeddings`;
2. `CREATE VIRTUAL TABLE vec_embeddings ...` с новой схемой;
3. Пакетный re-embed всех сущностей через `nomic-embed-text`.

Выполняется **только при явной смене модели эмбеддингов** в конфигурации (поскольку модель всегда локальная и фиксированная — `nomic-embed-text`, 768).

---

## 13. WF-11: Очередь отложенных операций

### 13.1 Триггеры

Сбой операции, `/retry`, auto-retry (`@Scheduled`), событие «ресурс доступен».

**Типы операций** (`DATA_MODEL §3.14`): `summarize`, `reflect`, `l3`, `restore`, `reminder`, `regenerate`. **Тип `dialog` не используется** (D-DIALOG-NO-QUEUE, I-22).

### 13.2 Добавление операции

**1.** Операция провалилась по временной причине (не `dialog`).

**2.** INSERT в `pending_operations` (payload по типу — `DATA_MODEL §3.14`): `attempts=1`, `next_retry=now+1min`, `status=pending`.

**3.** Уведомление: статус-бар + сообщение в чате.

### 13.3 Auto-retry

**1.** Scheduler раз в минуту читает `pending_operations`.

**2.** `next_retry <= now` и `status=pending` → `running` → выполнить через writer-pool:
- успех → удалить, показать результат;
- провал → `attempts++`, `last_error`, `next_retry` по backoff.

**3.** Backoff: 1 мин → 5 → 15 → 1 час (D-E8, I-26).

**4.** После 4 попыток → `failed`, `next_retry=NULL`, уведомление (I-4).

### 13.4 Retry по событию

`ResourceMonitor` раз в 30 сек пингует LLM. При «недоступна → доступна» — `ResourceAvailableEvent` → затронутые операции получают `next_retry = now`.

### 13.5 Ручной retry

`/retry <id>` или «Повторить» → немедленный запуск (через writer-pool).

### 13.6 При старте

Pre-flight читает `pending_operations`; есть `pending`/`failed` → уведомление; «Повторить все» → `next_retry = now`.

### 13.7 Reminder

`ReminderJob` создаёт операцию `reminder`. `OperationExecutor`: событие в прошлом → `cancelled`; иначе → `ReminderEvent` в UI, операция удаляется.

**Особенности:** retry-операции **не блокируют UI**, но сериализуют запись через writer-pool (D-CONCURRENCY).

---

## 14. WF-12: Pre-flight check

**Триггер:** запуск приложения.

**Шаги:**

**1.** Splash screen с прогрессом.

**2.** Проверки по категориям:

**Критичные** (блокируют запуск, I-24):
- workspace, SQLite, `sqlite-vec` extension;
- LLM, модели;
- **NLI — при `remembrancer.reflection.enabled=true` (default)** (D-NLI-CRITICAL-IF-REFLECTION, замена D-NLI-NOT-CRITICAL).

**Условные:** внешние CLI — если `whitelist ≠ ∅`.

**WARN** (не блокируют): RAM, диск.

**Восстановительные:**
- `processing` (висящая запись) → WF-8;
- `pending_operations` → WF-11;
- версия в `schema_version` → WF-10;
- crash-сессии → WF-2 §4.5.

**Инициализация:**
- **seed-строки `soul` (`id=1`) и `user_profile` (`id=1`) уже созданы Flyway-миграцией Phase 0** (D-ALL-IN-SQLITE, D-FLYWAY-CHAT-MEMORY). Pre-flight **не создаёт их штатно** — только **проверяет наличие** и восстанавливает дефолт, если строка удалена внешним вмешательством (fallback D-F6).
- структура таблиц `knowledge` (через `KnowledgeInitializer` при первом запуске, D-F5, I-33).

**3.** Точки решений:
- все критичные ✓ → главное окно;
- любая критичная ✗ → `DiagnosticScreen`, блокировка;
- WARN → главное окно + предупреждения в статус-баре.

**4.** `DiagnosticScreen`: список проверок, инструкции, «Повторить», «Выход».

**5.** Фоновая проверка LLM (`ResourceMonitor` раз в 30 сек) — при падении ERROR + статус-бар.

---

## 15. WF-13: Календарь и напоминания

**Триггеры:** создание события, срабатывание напоминания.

**Создание:** LLM → `@Tool createEvent` → валидация (`end ≥ start`, `repeat_until ≥ start`, D-CALENDAR-VALIDATION, I-7) → INSERT в `calendar_events` (`reminder_minutes`, дефолт 15) → подтверждение в чате.

**Таблица `calendar_events` создана Flyway Phase 0**; `CalendarRepository` подключается к ней в Phase 9 (`09-01`).

**Валидация** (I-7): при нарушении `end ≥ start` или `repeat_until ≥ start` → ERROR в UI, запись не создаётся.

**Напоминание:**

**1.** Scheduler раз в минуту читает `calendar_events`.

**2.** Для каждого события: `reminder_time = start - reminder_minutes`; если `reminder_time ≤ now < reminder_time + 1 min` и `last_reminder_at < reminder_time` — сработало.

**3.** Создание операции `reminder` (WF-11).

**4.** UI открыт → немедленно; иначе → очередь (WF-11).

**5.** UPDATE `last_reminder_at`; сообщение в чате.

**Догоняющие** (D-E6/E14): при старте пересчитываются будущие `reminder_time`; пропущенные за 24 часа — одним сообщением.

**Особенности:** `repeat_until`; опционально `.ics`; связь с темой через `topic_id`.

---

## 16. WF-14: Артефакт и promotion

**Триггер:** «сохрани как заметку» и др.

**Создание:**

**1.** `@Tool saveArtifact` (title, content, type, topic_id).

**2.** `ArtifactRepository`: `ar-<hex>`, INSERT в `artifacts`. **Таблица `artifacts` создана Flyway Phase 0**; `ArtifactRepository` подключается к ней в Phase 5 (`05-01`).

**3.** Индексация в `vec_embeddings` (`scope='artifact'`) в той же транзакции (I-13, I-17).

**4.** Подтверждение в чате.

**Promotion:**

**1.** `/knowledge from` или `@Tool promoteToKnowledge`.

**2.** INSERT в `knowledge`: `source=artifact:<id>`, URL из артефакта → `sources`, `needs_review=1`.

**3.** Открытие в UI-редакторе (`MarkdownEditorDialog`) для проверки/правки (D-UI-EDITOR).

**Редактирование артефакта:** кнопка «Редактировать» → `MarkdownEditorDialog` → `EditService` (WF-23).

**Особенности:** артефакт не участвует в рефлексии, влияет только на поиск.

---

## 17. WF-15: Применение предложений души

**Триггер:** `reflect-soul` (WF-3), клик в брифе, `/soul *`, UI-редактор.

**Формирование (в WF-3):** `soul` + `user_profile` → LLM → INSERT в `soul_proposals` (`status=pending`).

**Применение:** `/soul apply <id>` → `SoulService` UPDATE `soul.content`, `version++`, `updated=now` → UPDATE `soul_proposals.status=accepted`, `applied_at=now` → подтверждение.

**Отклонение:** `/soul reject <id>` → UPDATE `status=rejected`.

**Ручное редактирование** (D-SOUL-EDIT-COMMAND, I-32): UI-редактор (`MarkdownEditorDialog`) → `EditService` → UPDATE `soul`. `version++`, `updated=now`. `MarkdownEditorDialog` открывается через **`/edit soul`** или кнопку в `SoulView`. **Команда `/soul edit` не вводится.**

**Seed-строка `soul` (`id=1`) создана Flyway Phase 0** (D-ALL-IN-SQLITE, D-FLYWAY-CHAT-MEMORY) — поэтому UPDATE выполняется без явного INSERT. При внешнем удалении строки — pre-flight восстанавливает дефолт (fallback D-F6, WF-12).

**Особенности:**
- Душа не дрейфует (D-E4, I-32).
- История версий не хранится — только `version` и `updated` (D-E4).

---

## 18. WF-16: Запуск внешнего инструмента

**Триггер:** «запусти X с задачей Y», `/run`.

**Шаги:**

**1.** `@Tool runExternalAgent(name, task, cwd?, timeout?)`.

**2.** `ExternalToolService`: whitelist (I-28), проверка файла и прав, без shell-инъекций.

**3.** `ProcessBuilder`: cwd (дефолт `workspace/`), env whitelist (`PATH`, `HOME`, `LANG`), stdout/stderr → `logs/external/`, лимит 1 МБ с усечением.

**4.** Таймаут → `destroyForcibly()` + `TIMEOUT` в лог.

**5.** Парсинг result-marker `<result path="..." type="..."/>`. **Проверка path:**
- **URL** → `MediaFetcher` (Spring AI, D-SSRF-SPRING-AI, I-30);
- **локальный файл** → `FileAccessValidator` (whitelist директорий и расширений, лимит 10 МБ, D-LOCAL-PATH-VALIDATOR, I-29).

stdout очищается от result-marker тегов.

**6.** Аудит в `logs/external/audit.jsonl` (I-31).

**7.** Результат → в LLM → ответ в чате.

**Точки решений:**

- Не в whitelist → ERROR.
- Файл не найден → ERROR.
- Таймаут → kill + ERROR.
- Ненулевой exit code → результат возвращается.
- Path вне whitelist (локальный) → ERROR (I-29).
- URL не проходит SSRF-проверку → ERROR (I-30).

**Безопасность:** без shell-инъекций; проверка пути; таймаут; логирование; запрет интерпретаторов (`sh`, `bash`, `python`, `node`, NFR-S-03); `FileAccessValidator` для локальных путей; `MediaFetcher` для URL.

**Особенности:** headless; команды `/tools`, `/run`, `/logs`.

---

## 19. WF-17: Работа со знаниями

**Триггеры:** `/knowledge add|from|refresh|postpone|verify|open|stale|self|tools`, UI-редактор, первичная инициализация.

**Создание (`/knowledge add`):** `KnowledgeRepository` создаёт `kn-<hex>`, slug, при коллизии — суффикс; INSERT в `knowledge` (`review_after = now + 3 месяца`, **без `verified_at`**, D-NO-VERIFIED-AT) → открытие в `MarkdownEditorDialog` → сохранение через `EditService` (WF-23). **Таблица `knowledge` создана Flyway Phase 0**; `KnowledgeRepository` подключается к ней в Phase 5 (`05-03`).

**Первичная инициализация (D-F5, I-33):** только первый запуск. `KnowledgeInitializer` INSERT записей в `knowledge`: категория `self` из шаблонов; `commit_hash = git rev-parse HEAD` (или NULL вне git, D-COMMIT-HASH-NULLABLE, I-8); заготовки для whitelisted tools; категории `tool`, `repo`, `general`. При последующих запусках — только проверка существования.

**Promotion:** см. WF-14.

**Refresh:**

- `/knowledge refresh <id>` — `UrlFetchService` fetch `sources`; режимы (D-HTTP-KNOWLEDGE-FAILURE-MODES): **200** → diff + выбор пользователя; **404** → `needs_review=1`; **5xx/сеть** → ERROR в лог, `needs_review` не ставить, `review_after` не обновлять. При успехе: `updated=now`, `review_after=now+3мес`.
- `/knowledge refresh self` — пересборка категории `self` из шаблонов; обновление `commit_hash` (если в git; иначе NULL).
- `/knowledge refresh all` — пакетно для знаний с `sources`.

**Verify/Postpone:**

- `/knowledge verify <id>` → `review_after = now + 3 месяца`, `needs_review=0`.
- `/knowledge postpone <id> <duration>` → `review_after = now + duration` (`1y|6m|3m|1m|1w`).

**Редактирование:** кнопка «Редактировать» → `MarkdownEditorDialog` → `EditService` → UPDATE `knowledge` + пересчёт эмбеддинга (I-17). `review_after` не меняется.

**Особенности:**
- Знания не участвуют в L1/L2/L3.
- Нет статусов `saved`/`on_clarification`.
- `review_after=NULL` → никогда.
- `commit_hash` может быть NULL вне git (D-COMMIT-HASH-NULLABLE).

---

## 20. WF-18: Retrieval по запросу LLM

**Триггер:** LLM в `dialog` решает, что нужно содержимое.

**Шаги:**

**1.** `@Tool` (список — `ARCHITECTURE §6.1`).

**2.** `RetrievalService` делегирует в репозитории.

**3.** Результат возвращается в LLM.

**Регистрация `@Tool` по фазам** (D-D4, D-D1):

| `@Tool` | Фаза | Шаг |
|---|---|---|
| `listSummaries`, `readSummary` | Phase 2 | `02-06` |
| `searchMemory`, `searchTopicMemory` | Phase 4 | `04-05` |
| `listArtifacts`, `readArtifact` | Phase 5 | `05-01` |
| `listKnowledge`, `readKnowledge` | Phase 5 | `05-05` |
| **`getProfile`** | **Phase 5** | **`05-05`** (D-D1; читает seed-строку `user_profile` (`id=1`), созданную Flyway Phase 0) |
| **`getL3`** | **Phase 8** | **`08-04`** (после появления L3 в `08-02`) |

**Ограничения:** содержимое одной сущности — 20 000 символов; `searchMemory`/`searchTopicMemory` — топ-20; `listSummaries` — все саммари темы.

**Обработка ошибок:** не найдено → сообщение в LLM; ошибка чтения → ERROR + сообщение в чате.

---

## 21. WF-19: Голос

**Триггер:** удержание «🎤» или клик «🔊».

**STT:**

**1.** Запись через `javax.sound.sampled`.

**2.** Отпускание → стоп.

**3.** `SttService` (Whisper JNI, `ggml-base`).

**4.** Текст в поле ввода; пользователь может отредактировать.

**TTS:**

**1.** Клик «🔊».

**2.** `TtsService` (Voices, ONNX).

**3.** Воспроизведение.

**Особенности:**
- Индикаторы: **«Слушаю…» → «Распознаю…» → «Думаю…» → «Говорю…»** (D-VOICE-INDICATORS-ORDER).
- Настройки голоса, языка, скорости.
- LLM не участвует.
- Ошибка → ERROR + сообщение.
- Windows — предупреждение про AVX2.
- **Smoke-тест Whisper в упакованном jpackage-образе — Phase 13 (`13-05`)** (D-WHISPER-JPACKAGE); сам WF-19 описывает работу в dev-режиме.

---

## 22. WF-20: Диаграммы и графики

**Триггер:** явный запрос или `@Tool generateDiagram/Chart`.

**Шаги:**

**1.** `@Tool generateDiagram(code)` → `DiagramService`: PlantUML (Java) → SVG headless с ELK layout (D-PLANTUML-ELK).

**2.** `@Tool generateChart(spec)` → `ChartService`: JFreeChart → SVG (через JFreeSVG) / PNG.

**3.** Файлы в `workspace/generated/diagrams/` или `charts/`.

**4.** `ImageMessage` показывает в чате.

**Failure modes:**

- **Инфраструктурный сбой** (движок не загрузился) → ERROR в UI.
- **Per-diagram сбой** (невалидный код от LLM) → показать код как код-блок с пометкой.

**Особенности:** без Docker; без GraalJS; Graphviz не требуется (D-PLANTUML-ELK, D-MERMAID-REPLACED-ADDENDUM).

---

## 23. WF-21: Decision-слой

**Триггер:** одна из 10 точек интеграции.

**Распределение** (D-DECISION-SCOPE):

| Точка | Механизм |
|---|---|
| greeting-router | Список активных тем → WF-6 (авто-выбор по эмбеддингам — Phase 4) |
| gate tool calls | Spring AI `ToolCallingAdvisor` + `ToolExecutionEligibilityChecker` |
| model router | Основная LLM (`@Tool selectModel`) |
| tool selection | Spring AI `ToolSearchToolCallingAdvisor` |
| judge | Основная LLM |
| queue prioritization | Правила |
| reflection check | Правила |
| RAG post-processor | Основная LLM + RRF/cosine |
| input guardrails | `RulesGuardAdvisor` + `LlmJudgeGuardAdvisor` (Spring AI advisors, D-GUARDRAILS-IN-CHAIN) |
| confidence gating | LLM-судья (`ConfidenceService`, пост-обработка) |

**Шаги (input guardrails, D-GUARDRAILS-IN-CHAIN):**

**1.** Адвокаты сидят внутри цепочки `ChatClient` и срабатывают **до** вызова модели.

**2.** `RulesGuardAdvisor` (порядок `HIGHEST_PRECEDENCE + 100`) — детерминированные правила: пустой ввод, превышение `remembrancer.guardrails.max-length`, стоп-фразы `remembrancer.guardrails.denylist`.

**3.** `LlmJudgeGuardAdvisor` (`HIGHEST_PRECEDENCE + 150`) — LLM-судья на `judgeInputChatClient`; отключается через `remembrancer.judge.input-guard-enabled=false`.

**4.** Оба снаружи `MessageChatMemoryAdvisor` (`HIGHEST_PRECEDENCE + 200`): отклонённая реплика не попадает в историю диалога.

**5.** Отказ — `GuardrailDeniedException` без вызова `chain.next*()`: модель не вызывается, ответ не сохраняется, в UI показывается `guard.deny`.

**Confidence gating** — пост-обработка: если оценка судьи ниже `remembrancer.confidence.threshold`, в UI добавляется пометка «Низкая уверенность, проверьте». Ответ не удаляется; сбой судьи только логируется.

**Особенности:** fallback отсутствует (D-FAIL-FAST); сбой LLM-судьи — ERROR (FR-PF-01, I-24).

---

## 24. WF-22: Векторный индекс

**Триггеры:** создание/изменение саммари, знания, артефакта; `/reindex`; миграция `vec0`.

**Шаги:**

**1.** Эмбеддинг через `nomic-embed-text` (всегда локальная, D-EMBEDDINGS-LOCAL-ONLY, I-14).

**2.** **`upsert` в `vec_embeddings`** (D-VEC-UNIQUE-LOGICAL-KEY, I-13): в одной транзакции с основной записью (для knowledge/artifact — через `EditService`):
```sql
DELETE FROM vec_embeddings WHERE scope = ? AND entity_id = ?;
INSERT INTO vec_embeddings (vector, scope, entity_id, model, updated_at) VALUES (...);
```
- `scope`: `summary` | `knowledge` | `artifact`;
- `entity_id`: `summary_id` / `knowledge_id` / `artifact_id`;
- `model`: `nomic-embed-text`.

**`/reindex`:**

**1.** Агрегаты UI.

**2.** FTS5 (`summaries_fts`).

**3.** Оглавление знаний (in-memory/кэш для retrieval).

**4.** `vec_embeddings` для всех сущностей.

**Миграция `vec0`** (D-VEC0-ALTER-DESTRUCTIVE):

**1.** `DROP TABLE vec_embeddings`.

**2.** `CREATE VIRTUAL TABLE vec_embeddings ...` с новой схемой.

**3.** Пакетный re-embed всех сущностей.

**Обработка ошибок:** запись/чтение `vec_embeddings` → ERROR + сообщение.

---

## 25. WF-23: Редактирование через UI

**Триггер:** кнопка «Редактировать» для души, профиля, знания, артефакта или **саммари (включая L3)**; команда `/edit <entity> <id>`; NL-аналог («отредактируй душу»).

**Шаги:**

**1.** UI открывает `MarkdownEditorDialog` с текущим содержимым сущности.

**2.** Пользователь редактирует Markdown. Live-превью обновляется через commonmark + WebView.

**3.** Нажатие «Сохранить» → вызов `EditService.save(entityType, entityId, newContent)`.

**4.** `EditService` выполняет в одной транзакции через writer-pool:
- UPDATE соответствующей таблицы (`soul`, `user_profile`, `knowledge`, `artifacts`, `summaries`);
- для `knowledge` и `artifacts` — пересчёт эмбеддинга и `upsert` в `vec_embeddings` (I-13, I-17);
- для `soul` — `version++`, `updated=now` (I-32);
- для `knowledge` — `updated=now`, **без изменения `review_after`**;
- для L1/L2-саммари — `UPDATE content` без смены статуса и `revision`;
- **для L3-саммари** — `revision++`, обновление `content_hash`, запись в `l3_history` (D-EDIT-SERVICE-SUMMARY, D-L3-REVISION-HISTORY, I-6).

**5.** UI обновляет отображение; подтверждение в чате.

**Точки решений:**

- Отмена → закрытие диалога без сохранения.
- Ошибка транзакции → ERROR, изменения откатываются.
- Валидация: для души — обязательные секции; для знаний — `display_name`, `category`.

**Особенности:**
- **Seed-строки `soul` и `user_profile` (`id=1`) созданы Flyway Phase 0** (D-ALL-IN-SQLITE) — поэтому `EditService` может править их с Phase 5 без предварительного INSERT. При внешнем удалении строки — pre-flight восстанавливает дефолт (fallback D-F6, WF-12).
- **L3-ветка `EditService`** реализуется в Phase 5 (`05-09`), но end-to-end **тестируется в Phase 8 (`08-04`)** после появления L3 (`08-02`) — до этого L3-саммари не существует.
- Редактор **доступен во время рефлексии**; недоступен только при `processing.step ∈ {archive, summarize, persist}` (D-REFLECTION-NON-BLOCKING-UI, I-23).
- Экспорт/импорт markdown (`/export soul`, `/export knowledge <id>`, `/export l3 <topic>`, `/import ...`) — опциональные команды, использующие тот же `EditService`.

---

## 26. Связанные документы

- `CONCEPT.md` — общее видение, принципы.
- `INVARIANTS.md` — инварианты проекта (I-*).
- `DECISIONS.md` — принятые решения (D-*).
- `REQUIREMENTS.md` — требования (FR/NFR, AC).
- `DATA_MODEL.md` — схема SQLite.
- `ARCHITECTURE.md` — слои, задачи, модели, `@Tool`-наборы.
- `ROADMAP.md` — порядок реализации (Phase 0–20).
- `INDEX.md` — сводная таблица шагов.
- `GLOSSARY.md` — термины.