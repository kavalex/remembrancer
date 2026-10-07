# 00-02. JavaFX + Spring Boot 4.x: интеграция

## Мета

| Поле | Значение |
|---|---|
| Шаг | `00-02` |
| Фаза | Phase 0 — Скелет и spike внешних зависимостей |
| Сложность | средняя |
| Обязательность | обязательный |
| Зависит от | `00-01` (Gradle-каркас) |
| Разблокирует | `00-03`, `00-04`, `00-05`, `00-06`, `00-07`; все JavaFX-компоненты (Phase 1+) |

## Цель

Запустить Spring Boot 4.x контекст внутри JavaFX-приложения. После шага `./gradlew run` открывает пустое окно `MainWindow`; Spring-контекст инициализируется; при закрытии окна приложение корректно завершается, освобождая контекст.

## Ссылки

**Требования:** FR-D-01 (диалог в одном окне JavaFX), NFR-P-01 (Java 25, Spring Boot 4.x), NFR-P-02 (JavaFX, нативное оконное приложение), NFR-U-01 (все действия в одном окне).

**Решения:** D-A1 (Java 25 + Spring Boot 4.x), D-A4 (Docker не требуется), D-GRAALVM-OPTIONAL (OpenJDK 25 достаточно), D-A6 (смена LLM-провайдера — одной настройкой; здесь закладывается бин `ChatClient`, но без реального подключения), D-CONCURRENCY (каркас writer-pool — в `00-05`).

**Инварианты:** — (на этом шаге ещё нечего проверять; schema-level инварианты появляются в `00-04`).

**Разделы:** `ARCHITECTURE.md §3` (UI-слой, `MainWindow`, `ChatView`), `ARCHITECTURE.md §4` (Оркестратор, `ChatClient`), `ARCHITECTURE.md §20` (структура проекта).

**Вне области:** реальный вызов LLM (шаг `00-06`), чат-форма с логикой (шаг `00-07`), splash screen и pre-flight (шаг `00-06`), SQLite (шаг `00-03`), Flyway (шаг `00-04`), конкурентность (шаг `00-05`), i18n (шаг `00-06`).

---

## Содержание

### 1. Выбор паттерна интеграции

**Проблема.** JavaFX `Application` инстанцируется JavaFX-платформой (`Application.launch()`), а не Spring. Значит, бины не могут быть инжектированы в `Application` через конструктор.

**Рассмотренные варианты:**

| Вариант | Плюсы | Минусы |
|---|---|---|
| **A. JavaFX — entry point, Spring стартует в `init()`** | Простая точка входа, полный контроль JavaFX lifecycle, корректное завершение через `stop()` | `Application` не биy Spring; контроллеры получают бины через `context.getBean()` |
| **B. Spring Boot — entry point, JavaFX создаётся через бин** | Бины Spring доступны везде | `Application.launch()` статичен, ломает DI; сложнее управлять lifecycle |
| **C. Spring Boot + `JavaFXApplication` как бин через `@Bean`** | DI работает | Требует обхода статического entry point |

**Решение:** вариант A. `RemembrancerApplication extends Application`, Spring-контекст поднимается в `init()`, публикуется событие `StageReadyEvent`, `MainWindow` создаётся Spring-бином, слушающим это событие.

**Обоснование:**
- Соответствует D-A1 (Spring Boot 4.x) и NFR-P-02 (JavaFX нативное приложение).
- Полный контроль над JavaFX lifecycle (`init` → `start` → `stop`).
- `Platform.exit()` вызывается явно из UI-контроллеров или из `stop()`.
- Spring-контекст закрывается в `stop()` — writer-pool, executor'ы, ресурсы ONNX освобождаются корректно.

### 2. `RemembrancerApplication` — точка входа

**Расположение:** `src/main/java/com/example/remembrancer/RemembrancerApplication.java`.

**Ответственности:**

1. Наследовать `javafx.application.Application`.
2. `main(String[] args)` — единственная точка входа, вызывает `Application.launch(args)`.
3. В `init()`:
   - создать `ConfigurableApplicationContext` через `SpringApplicationBuilder(RemembrancerConfig.class).run(args)`;
   - сохранить контекст в поле.
4. В `start(Stage primaryStage)`:
   - опубликовать `StageReadyEvent(primaryStage)` через контекст;
   - ничего больше не делать — окно создаёт слушатель.
5. В `stop()`:
   - вызвать `context.close()`;
   - не вызывать `Platform.exit()` повторно — это делает UI.

**Важно:** `init()` выполняется в **JavaFX-Launcher thread**, не в `JavaFX Application Thread`. Spring Boot запускается в этом потоке — это допустимо, потому что `init()` — синхронная точка до старта UI.

**Отдельная конфигурация `RemembrancerConfig`** (Spring `@Configuration`) — не смешивать с `@SpringBootApplication` в `RemembrancerApplication`, чтобы не смешивать entry point и Spring-конфиг.

`RemembrancerConfig`:

```java
@Configuration
@SpringBootApplication(scanBasePackages = "kavalex.remembrancer")
public class RemembrancerConfig { }
```

Аннотация `@SpringBootApplication` — на конфигурации, не на `Application`.

### 3. `StageReadyEvent` — событие старта UI

**Расположение:** `src/main/java/com/example/remembrancer/ui/StageReadyEvent.java`.

Наследует `ApplicationEvent`, хранит `Stage` и `ConfigurableApplicationContext` (для удобства слушателей).

Публикуется в `RemembrancerApplication.start()`:

```java
context.publishEvent(new StageReadyEvent(primaryStage, context));
```

Слушатель — `MainWindow`, помеченный `@Component` и `@EventListener`. `MainWindow` — Spring-бин, инжектированный через конструктор. Это позволяет использовать все возможности DI Spring при построении окна.

**Обоснование:** событийный подход — стандартный паттерн для интеграции Spring и JavaFX, описан в Spring Boot документации и используется в сообществе.

### 4. `MainWindow` — корневое окно

**Расположение:** `src/main/java/com/example/remembrancer/ui/MainWindow.java`.

**Ответственности:**

1. `@Component` — Spring-бин.
2. `@EventListener` — метод `onStageReady(StageReadyEvent)`, помеченный `@FXML`-независимо.
3. Создать `Scene` с корневой `BorderPane`.
4. Установить `Title`, минимальные размеры, размер по умолчанию (например, 1280×800).
5. Показать окно: `stage.show()`.
6. Установить `stage.setOnCloseRequest(...)` — публикует событие `ApplicationShutdownEvent` (см. §6).

**На этом шаге** `MainWindow` содержит только `BorderPane` с плейсхолдером — например, `Label("Remembrancer")` в центре. Все реальные компоненты (`ChatView`, `TopicTreeView`, `StatusBar`, `OverlayBlocker`) — в последующих шагах.

**Состав `BorderPane` на этом шаге:**

- `center`: пустая область (плейсхолдер).
- `left`, `right`, `top`, `bottom`: `null`.

### 5. Конфигурация JavaFX в `build.gradle.kts`

В шаге `00-01` плагин `org.openjfx.javafxplugin` был подключён, но модули не указаны. На этом шаге — конфигурация:

```kotlin
javafx {
    version = libs.versions.javafx.get()
    modules = listOf(
        "javafx.controls",
        "javafx.fxml",
        "javafx.web"
    )
}
```

- `javafx.controls` — `Stage`, `Scene`, `BorderPane`, `Label`, `Button`, `TextArea`.
- `javafx.fxml` — понадобится позже для `ChatView`, `SettingsView` (если решим использовать FXML).
- `javafx.web` — понадобится для `MarkdownEditorDialog` (live-превью через `WebView`, D-UI-EDITOR).

Версия JavaFX должна соответствовать версии Java (25). Проверить доступность релиза JavaFX 25 на момент старта; если 25 ещё не вышел — использовать последнюю доступную (например, 24) с фиксацией решения в `ralph/DECISIONS.md`.

**Ресурсы FXML** (если используются) — в `src/main/resources/fxml/`. На этом шаге FXML-файлы не создаются; `MainWindow` строится программно.

### 6. Завершение приложения

**Требование:** при закрытии окна — корректное завершение Spring-контекста и JavaFX-платформы.

**Порядок:**

1. Пользователь закрывает окно (`stage.setOnCloseRequest`).
2. `MainWindow` публикует `ApplicationShutdownEvent` (application event).
3. Слушатель события (например, `ShutdownService` — на этом шаге может быть пустым) выполняет финальные действия:
   - закрытие сессии с `end_reason=shutdown` (Phase 1);
   - ожидание завершения writer-pool (Phase 0, шаг `00-05`);
   - очистка временных файлов (позже).
4. После завершения финальных действий — `context.close()` (в `Application.stop()`).
5. JavaFX-платформа завершается автоматически, так как последняя `Stage` закрыта.

**На этом шаге:** `ApplicationShutdownEvent` может быть пустым событием без слушателей. Слушатели появятся в последующих шагах.

**Важно:** `Application.stop()` вызывается JavaFX-платформой автоматически при `Platform.exit()` или при закрытии последней `Stage`. Вызывать `Platform.exit()` из `stop()` — ошибка (рекурсия). Вызывать `System.exit()` — не нужно.

**Корректность:** после закрытия окна процесс должен завершиться в течение ~1 секунды. Если этого не происходит — есть незакрытые non-daemon threads (например, HikariCP, ONNX Runtime, Whisper). На этом шаге они ещё не подключены, поэтому проблема не проявится; она появится в `00-05` (writer-pool) и должна решаться там.

### 7. Минимальный `ChatClient` bean (проверка конфигурации Spring AI)

**Цель:** проверить, что Spring AI подключён и бин `ChatClient` создаётся, **без реального подключения к LLM**.

**Решение:**

Создать `ChatClientConfig` (`@Configuration`) с одним бин-методом `ChatClient dialogChatClient(ChatModel model)`. `ChatModel` — интерфейс Spring AI; провайдер (Ollama, OpenAI, Anthropic) определяется `application.yml` и автоконфигурацией Spring AI.

**Но:** `application.yml` — шаг `00-06`. На этом шаге `ChatModel` ещё не сконфигурирован.

**Вариант А.** Не создавать `ChatClient` на этом шаге. Добавить только аннотацию `spring.ai.chat.client.enabled=false` (см. `ARCHITECTURE §4`) в будущий `application.yml`.

**Вариант Б.** Создать `ChatClientConfig` со `ChatClient.Builder`, но не активировать.

**Решение:** вариант А. На `00-02` — только `RemembrancerConfig` с `@SpringBootApplication`. `ChatClientConfig` — шаг `00-06`.

**Проверка:** после `00-02` приложение стартует без ошибок, даже если `application.yml` отсутствует (используются дефолты Spring Boot). Никаких LLM-вызовов не происходит.

### 8. Проверка запуска

```bash
./gradlew run
```

Ожидаемый результат:

- Открывается пустое окно `MainWindow` размером 1280×800.
- В заголовке — `Remembrancer` (плейсхолдер; i18n — шаг `00-06`).
- В центре — текст-плейсхолдер.
- При закрытии окна — процесс завершается в течение ~1 секунды.
- В логах — стандартный Spring Boot banner и сообщение о старте контекста.

**Если возникают ошибки:**

- `ClassNotFoundException: javafx.*` — неправильные модули JavaFX в `build.gradle.kts`.
- `Module not found: javafx.controls` — конфликт JavaFX из toolchain и из плагина. Проверить `foojay-resolver` и версию JavaFX.
- Spring-контекст не стартует — проверить `RemembrancerConfig` и сканирование пакетов.
- Окно не открывается, процесс висит — `init()` бросил исключение до `start()`.

---

## Критерий завершения

1. `./gradlew run` открывает окно `MainWindow`.
2. Spring-контекст успешно инициализируется (в логах — banner и сообщение о старте).
3. Закрытие окна приводит к завершению процесса в течение ~1 секунды.
4. `RemembrancerApplication` — единственная точка входа (`main`).
5. `StageReadyEvent` публикуется и обрабатывается `MainWindow`.
6. `MainWindow` — Spring-бин (`@Component`, `@EventListener`).
7. JavaFX-модули (`controls`, `fxml`, `web`) подключены в `build.gradle.kts`.
8. Реальный LLM не вызывается — нет `ChatModel` и `ChatClient`.
9. Никаких ресурсов (SQLite, Flyway, ONNX) не инициализируется.

---

## Что НЕ делается

- **Не создаётся** `application.yml` — шаг `00-06`.
- **Не создаётся** `ChatModel` и `ChatClient` — шаг `00-06`.
- **Не создаётся** splash screen и pre-flight — шаг `00-06`.
- **Не создаются** `ChatView`, `TopicTreeView`, `StatusBar`, `OverlayBlocker`, `CommandHandler` — Phase 1+.
- **Не создаются** ресурсы i18n (`messages_*.properties`) — шаг `00-06`.
- **Не подключается** SQLite — шаг `00-03`.
- **Не подключается** Flyway — шаг `00-04`.
- **Не создаётся** writer-pool и `ConcurrencyGuard` — шаг `00-05`.
- **Не создаются** репозитории, сервисы, задачи — Phase 1+.
- **Не настраивается** `Platform.runLater` для фоновых потоков — появится вместе с фоновыми задачами.
- **Не добавляется** FXML — `MainWindow` строится программно.

---

## Примечания и риски

**Риск 1. JavaFX 25.** На момент старта Phase 0 релиз JavaFX 25 может отсутствовать. Решение: использовать последний доступный (24 или ниже) с фиксацией в `ralph/DECISIONS.md`. Обновление — при выходе 25.

**Риск 2. Spring Boot 4.x и JavaFX 25.** Spring Boot 4.x может требовать Java 25+, но не гарантировать совместимость с JavaFX 25 «из коробки». Плагин `org.openjfx.javafxplugin` решает большинство проблем, но возможны конфликты classpath. Если возникнут — использовать JPMS-модули (`module-info.java`). На `00-02` модульная система не вводится; вводится только при необходимости.

**Риск 3. Два application context.** Если случайно создать `@SpringBootApplication` и на `RemembrancerApplication`, и на `RemembrancerConfig` — получится два контекста. Правило: `@SpringBootApplication` — **только** на `RemembrancerConfig`. `RemembrancerApplication` не аннотирован Spring-аннотациями.

**Риск 4. Событие StageReadyEvent.** Если `MainWindow` не подписан или `@EventListener` не сработал из-за порядка создания бинов — окно не откроется. Проверить, что `MainWindow` — `@Component` и что `@EventListener` вызван **до** `start()` (порядок: `init()` создаёт контекст → все бины создаются → `start()` публикует событие).

**Риск 5. Освобождение ресурсов.** На этом шаге ресурсов нет, но `context.close()` уже должен вызываться в `stop()`. Иначе в последующих шагах (HikariCP, ONNX, Whisper) процесс будет висеть. Проверять: после закрытия окна — `ps aux | grep remembrancer` не должен показывать процесс.

**Риск 6. macOS и JavaFX.** На macOS JavaFX требует `-XstartOnFirstThread` для корректной работы в некоторых конфигурациях. Плагин `org.openjfx.javafxplugin` и `jpackage` решают проблему; при запуске через `./gradlew run` — может потребоваться явная настройка `applicationDefaultJvmArgs` в `build.gradle.kts`. Проверить на целевой платформе.

**Spike (шаг `00-08`) не затрагивается** — здесь не проверяются внешние зависимости; проверяется интеграция Spring Boot и JavaFX.

---

## Связанные шаги

- **Предыдущий:** `00-01-gradle.md` — Gradle-каркас.
- **Следующий:** `00-03-sqlite-vec.md` — SQLite + `sqlite-vec`.
- **Разблокирует:** `00-03` … `00-07`, а также все JavaFX-компоненты в Phase 1+.