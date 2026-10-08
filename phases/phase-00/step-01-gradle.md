# 00-01. Gradle: Kotlin DSL, Version Catalog, Java 25

## Мета

| Поле | Значение |
|---|---|
| Шаг | `00-01` |
| Фаза | Phase 0 — Скелет и spike внешних зависимостей |
| Сложность | низкая |
| Обязательность | обязательный |
| Зависит от | — |
| Разблокирует | `00-02`, все последующие шаги |

## Цель

Создать каркас Gradle-проекта: один модуль, Kotlin DSL, Version Catalog, Java 25 toolchain, объявленные зависимости. После шага проект собирается (`./gradlew build`), но не содержит функционального кода.

## Ссылки

**Требования:** NFR-P-01 (Java 25, Spring Boot 4.x, Kotlin DSL, Version Catalog), NFR-P-08 (один Gradle-модуль).

**Решения:** D-A1 (Java 25 + Spring Boot 4.x), D-A4 (Docker не требуется), D-GRAALVM-OPTIONAL (OpenJDK 25 достаточно), D-A5 (jpackage — отдельная фаза), D-CHAT-MEMORY-SCHEMA-LOCK (версия Spring AI фиксируется в Version Catalog).

**Инварианты:** I-35, I-36 (ссылки на Phase и шаги — только для документации; в коде не используются).

**Разделы:** `ARCHITECTURE.md §20` (структура Gradle-проекта, ключевые зависимости), `ARCHITECTURE.md §27` (связанные документы).

**Вне области:** содержимое `application.yml` (шаг `00-06`), Flyway-миграции (шаг `00-04`), конфигурация Spring Boot (шаг `00-02`).

---

## Содержание

### 1. Инициализация Gradle-проекта

Создать корневую директорию проекта `remembrancer/`. Внутри — минимальный набор файлов Gradle:

- `settings.gradle.kts`
- `build.gradle.kts`
- `gradle/libs.versions.toml`
- `gradle.properties`
- `gradlew`, `gradlew.bat`, `gradle/wrapper/` (через `gradle wrapper --gradle-version <current>`)

**Один модуль.** Multi-module — не вводится (NFR-P-08). Расширение — только при реальной потребности.

### 2. `settings.gradle.kts`

```kotlin
rootProject.name = "remembrancer"
```

Больше ничего. Управление репозиториями — в `build.gradle.kts` (через `dependencyResolutionManagement` — опционально, но проще оставить в каждом проекте).

### 3. `gradle/libs.versions.toml`

Version Catalog — единая точка фиксации версий. **Правило:** все версии — только здесь; в `build.gradle.kts` — ссылки через `libs.*`.

**Обязательные разделы:**

- `[versions]` — версии.
- `[libraries]` — координаты библиотек.
- `[plugins]` — плагины Gradle.
- `[bundles]` — опционально, для группировки (например, `javafx`).

**Что должно быть в каталоге:**

| Категория | Артефакты |
|---|---|
| Spring | `spring-boot-bom`, `spring-boot-starter`, `spring-boot-starter-jdbc`, `spring-ai-starter-ollama` |
| SQLite | `sqlite-jdbc`, `flyway-core` |
| ONNX | `onnxruntime` |
| JavaFX | `javafx-controls`, `javafx-fxml`, `javafx-web` |
| UI-редактор | `richtextfx`, `commonmark` |
| Media | `plantuml`, `jfreechart`, `jfreesvg` |
| Voice | `whisper-jni` (`runtimeOnly`) |
| Calendar | `ical4j` |
| Тесты | `spring-boot-starter-test` |
| Плагины | `spring-boot`, `spring-dependency-management`, `javafxplugin` |

**Фиксация версий.** На момент старта Phase 0:

- Версия Spring AI **фиксируется явно** (D-CHAT-MEMORY-SCHEMA-LOCK). Обновление — только через проверку схемы `chat_memory` (шаг `12-01`).
- Версии библиотек актуализируются на момент старта. Плейсхолдер `<check-latest>` в шаблоне — не оставлять, заменить реальной версией при инициализации.

**Примечание.** Точные координаты RichTextFX — с JitPack (`org.fxmisc.richtext:richtextfx:<version>`). Репозиторий JitPack добавляется в `build.gradle.kts`.

### 4. `build.gradle.kts`

**Плагины:**

- `java`
- `org.springframework.boot` (apply false, подключается как `alias(...)` — как минимум для будущего `bootRun`)
- `io.spring.dependency-management`
- `org.openjfx.javafxplugin` (для корректной работы JavaFX-модулей на всех платформах)

**Java toolchain:**

```kotlin
java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(25))
    }
}
```

`sourceCompatibility`/`targetCompatibility` не задаются — только toolchain. Компилятор выставляется автоматически.

**Репозитории:**

- `mavenCentral()`
- `maven { url = uri("https://jitpack.io") }` — для RichTextFX.

**Зависимости:**

- `implementation` — Spring Boot starter, Spring AI, JDBC, SQLite, Flyway, ONNX, JavaFX (controls, fxml, web), RichTextFX, commonmark, PlantUML, JFreeChart, JFreeSVG, ical4j.
- `runtimeOnly` — `whisper-jni`. **Не shaded** (D-WHISPER-JPACKAGE).
- `testImplementation` — `spring-boot-starter-test`.

На этом шаге **никакие зависимости не используются** в коде. Они объявлены, чтобы проверить, что резолвятся.

**Компиляция:**

```kotlin
tasks.withType<JavaCompile> {
    options.release.set(25)
}
```

**JavaFX:** плагин `org.openjfx.javafxplugin` — конфигурация `javafx { ... }` с модулями на этом шаге не задаётся (это делает `00-02`); на шаге `00-01` плагин только подключается.

### 5. `gradle.properties`

Минимальный набор:

```
org.gradle.jvmargs=-Xmx2g -XX:MaxMetaspaceSize=512m
org.gradle.parallel=true
org.gradle.caching=true
```

Без `org.gradle.java.home` — используется toolchain.

### 6. `.gitignore`

Стандартный набор для Java-проекта:

```
.gradle/
build/
out/
*.iml
.idea/
.vscode/
*.log
```

Плюс — на будущее: `workspace/` (создаётся приложением, не должно попадать в git) и `workspace-backup-*/`.

### 7. Структура пакетов и ресурсов

Создать директории (пустые, с `.gitkeep`):

```
src/main/java/com/example/remembrancer/
├── ui/
├── core/
├── tasks/
├── services/
├── storage/
├── llm/
├── nli/
├── decision/
├── media/
├── voice/
├── web/
├── external/
└── scheduler/

src/main/resources/
├── db/migration/
├── knowledge-templates/
├── models/nli/
├── models/decision/
└── icons/

src/test/java/com/example/remembrancer/
```

**Файлы `application.yml`, `messages_*.properties`, `*.sql` (Flyway), шаблоны, модели — не создаются** на этом шаге. Их содержимое — в шагах `00-02` … `00-06`, `05-04`, `07-01`, `13-04`.

### 8. Проверка сборки

```bash
./gradlew build
```

Ожидаемый результат:

- Все зависимости резолвятся.
- Компиляция пустого проекта проходит.
- `./gradlew tasks` показывает стандартный набор задач.
- Java toolchain 25 активируется (проверка: `./gradlew -q javaToolchains`).

**Если Java 25 недоступна локально** — Gradle скачает toolchain (если настроен `foojay-resolver-convention`) или потребует установить вручную. Для устойчивости рекомендуется добавить `foojay-resolver-convention` в `settings.gradle.kts` — это необязательно, но упрощает CI.

---

## Критерий завершения

1. `./gradlew build` выполняется без ошибок.
2. `./gradlew -q javaToolchains` показывает Java 25.
3. `gradle/libs.versions.toml` содержит все зависимости из `ARCHITECTURE.md §20`.
4. Структура пакетов и ресурсов создана (пустые директории).
5. Версия Spring AI явно зафиксирована в каталоге.
6. `settings.gradle.kts` содержит только `rootProject.name = "remembrancer"`.
7. Один модуль, Kotlin DSL, Version Catalog.

---

## Что НЕ делается

- **Не создаётся** `application.yml` — шаг `00-06`.
- **Не создаются** Flyway-миграции — шаг `00-04`.
- **Не создаются** Spring-бины, JavaFX-окна, `Main`, `@SpringBootApplication` — шаг `00-02`.
- **Не создаются** `messages_ru.properties` / `messages_en.properties` — шаг `00-06`.
- **Не пишется** бизнес-логика, `ChatClient`, `ConcurrencyGuard`, интеграция с SQLite — шаги `00-03` … `00-07`.
- **Не настраивается** `jpackage` — Phase 13.
- **Не создаётся** `phases/` внутри проекта — эта директория — документация, лежит в корне репозитория, а не в `src/`.

---

## Примечания и риски

**Риск 1. Версии зависимостей.** На момент старта Phase 0 версии Spring Boot 4.x, Spring AI, JavaFX 25 могут быть в разных состояниях (GA, RC, milestone). Рекомендуется при инициализации:

1. Проверить актуальные версии Spring Boot 4.x и Spring AI.
2. Зафиксировать их в `libs.versions.toml`.
3. **Зафиксировать версию Spring AI** (D-CHAT-MEMORY-SCHEMA-LOCK) — не обновлять без проверки схемы `chat_memory` (шаг `12-01`).

**Риск 2. Java 25 и Gradle.** Если Gradle не поддерживает Java 25 «из коробки» — использовать toolchain (`foojay-resolver-convention` или предустановленный JDK 25). Не понижать до Java 21 — это нарушит D-A1.

**Риск 3. JavaFX-плагин.** `org.openjfx.javafxplugin` может требовать явного указания модулей. На этом шаге — только подключение плагина. Конфигурация `javafx { ... }` — в шаге `00-02`.

**Риск 4. RichTextFX через JitPack.** JitPack иногда недоступен. Если RichTextFX опубликован в Maven Central — предпочесть его. Если только JitPack — зафиксировать конкретный commit hash или release tag.

**Spike (шаг `00-08`) не затрагивается** — на этом шаге не проверяются внешние зависимости; проверяется только то, что они резолвятся.

---

## Связанные шаги

- **Предыдущий:** —
- **Следующий:** `00-02-javafx-spring.md` — интеграция JavaFX и Spring Boot 4.x.
- **Разблокирует:** все последующие шаги (структура проекта).