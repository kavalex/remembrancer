# Remembrancer

Локальное нативное приложение — «Remembrancer» с долговременной памятью и характером. Ведёт диалог, сам сохраняет суть обсуждений в виде саммари, привязывает их к темам (проектам), ведёт курируемую базу знаний, помнит контекст и напоминает о прошлых решениях. Работает полностью на вашей машине, без облаков и подписок.

---

## Что это даёт

Ниже — **целевое состояние продукта** (MVP = фазы 0–20 по [ROADMAP.md](ROADMAP.md)).
Статус каждой возможности: ✅ — работает сейчас, ⬜ — запланировано, номер фазы указан.

- ✅ Диалог с LLM, который помнит, о чём вы говорили месяц назад. *(фазы 0–2)*
- ✅ Автоматическое сохранение знаний: после каждой сессии — саммари по темам. *(фаза 2)*
- ✅ Курируемая база знаний: документация, репозитории, знания секретаря о себе. *(фаза 5)*
- ✅ Артефакты исследований: заметки, выдержки, черновики — отдельно от саммари. *(фаза 5)*
- ✅ Повышение артефакта до знания одной командой. *(фаза 5)*
- ✅ Встроенный редактор Markdown для души, профиля, знаний и артефактов. *(фаза 5)*
- ⬜ Ночная рефлексия: поиск противоречий, L2 (между темами), L3 (обзоры). *(фазы 7–10)*
- ⬜ Утренний бриф: что проверено, где конфликты, что требует внимания. *(фаза 7)*
- ⬜ Профиль пользователя: секретарь учитывает ваши интересы и стиль. *(фаза 7)*
- ⬜ Душа секретаря: характер и ценности, которые не дрейфуют без вашего согласия. *(фаза 7)*
- ⬜ Календарь и напоминания прямо в чате, с догоняющими напоминаниями. *(фаза 9)*
- ⬜ Запуск внешних CLI-инструментов из диалога с result-marker контрактом. *(фаза 15)*
- ⬜ Изображения, диаграммы (PlantUML + ELK) и графики (JFreeChart) — без Docker. *(фазы 16–17)*
- ⬜ Голосовой ввод и озвучка реплик. *(фаза 18)*
- ✅ Векторный семантический поиск (RRF: FTS5 + vector). *(фаза 4)*
- ⬜ Естественно-языковой доступ ко всем командам. *(фаза 20)*
- ✅ Мультиязычный интерфейс (русский + английский). *(каркас — фаза 0, полный UI — фаза 14)*
- ✅ Все данные — в SQLite с полнотекстовым и векторным поиском; файлами остаются только архивы, промпты, сгенерированные медиа и логи. *(фазы 0, 4)*

---

## Что это НЕ

- Не пишет код за вас.
- Не отправляет письма, сообщения, задачи.
- Не выполняет произвольные команды — только внешние инструменты из белого списка.
- Не требует облачных сервисов, аккаунтов, API-ключей (облачные LLM опциональны).
- Не требует браузера, Python, Node.js, Docker.
- Не использует MCP.
- Не хранит историю версий души — только текущую версию и `version` + `applied_at` в предложениях.
- Не выполняет автоматическую синхронизацию с markdown-файлами (экспорт — только по команде).

---

## Требования

- **Java 25** (OpenJDK 25 достаточно; GraalVM не используется).
- **Spring Boot 4.x.**
- **Ollama** — локальный сервер LLM ([ollama.com](https://ollama.com)).
- **~16 ГБ RAM** — рекомендуется для комфортной работы.
- **GPU** — опционально, но ускоряет работу моделей.
- **Windows:** Whisper-бинарник требует CPU с AVX2/FMA/F16C. macOS и Linux — без ограничений. *(Whisper — фаза 18, сейчас не используется)*

Нативный дистрибутив через `jpackage` появится в фазе 13: он не потребует отдельно
установленной JVM (JRE включён в дистрибутив). Пока собирать нужно из исходников.

---

## Установка

### 1. Установить Ollama

Скачать с [ollama.com](https://ollama.com) и запустить:

```bash
ollama serve
```

### 2. Загрузить модели

```bash
ollama pull qwen2.5:14b      # диалог
ollama pull qwen2.5:7b       # суммаризация и LLM-судья
ollama pull nomic-embed-text # эмбеддинги (768 измерений)
```

Теги `qwen2.5:14b-instruct` и `qwen2.5:7b-instruct` **в библиотеке Ollama не существуют**
(есть только `qwen2.5:14b` / `qwen2.5:7b` и квантовые варианты `…-instruct-q4_K_M`).
Pre-flight проверяет наличие модели и без установленного тега не пустит приложение.

Если локальные модели называются иначе, переопределите их переменными окружения —
править файлы не нужно:

```bash
export SPRING_AI_OLLAMA_CHAT_MODEL=qwen2.5:14b-ctx64k:latest
export REMEMBRANCER_JUDGE_MODEL=qwen2.5:7b-instruct-q5_k_m
export REMEMBRANCER_TASKS_SUMMARIZE_MODEL=qwen2.5:7b-instruct-q5_k_m
```

### 3. Запустить приложение

Из исходников:

```bash
./gradlew run
```

Готовый нативный дистрибутив (`.exe`, `.dmg`, `.deb`) появится в фазе 13 (jpackage) —
сейчас его нет.

### 4. Первый запуск

Приложение покажет splash screen с проверкой ресурсов. Если всё готово — откроется главное окно. Если нет — экран диагностики с инструкциями.

При первом запуске:
- в БД создаётся структура категории `self` — знания секретаря о себе (из hardcoded шаблонов, с `commit_hash`);
- создаются дефолтные промпты в `workspace/prompts/`;
- создаётся дефолтная душа (если отсутствует).

---

## Быстрый старт

1. Запустите приложение.
2. Начните писать в чат — приложение предложит выбрать тему (авто-определение по эмбеддингам — Phase 4).
3. Обсуждайте что угодно: архитектуру, требования, идеи.
4. Сохраняйте заметки как артефакты: «сохрани это как заметку».
5. Пополняйте базу знаний: `/knowledge add tool opencode`.
6. Повышайте артефакт до знания: `/knowledge from ar-a1b2c3 tool "OpenCode"`.
7. Редактируйте душу, профиль, знания и артефакты через `/edit` или кнопку «Редактировать».
8. Нажмите «Завершить сессию» или подождите 1 час простоя.
9. Приложение сохранит диалог в архив, создаст саммари, покажет итог.
10. Ночная рефлексия и утренний бриф с конфликтами, `reviews[]`, `self_stale[]` — появится в фазе 7.

---

## Команды

### Работают сейчас (фазы 0–6)

| Команда | Действие |
|---|---|
| `/topic <name>` | Привязать текущий чат к теме |
| `/topic` | Выбрать тему из списка |
| `/topics` | Показать список тем |
| `/new` | Начать новый чат без темы |
| `/end` | Завершить сессию немедленно |
| `/reindex` | Пересобрать агрегаты, FTS5 + vector |
| `/search <query>` | Поиск по саммари и знаниям (RRF: FTS5 + vector) |
| `/edit <entity> <id>` | Открыть UI-редактор (душа, профиль, знание, артефакт, саммари) |
| `/help` | Список доступных команд |
| `/pending` | Список отложенных операций |
| `/retry <id>`, `/retry all` | Повторить отложенную операцию |
| `/cancel <id>` | Отменить отложенную операцию |
| `/backup [--no-archives]` | Создать резервную копию профиля в `backups/` |
| `/restore <file> [--dry-run]` | Подготовить восстановление профиля и завершить приложение |
| `/profile` | Показать рабочую директорию, настройки и ожидающее восстановление |
| `/knowledge` | Оглавление знаний |
| `/knowledge self` | Знания секретаря о себе |
| `/knowledge tools` | Знания об инструментах |
| `/knowledge stale` | Знания, требующие проверки |
| `/knowledge open <id>` | Открыть знание в UI-редакторе |
| `/knowledge verify <id>` | Подтвердить актуальность знания |
| `/knowledge add <category> <name>` | Создать новое знание |
| `/knowledge from <artifactId> <category> <displayName>` | Повысить артефакт до знания |
| `/knowledge postpone <id> <duration>` | Отложить проверку (`1y`, `6m`, `3m`, `1m`, `1w`) |
| `/knowledge refresh <id>` | Пересобрать знание из локального шаблона |
| `/knowledge refresh self` | Пересобрать знания категории `self` |
| `/knowledge refresh all` | Пакетный refresh знаний из локальных шаблонов |

### Запланированы, но ещё не реализованы

Эти команды описаны в ROADMAP и пока **не работают** — ввод такой команды даёт
«неизвестная команда».

| Команда | Действие | Фаза |
|---|---|---|
| `/reflect`, `/reflect user` | Запустить рефлексию | 7 |
| `/brief` | Показать активные брифы | 7 |
| `/profile` | Показать профиль пользователя | 7 |
| `/soul`, `/soul proposals`, `/soul apply <id>`, `/soul reject <id>` | Душа секретаря и предложения по правкам | 7 |
| `/export <entity> <id>`, `/import <entity> <path>` | Экспорт/импорт markdown (опционально) | 5–8 |
| `/tools`, `/run <tool> <task>`, `/logs` | Внешние инструменты и логи | 15 |

Естественно-языковой доступ ко всем командам появится в фазе 20 — сейчас команды
вводятся вручную.

---

## Где хранятся данные

Всё — в директории `~/.remembrancer/` (или указанной в конфигурации):

```text
~/.remembrancer/
├── remembrancer.db        # SQLite: все структурированные и курируемые данные
├── archives/           # сырые диалоги (ZIP, холодный бэкап)
├── prompts/            # промпты (правятся без пересборки)
├── generated/          # diagrams, charts, images
├── scratch/            # зона пользователя, приложение не пишет
└── logs/               # логи приложения и внешних инструментов
```

**Всё в SQLite.** Сообщения, саммари, сессии, темы, знания, артефакты, душа, профиль, календарь, очередь, эмбеддинги — всё в `remembrancer.db` с полнотекстовым поиском (FTS5) и векторным индексом (`sqlite-vec`). Файлами остаются только архивы (ZIP), промпты, сгенерированные медиа и логи.

**Редактирование — через UI-редактор.** Для души, профиля, знаний и артефактов доступен встроенный Markdown-редактор (RichTextFX + commonmark + WebView с live-превью). Экспорт в markdown — опциональная команда, не автоматическая синхронизация.

---

## Облачные LLM

Сейчас приложение работает **только с локальной Ollama**: стартеров облачных провайдеров
в зависимостях нет, `ChatModel` создаётся из `spring.ai.ollama.*`. Ключ
`remembrancer.llm.provider` существует, но принимает единственное значение — `ollama`.
Любое другое значение pre-flight отклонит с понятным сообщением, а не оставит приложение
молча работать на локальной модели (D-FAIL-FAST).

Подключение OpenAI/Anthropic «одной конфигурационной настройкой» (D-A6) — в плане;
отдельной фазы под него пока не заведено.

**Важно:** NLI-модель, Whisper (STT), Voices (TTS) остаются локальными в обоих случаях.

---

## Внешние инструменты

**Фаза 15 — пока не реализовано.** Ниже описано целевое поведение.

Приложение сможет запускать внешние CLI-инструменты (например, ваш агент для кодинга или OpenCode) по запросу из диалога. Инструменты задаются в белом списке в `application.yml`.

- **cwd** — параметр `@Tool`, дефолт `workspace/`.
- **env** — whitelist (`PATH`, `HOME`, `LANG`).
- **stdout** — лимит 1 МБ с усечением.
- **result-marker** — `<result path="..." type="image|text|log"/>` парсится автоматически; path проверяется через `MediaFetcher` из Spring AI.

Все запуски логируются в `workspace/logs/external/` + аудит в `audit.jsonl`.

---

## Документация

| Файл | О чём |
|---|---|
| [CONCEPT.md](CONCEPT.md) | Что это и зачем |
| [REQUIREMENTS.md](REQUIREMENTS.md) | Функциональные и нефункциональные требования |
| [ARCHITECTURE.md](ARCHITECTURE.md) | Слои, задачи, модели, решения |
| [ENGINEERING.md](ENGINEERING.md) | Инженерные стандарты: слои, идиомы Spring Boot, Lombok, качество |
| [DATA_MODEL.md](DATA_MODEL.md) | Схема SQLite, форматы архивов |
| [WORKFLOWS.md](WORKFLOWS.md) | Бизнес-процессы |
| [ROADMAP.md](ROADMAP.md) | Порядок разработки по фазам (Phase 0–20) |
| [INDEX.md](INDEX.md) | Сводная таблица шагов |
| [GLOSSARY.md](GLOSSARY.md) | Термины и соглашения |
| [DECISIONS.md](DECISIONS.md) | Принятые решения |

---

## Стек

Целевой стек MVP (фазы 0–20). **Сейчас в коде используется** помеченное ⬛; остальное
объявлено в `gradle/libs.versions.toml` заранее, под будущие фазы.

- ⬛ **Java 25, Spring Boot 4.x**, Gradle (Kotlin DSL, Version Catalog).
- ⬛ **OpenJDK 25** — достаточно. GraalVM не используется.
- ⬛ **JavaFX** — нативный UI.
- ⬛ **RichTextFX** + **commonmark** — Markdown-редактор с live-превью.
- ⬛ **SQLite** + **sqlite-vec** — все структурированные и курируемые данные, FTS5, векторный индекс.
- ⬛ **Flyway** — миграции схемы БД (все таблицы, включая `chat_memory`).
- ⬛ **Spring AI** — оркестрация LLM; `ToolSearchToolCallingAdvisor`, `ToolCallingAdvisor`, `ToolExecutionEligibilityChecker`, `MediaFetcher`.
- ⬛ **Ollama** — локальные модели по умолчанию.
- ⬛ **Облачные LLM** (OpenAI, Anthropic) — опционально, одной настройкой.
- ⬜ **ONNX Runtime** — NLI. *(фаза 7; зависимость подключена, кода нет)*
- ⬜ **Whisper JNI** — STT. *(фаза 18; native-библиотеки в `app/native/`)*
- ⬜ **Voices** (ONNX) — TTS. *(фаза 18)*
- ⬜ **PlantUML** — диаграммы и схемы (SVG headless, ELK встроен; Graphviz не требуется). *(фаза 17)*
- ⬜ **JFreeChart** — графики данных (SVG/PNG). *(фаза 17)*
- ⬜ **Spring Scheduler** — cron-задачи (ночная рефлексия). *(фаза 7)*
- ⬜ **ical4j** — экспорт `.ics`. *(фаза 9)*
- ⬜ **CalendarFX** — опциональное окно календаря. *(фаза 9; в зависимостях пока **нет**)*

Без браузера. Без внешних рантаймов. Без Docker. Без MCP.

---

## Философия

**Всё в SQLite.** Структурированные и курируемые данные — в одной БД. Это даёт атомарность (контент и эмбеддинг в одной транзакции), единую схему (Flyway), отсутствие рассинхронизации и файловых миграций.

**Редактирование через UI.** Душа, профиль, знания и артефакты редактируются через встроенный Markdown-редактор. Экспорт в markdown — опционально, по команде.

**Локальность.** По умолчанию — никаких облаков. Модели, NLI, Whisper, Voices — всё на вашей машине.

**Автономность.** Приложение не требует установки Python, Node.js, uvx, Docker или браузера.

**Lazy retrieval.** В контекст диалога подгружается только лёгкое: душа, сжатый профиль, список названий саммари, оглавление знаний (L3-темы — с фазы 8). Содержимое сущностей LLM запрашивает сама через `@Tool`.

**Приблизительная точность.** Система находит очевидные противоречия и передаёт их вам на разрешение. *(фаза 7)*

**Отменяемость.** Любое саммари или артефакт можно удалить без последствий. Архив остаётся.

**Душа не дрейфует.** Характер секретаря меняется только с вашего согласия. История версий не хранится — только текущая версия и `version`.

**Без MCP.** Web Search и URL Fetch будут реализованы нативно на Java (фаза 11); защита от SSRF — через `MediaFetcher` из Spring AI.

**Fail-fast.** Функциональные сбои видны сразу: ERROR в UI, без скрытых fallback. WARN — только для ресурсов (RAM, диск).

**Single writer.** Все записи сериализуются через writer-pool (max=1) с `journal_mode=WAL`. UI блокируется оверлеем при фоновых операциях.

---

## Разработка

### Структура

```text
remembrancer/
├── src/
│   ├── main/java/kavalex/remembrancer/
│   │   ├── ui/           # JavaFX, MarkdownEditorDialog, OverlayBlocker
│   │   ├── core/         # оркестратор, @Tool, retrieval
│   │   ├── services/     # сервисы, EditService, ConcurrencyGuard
│   │   ├── storage/      # репозитории, DataSource/пулы, инфраструктура доступа к данным
│   │   ├── llm/          # LLM-клиент (ChatClient, ChatClientConfig)
│   │   ├── config/       # @Configuration-классы, @ConfigurationProperties
│   │   ├── properties/   # RemembrancerProperties
│   │   ├── i18n/         # ResourceBundle, локализация UI
│   │   ├── tasks/        # задачи — план, фаза 7+
│   │   ├── nli/          # ONNX Runtime (NLI) — план, фаза 7
│   │   ├── media/        # PlantUML, JFreeChart, Images — план, фазы 16–17
│   │   ├── voice/        # Whisper, Voices — план, фаза 18
│   │   ├── web/          # Web Search, URL Fetch, MediaFetcher — план, фаза 11
│   │   ├── external/     # внешние инструменты — план, фаза 15
│   │   └── scheduler/    # Spring Scheduler — план, фаза 7
│   └── main/resources/
│       ├── application.yml
│       ├── db/migration/         # Flyway-миграции (все таблицы)
│       ├── app/native/           # бинарники sqlite-vec под платформы
│       ├── knowledge-templates/  # шаблоны для категории self
│       ├── prompts-templates/    # дефолтные промпты задач
│       ├── models/nli/           # ONNX NLI — план, фаза 7
│       ├── messages.properties   # базовый бандл (русский)
│       ├── messages_ru.properties
│       └── messages_en.properties
├── gradle/
│   └── libs.versions.toml
└── docs/
```

Пометка «план» — пакет появится в соответствующей фазе; сейчас таких каталогов нет.

На старте — один модуль. Расширение в multi-module — при появлении реальной потребности.

### Сборка

```bash
./gradlew build          # собрать всё
./gradlew run            # запустить в dev-режиме
./gradlew test           # запустить тесты
```

Задачи `jpackage` (нативный дистрибутив) появится в фазе 13 — сейчас такой задачи в
сборке нет.

### Конфигурация

Основные настройки — в `src/main/resources/application.yml`. Любую из них можно переопределить
переменной окружения (Spring Boot relaxed binding): `remembrancer.judge.model` →
`REMEMBRANCER_JUDGE_MODEL`, `spring.ai.ollama.chat.model` → `SPRING_AI_OLLAMA_CHAT_MODEL`.

**Приложение (`remembrancer.*`):**

- `remembrancer.workspace` — путь к рабочей директории (`REMEMBRANCER_WORKSPACE`).
- `remembrancer.locale` — язык интерфейса: `ru` | `en`.
- `remembrancer.llm.provider` — `ollama` | `openai` | `anthropic`.
- `remembrancer.session.timeout-minutes` — таймаут простоя сессии (60).
- `remembrancer.reflection.enabled`, `remembrancer.reflection.schedule` — расписание ночной
  рефлексии (фаза 7; кодом пока не используется).
- `remembrancer.reflection.knowledge-check.enabled` — проверка знаний по `review_after`
  и git-check категории `self`. *(фаза 7, ключ ещё не заведён)*
- `remembrancer.knowledge.default-review-interval` — период по умолчанию между ревью (3 месяца).
- `remembrancer.knowledge.self-check.enabled` — git-check для категории `self`.
  *(фаза 7, ключ ещё не заведён)*
- `remembrancer.guardrails.max-length`, `remembrancer.guardrails.denylist` — детерминированный
  input guardrail.
- `remembrancer.judge.model`, `.temperature`, `.input-guard-enabled`, `.context-tokens`,
  `.answer-context-tokens` — LLM-судья (входной фильтр и оценка уверенности).
- `remembrancer.confidence.threshold` — порог пометки «низкая уверенность».
- `remembrancer.soul.enabled` — включить рефлексию души. *(фаза 7, ключ ещё не заведён)*
- `remembrancer.user-profile.enabled` — включить рефлексию пользователя.
  *(фаза 7, ключ ещё не заведён)*
- `remembrancer.tasks.<task>.model` — модель для каждой задачи; сейчас реализована только
  `summarize` (`model`, `temperature`, `transcript-max-chars`, `context-tokens`).
- `remembrancer.preflight.checks.llm`, `remembrancer.preflight.checks.models` — отключение
  отдельных проверок при старте.
- `remembrancer.pending.max-attempts`, `remembrancer.pending.backoff-minutes` — очередь
  отложенных операций (фаза 6).
- `remembrancer.external-tools.allowed`, `.env-whitelist`, `.stdout-limit-mb` — белый список
  внешних инструментов (фаза 15).
- `remembrancer.websearch.rate-limit-per-minute` — фаза 11; `remembrancer.images.max-size-mb`,
  `remembrancer.images.allowed-extensions` — фаза 16.
- `remembrancer.db.writer.max-pool-size` (1) и `remembrancer.db.read.max-pool-size` (4) — размеры
  пулов SQLite. Ключей `spring.datasource.*` в конфигурации **нет**: `DataSourceAutoConfiguration`
  отключена, writer- и read-пулы создаются вручную (D-CONCURRENCY).

**Ollama и хранилище:**

- `spring.ai.ollama.base-url` — адрес Ollama (по умолчанию `http://localhost:11434`).
- `spring.ai.ollama.chat.model`, `.temperature`, `.num-ctx` — диалоговая модель.
- `spring.ai.ollama.embedding.model` — модель эмбеддингов (`nomic-embed-text`, 768 измерений).
- `spring.flyway.enabled=false` — Flyway отключён как автоконфигурация; `locations`, `baseline`
  и `validate` задаёт `FlywayRunner`, порядок миграций контролирует `StartupInitializer`.
- `spring.ai.chat.memory.repository.jdbc.initialize-schema=never` — таблицу `chat_memory`
  создаёт Flyway, а не Spring AI.

**Промпты — в `workspace/prompts/<task>.md`**, правятся пользователем без пересборки приложения. Создаются при первом запуске из дефолтных шаблонов.

---

## Лицензия

[MIT](../LICENSE) — текст лицензии в файле `LICENSE` в корне репозитория.

---

## Статус

В разработке. См. [ROADMAP.md](ROADMAP.md) и [INDEX.md](INDEX.md) для текущего прогресса (Phase 0–20).