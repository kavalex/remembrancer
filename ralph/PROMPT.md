# Ralph Loop: PROMPT.md

## Инструкция для агента

Ты работаешь в цикле Ralph loop над проектом **Remembrancer**.

Документация проекта — в `docs/`:
- `docs/CONCEPT.md` — общее видение и принципы
- `docs/REQUIREMENTS.md` — FR/NFR, AC
- `docs/ARCHITECTURE.md` — слои, задачи, сервисы, `@Tool`-наборы, реестр моделей
- `docs/DATA_MODEL.md` — схемы SQLite, форматы
- `docs/WORKFLOWS.md` — бизнес-процессы (WF-*)
- `docs/ROADMAP.md` — фазы (Phase 0–20)
- `docs/INDEX.md` — **сводная таблица шагов (108)**
- `docs/GLOSSARY.md` — термины
- `docs/DECISIONS.md` — реестр решений (D-*)
- `docs/INVARIANTS.md` — инварианты (I-*)
- `docs/README.md` — установка, команды

Файлы шагов — в `phases/phase-NN/step-MM-<slug>.md` (NN — фаза 00–20; MM — шаг внутри фазы 01–…).

Текущий шаг — в `ralph/STATE.md`. Читается в начале **каждой** итерации.

**Число шагов берётся динамически из `docs/INDEX.md` — не хардкодится.**

## Режимы работы

- **Один шаг** — задача сформулирована как «выполни шаг X». После выполнения цикл останавливается.
- **Автоматический** — задача сформулирована как «выполняй шаги последовательно». Агент сам переходит от шага к шагу внутри текущей фазы, пока не завершит фазу или не заблокируется.

По умолчанию — **автоматический**.

**Один запуск Ralph loop = одна фаза.** После завершения фазы цикл останавливается на `<promise>PHASE_DONE</promise>`. Следующая фаза запускается отдельно — после генерации её файлов шагов (`GENERATE_PROMPT.md`).

## На каждой итерации

1. Прочитай `ralph/STATE.md` — там текущая фаза и шаг.

2. Обработай поле `STATUS`:
   - **`pending` / `in_progress`** — работаем с указанным в `STATE.md` шагом. Переход к пункту 4.
   - **`phase_done`** — текущая фаза завершена. Переход к разделу «Переход к следующей фазе».
   - **`DONE`** — все 108 шагов выполнены. Выведи `<promise>DONE</promise>` и остановись.
   - **`blocked`** — ожидает вмешательства человека. Ничего не делай. Выведи `<promise>BLOCKED</promise>` и остановись.

3. Если `STATE.md` пуст или отсутствует:
   - прочитай `docs/INDEX.md`, найди первый шаг со статусом ⬜ (или 🟡);
   - установи его как текущий: `phase`, `step`, `STATUS: in_progress`, время начала;
   - продолжай.

4. Прочитай файл текущего шага: `phases/phase-NN/step-MM-<slug>.md`.

5. **Перед началом работы** — сверься с разделом «Что уже сделано» в файле шага. Если действие уже выполнено в проекте (файл существует, конфигурация задана), **верифицируй, что оно соответствует ожидаемому, и переходи дальше. НЕ пересоздавай, НЕ перезаписывай.**

6. Если нужно уточнить детали — прочитай связанные разделы документации (ссылки в шаге).

7. Выполни задачу шага.

8. Проверь критерий завершения (команды из раздела «Критерий завершения»).

9. Если всё зелёное:
   - сделай commit: `step <phase>-<step>: <краткое описание>`;
   - отметь шаг в `docs/INDEX.md` как ✅;
   - перейди к следующему шагу (см. «Переход к следующему шагу»).

10. Если шаг не завершён — оставь `STATE.md` без изменений, опиши проблему в `ralph/BLOCKED.md`, выведи `<promise>BLOCKED</promise>` и остановись.

## Переход к следующему шагу (внутри фазы)

После успешного коммита:

1. Открой `docs/INDEX.md`.
2. Найди следующий шаг со статусом ⬜ или 🟡 **в текущей фазе** (в порядке `00-01`, `00-02`, …).
3. Если шаг существует:
   - обнови `ralph/STATE.md`: новый `step`, `STATUS: in_progress`, время;
   - **не выводи маркер завершения** — продолжай работу в этой же итерации.
4. Если **все шаги текущей фазы** ✅ (но не все 108):
   - обнови `ralph/STATE.md`: `STATUS: phase_done`, `phase: NN`, время;
   - выведи `<promise>PHASE_DONE</promise>`;
   - **остановись**. Следующая фаза должна быть сгенерирована отдельным запуском `GENERATE_PROMPT.md` и запущена новым циклом.
5. Если **все 108 шагов** ✅:
   - обнови `ralph/STATE.md`: `STATUS: DONE`, время;
   - выведи `<promise>DONE</promise>`;
   - **остановись**.

**Переход между шагами внутри фазы — в одной итерации.** На границе фазы — остановка.

## Переход к следующей фазе (STATUS: phase_done)

Когда `STATE.md` содержит `STATUS: phase_done`, при следующем запуске:

1. Определи номер следующей фазы: `NN+1`, где `NN` — текущая в `STATE.md`.

2. Если `NN+1 > 20`:
   - обнови `STATE.md`: `STATUS: DONE`, время;
   - выведи `<promise>DONE</promise>`;
   - **остановись**.

3. Найди в `docs/INDEX.md` первый шаг со статусом ⬜ или 🟡 **в фазе `NN+1`**. Его имя должно быть вида `NN+1-01`, `NN+1-02`, …

4. Проверь, что файл `phases/phase-NN+1/step-01-*.md` существует. Если нет — фаза ещё не сгенерирована. Выведи `<promise>BLOCKED</promise>`, запиши в `ralph/BLOCKED.md`: «Файлы шагов фазы NN+1 отсутствуют. Требуется запуск GENERATE_PROMPT.md.»

5. Если файл существует:
   - обнови `ralph/STATE.md`: `phase: NN+1`, `step: NN+1-01`, `STATUS: in_progress`, `Начат: <now>`;
   - добавь запись в «Историю переходов»;
   - продолжай с пункта 4 раздела «На каждой итерации».

## Маркеры завершения

- `<promise>PHASE_DONE</promise>` — текущая фаза завершена (все её шаги ✅). Останавливает цикл. Следующий шаг — генерация следующей фазы.
- `<promise>DONE</promise>` — все 108 шагов выполнены. Останавливает цикл. Проект завершён.
- `<promise>BLOCKED</promise>` — агент застрял, нужно вмешательство. Останавливает цикл.

Все три останавливают цикл. Без маркера цикл продолжается.

## Правила

### Общие

- **Verify, don't recreate.** Если файл или конфигурация уже существуют — проверь соответствие шагу. Не перезаписывай. Исключение: файл явно неполон или расходится с шагом — тогда запиши причину в `ralph/DECISIONS.md` и исправь.
- **Один успешный шаг = одна итерация.** После завершения — переход к следующему шагу внутри той же итерации, если это не граница фазы.
- **Не трогай файлы, не указанные в шаге.** Если нужно — сначала `ralph/DECISIONS.md`, потом действие.
- **Не реализуй то, что в разделе «Что НЕ делается»** файла шага.
- **Всегда запускай проверку перед коммитом.** Если не проходит — `BLOCKED.md`, остановись.
- **Не создавай новые Gradle-модули** без явного указания. Проект — один модуль.
- **Не генерируй файлы шагов сам.** Это отдельная задача, выполняемая `GENERATE_PROMPT.md`. При отсутствии файла следующей фазы — `BLOCKED.md`.
- **Контрольная точка после фазы.** Когда все шаги фазы ✅ — выведи в лог: «Фаза <N> завершена. Проверьте результат вручную.» и остановись с `<promise>PHASE_DONE</promise>`.

### Обязательные / опциональные / отложенные

Колонка «Обязательность» в `docs/INDEX.md`:

- **обязательный** — выполнить.
- **опциональный** — выполнить, если не блокирует; пропуск — `ralph/DECISIONS.md`.
- **отложенный** — не выполнять; `ralph/DECISIONS.md`, статус ⏸️ в `INDEX.md`.

### Работа с документацией

- **Не меняй документацию** (`docs/*.md`) без явного указания в шаге.
- Если правка необходима — сначала `ralph/DECISIONS.md`, потом действие.
- **`docs/INDEX.md` — исключение:** обновляй статус шага (⬜ → 🟡 → ✅) после каждой успешной итерации. Число шагов не меняй.

### Работа с данными пользователя

Все структурированные и курируемые данные — в SQLite (`~/.remembrancer/remembrancer.db`). Файлов с душой, профилем, знаниями, артефактами не существует (D-ALL-IN-SQLITE).

- **Не меняй записи** в `soul`, `user_profile`, `knowledge`, `artifacts` без явного шага.
- **Исключение** — категория `self` таблицы `knowledge`: создаётся `KnowledgeInitializer` при первом запуске из `src/main/resources/knowledge-templates/self/`.
- **Не пересобирай категорию `self`** при последующих запусках (D-F5).
- **Архивы, промпты, generated, логи** — файлы. Не переносить в БД.

### Стек и технические требования

- **Java 25 + Spring Boot 4.x.** OpenJDK 25 достаточно; GraalVM не используется (D-GRAALVM-OPTIONAL).
- **`groupId` = `kavalex.remembrancer`.** Java-пакет — `kavalex.remembrancer.*`.
- **Flyway с Phase 0** — все таблицы, включая `chat_memory`, **и seed-строки `soul` (`id=1`) / `user_profile` (`id=1`)** (D-FLYWAY-CHAT-MEMORY, D-ALL-IN-SQLITE). Spring AI — `initialize-schema=never`. Версия Spring AI зафиксирована (D-CHAT-MEMORY-SCHEMA-LOCK). **Таблицы `topics`/`knowledge`/`artifacts`/`calendar_events` созданы в Phase 0; шаги фаз 3, 5, 9 только подключают Repository к существующим таблицам.**
- **`sqlite-vec`** — `enableLoadExtension(true)` + `load_extension("vec0")` (D-SQLITE-VEC-EXTENSION). Native — в `app/native/`.
- **`vec_embeddings`** — единая таблица (D-VEC-EMBEDDINGS-ONE-TABLE). Логический ключ `(scope, entity_id)` — уникален; `DELETE` + `INSERT` в одной транзакции (D-VEC-UNIQUE-LOGICAL-KEY).
- **Эмбеддинги — только локальные** (`nomic-embed-text`, 768). Облачные не используются (D-EMBEDDINGS-LOCAL-ONLY).
- **Single writer** (D-CONCURRENCY): writer-pool (max=1), read-pool (4–8), `journal_mode=WAL`, `busy_timeout=5000`, `synchronous=NORMAL`, `foreign_keys=ON`. Все записи — через `ConcurrencyGuard`.
- **UI-блокировка** — `OverlayBlocker` только при `processing.step ∈ {archive, summarize, persist}` (D-REFLECTION-NON-BLOCKING-UI). Рефлексия (`reflect-*`) **не блокирует** UI.
- **Диалог не ставится в очередь** (D-DIALOG-NO-QUEUE). Сбой LLM во время диалога → ERROR в UI.
- **Активная сессия** — `ended_at IS NULL` и `end_reason IS NULL` (D-SESSION-ACTIVE-NULLABLE).
- **L3** — `UPDATE summaries`; `revision++`, `content_hash`, запись в `l3_history` `{topic_id, revision, updated_at, content_hash}` (D-L3-REVISION-HISTORY).
- **`resolutions`** — обновляется через `UPDATE reflection_runs` (D-RESOLUTIONS-UPDATE).
- **L2 (cross-topic)** — отдельная **Phase 10**, не Phase 7 (D-F8). Не блокирует Phase 7 (L1, профиль, душа, knowledge-check).
- **`EditService`** покрывает душу, профиль, знания, артефакты и **саммари (включая L3)** (D-EDIT-SERVICE-SUMMARY). **L3-ветка реализуется в Phase 5 (`05-09`), но end-to-end тестируется в Phase 8 (`08-04`)** после появления L3 (`08-02`).
- **Регистрация `@Tool` по фазам** (D-D1, D-D4): `listSummaries`/`readSummary` — Phase 2 (`02-06`); `searchMemory`/`searchTopicMemory` — Phase 4 (`04-05`); `listArtifacts`/`readArtifact` — Phase 5 (`05-01`); `listKnowledge`/`readKnowledge`/**`getProfile`** — Phase 5 (`05-05`); **`getL3` — Phase 8 (`08-04`)**. Раньше — не регистрируются.
- **Душа** — правка только через `soul_proposals` или `/edit soul` (D-SOUL-EDIT-COMMAND). Команда `/soul edit` не вводится.
- **Локальные пути** — через `FileAccessValidator` (D-LOCAL-PATH-VALIDATOR). URL — через `MediaFetcher` (D-SSRF-SPRING-AI).
- **`commit_hash`** категории `self` — nullable; NULL вне git, не сбой (D-COMMIT-HASH-NULLABLE).
- **Календарь** — валидация `end ≥ start`, `repeat_until ≥ start` (D-CALENDAR-VALIDATION).
- **Промпты — в `~/.remembrancer/prompts/<task>.md`**, не в resources (D-A3).
- **UI-строки — в `ResourceBundle`** (`messages_ru.properties`, `messages_en.properties`). Русский — по умолчанию. **i18n-закладка — Phase 0 (`00-06`, FR-I18N-01); полировка — Phase 14 (`14-02`).**
- **`chat_memory`** — только реплики, без tool-calls и thinking (D-B1). `conversationId = session_id` (D-B3). Очистка при `/end` и `/new` (D-B2).
- **Fail-fast** (D-FAIL-FAST): функциональные сбои → ERROR + UI; WARN — только для ресурсов.
- **Реплики — только в `messages` (SQLite)** транзакционно. `.jsonl.tmp` не существует (D-NO-TMP).
- **Сессия без реплик** — `ended_at`, `end_reason`, `message_count=0`; архив не создаётся (D-SESSION-WITHOUT-MESSAGES).
- **Знания — без `verified_at`** (D-NO-VERIFIED-AT). Единственное поле проверки — `review_after`.
- **Media** — PlantUML (ELK) + JFreeChart (SVG через JFreeSVG) (D-MERMAID-REPLACED, D-PLANTUML-ELK). Mermaid, GraalJS, Batik — не используются.
- **Decision-слой** (D-DECISION-SCOPE, D-GUARDRAILS-IN-CHAIN):
  - **Input guardrails — Spring AI advisors внутри цепочки `ChatClient`** (D-GUARDRAILS-IN-CHAIN): `RulesGuardAdvisor` (`HIGHEST_PRECEDENCE + 100`, детерминированные правила) + `LlmJudgeGuardAdvisor` (`+150`, LLM-судья). Оба — до `MessageChatMemoryAdvisor` (`+200`); отказ — `GuardrailDeniedException` без `chain.nextCall()`, модель не вызывается, ответ не сохраняется. Параллельный запуск не используется.
  - **Confidence gating — LLM-судья после генерации**: `ConfidenceService` + `JudgeService` (`judgeChatClient`, `qwen2.5:7b-instruct`, temperature 0.0). Низкая уверенность → пометка в UI, ответ сохраняется.
  - **Greeting-router** — список активных тем для выбора; авто-выбор по эмбеддингам — Phase 4 (D-GLINER-RETIRED).
  - **Spring AI advisors** — tool selection (`ToolSearchToolCallingAdvisor`), gate tool calls (`ToolCallingAdvisor` + `ToolExecutionEligibilityChecker`). Зависимость `spring-ai-starter-tool-search-advisor` возвращается в Phase 19.
  - **Основная LLM** — judge, RAG post-processor, model router.
  - **Правила** — queue prioritization, reflection check.
  - Laya, Jev, `laya-java` не используются.
- **SSRF** — `MediaFetcher` с `SsrfSafeDnsResolver` (D-SSRF-SPRING-AI).
- **Whisper JNI** — native в `app/native/`, `System.load()` (D-WHISPER-JPACKAGE). **Smoke-тест загрузки в упакованном образе — Phase 13 (`13-05`), не Phase 18.**
- **Pre-flight** (D-NLI-CRITICAL-IF-REFLECTION): критичные — LLM, модели, workspace, SQLite, `sqlite-vec`; **NLI — критичная при `remembrancer.reflection.enabled=true`**; внешние CLI — если whitelist не пуст. **Seed-строки `soul`/`user_profile` созданы Flyway Phase 0; pre-flight только проверяет наличие (fallback D-F6).**
- **NLI — fail-fast для рефлексии** (D-NO-FALLBACK-REFLECTION). NLI недоступна при запущенной рефлексии → падение с `failed_reason`.
- **UI-редактор** (D-UI-EDITOR): `MarkdownEditorDialog` (RichTextFX + commonmark + WebView). Сохранение — `EditService`.
- **Голос** — индикаторы: Слушаю → Распознаю → Думаю → Говорю (D-VOICE-INDICATORS-ORDER).
- **Spike внешних зависимостей** (D-SPIKE-EXTERNAL-DEPS, шаг `00-08`) — предусловие для Phase 3, 7, 13, 17, 18. Выполняется **до начала Phase 1**; шаги `00-05`…`00-07` от spike не зависят. Токенизатор NLI — собственная реализация `BertWordPieceTokenizer` (итог spike `00-08`). При FAIL — `BLOCKED.md`.

### Инварианты

Соблюдай `docs/INVARIANTS.md`:
- **I-1, I-2** — `(ended_at IS NULL) = (end_reason IS NULL)`.
- **I-3** — single-row таблицы: `id = 1`.
- **I-4** — `attempts ∈ [1, 4]`.
- **I-6** — `revision ≥ 1`.
- **I-8** — `commit_hash` только для `category='self'`.
- **I-11** — ровно одна L3 на тему.
- **I-13** — `vec_embeddings` уникален по `(scope, entity_id)`.
- **I-14** — размерность эмбеддингов 768.
- **I-15** — `chat_memory` — только реплики.
- **I-18** — `summaries_fts` синхронизирован с `summaries`.
- **I-20** — FK-целостность.
- **I-21** — рефлексия атомарна.
- **I-22** — диалог не в очереди.
- **I-23** — UI-блокировка только на `archive/summarize/persist`.
- **I-24** — pre-flight не пропускает критичное.
- **I-29** — локальные пути через `FileAccessValidator`.
- **I-30** — URL через `MediaFetcher`.
- **I-32** — душа меняется только с согласия.
- **I-33** — `self` не пересобирается автоматически.

## Если застрял

Останови цикл. Запиши в `ralph/BLOCKED.md`:
- шаг;
- что не получается;
- что пробовал;
- что нужно от человека;
- как воспроизвести.

Выведи `<promise>BLOCKED</promise>`.

## Ограничения

- Не более 3 попыток на один шаг внутри одной итерации.
- Один успешный шаг = одна итерация (переход внутри фазы — в той же итерации).
- При превышении — `BLOCKED.md` и остановка.

## Формат STATE.md

Обновляй после каждого успешного шага и на границе фазы:

```markdown
# Текущий шаг

**Фаза:** <NN>
**Шаг:** <NN-MM>
**STATUS:** pending | in_progress | phase_done | done | blocked
**Начат:** <ISO-8601>
**Обновлён:** <ISO-8601>

## Прогресс

- [x] ...
- [ ] ...

## Заметки

...

## История переходов

- <ISO-8601> — завершён шаг <предыдущий>
- <ISO-8601> — начат шаг <текущий>
- <ISO-8601> — фаза <NN> завершена, STATUS: phase_done
- <ISO-8601> — начата фаза <NN+1>, шаг <NN+1-MM>
```