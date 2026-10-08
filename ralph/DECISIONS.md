# Ralph Loop: DECISIONS.md

Файл для описания отклонений от плана: если агенту нужно изменить файл,
не указанный в шаге, принять архитектурное решение, не описанное
в документации, пропустить опциональный шаг или отложить обязательный.

**Важно:** это НЕ основной `DECISIONS.md` в корне репозитория. Основной
`DECISIONS.md` фиксирует решения, принятые при актуализации документации.
Этот файл — лог отклонений Ralph loop от `phases/INDEX.md` во время
реализации.

## Формат записи

```markdown
## <phase>/<step> — <краткое описание>

**Дата:** <ISO-8601>
**Тип:** deviated | skipped-optional | deferred | additional-file | architectural
**Причина:** ...
**Что изменено:** ...
**Альтернативы:** ...
```

## Записи

## 00/02 — временное отключение datasource и Flyway в application.yml

**Дата:** 2026-10-08T14:45:00+03:00
**Тип:** additional-file
**Причина:** `application.yml` создан Spring Initializr в шаге `00-01` и содержит
`spring.datasource.*`. На шаге `00-02` действует критерий завершения №9:
«Никаких ресурсов (SQLite, Flyway, ONNX) не инициализируется». Проверено запуском
теста: с datasource + `spring-boot-starter-flyway` автоконфигурация Flyway выполняется
при старте контекста (`Database: jdbc:sqlite:...`, `No migrations found`,
`Schema "main" is up to date`, создаётся `flyway_schema_history`), а пул Hikari
открывает соединение с SQLite. Это противоречит шагу (`SQLite` — `00-03`,
`Flyway` — `00-04`; `application.yml` — `00-06`).
**Что изменено:** в `application.yml`:
1. `spring.autoconfigure.exclude` — исключён `JdbcChatMemoryRepositoryAutoConfiguration`
   (при создании бина `jdbcChatMemoryRepository` метод `JdbcChatMemoryRepositoryDialect.from(DataSource)`
   вызывает `JdbcUtils.extractDatabaseMetaData` → открывает соединение с SQLite при старте;
   fallback `InMemoryChatMemoryRepository` из `ChatMemoryAutoConfiguration` подхватывается автоматически).
2. `spring.ai.model.chat: none` — `OllamaChatAutoConfiguration` (`@ConditionalOnProperty(
   spring.ai.model.chat=ollama, matchIfMissing=true)`) перестаёт создавать бин `ChatModel`
   (критерий №8: «нет ChatModel и ChatClient»). Снимается в `00-06`.
3. `spring.sql.init.mode: never` — схема только через Flyway.
4. `spring.flyway.enabled: false` — включается в `00-04`.
5. Блок `spring.datasource.*` оставлен: без него Spring Boot 4.1 падает
   (HikariCP в classpath ⇒ `PooledDataSourceCondition` матчится и без url,
   «Failed to determine a suitable driver class» — проверено запуском).
   Пул Hikari ленивый: без запроса соединения файл SQLite не открывается.
**Альтернативы:** исключить `DataSourceAutoConfiguration` (падает ветка
`jdbcChatMemoryRepository` → нужны ещё исключения; сложнее откатывать); удалить
`application.yml` (Boot 4.1 всё равно упадёт без url при Hikari в classpath);
удалить Hikari из зависимостей (нужен с `00-03`).
**Восстановление:** исключение chat-memory-jdbc — в `01-01`; `spring.ai.model.chat` —
в `00-06`; `spring.flyway.enabled` — в `00-04`.
