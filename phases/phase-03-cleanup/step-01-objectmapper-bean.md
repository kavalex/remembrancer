# Шаг 03-01 (cleanup): `ObjectMapper` — бин вместо `new`

## Мета

| | |
|---|---|
| **Шаг** | 03-01 (cleanup) |
| **Фаза** | 03 — Cleanup |
| **Сложность** | низкая |
| **Обязательность** | обязательный |
| **Зависит от** | — |
| **Разблокирует** | 03-02 (cleanup) |

## Цель

Убрать два собственных статических `ObjectMapper` из `services/SessionArchiveService` и `web/OllamaTagsClient` и инжектить один настроенный экземпляр. Согласно [`docs/ENGINEERING.md`](../../docs/ENGINEERING.md) §3.2 и §3.5: инфраструктурный объект, разделяемый несколькими бинами, объявляется бином, а не создаётся в каждом классе.

Проблема была не только в дублировании: `new ObjectMapper()` по умолчанию не знает о настройках приложения (регистрация модулей, стратегия имён, формат дат). Любая попытка изменить сериализацию централизованно натыкалась бы на два независимых экземпляра.

## Что уже сделано

- Создан `src/main/java/kavalex/remembrancer/config/JacksonConfig.java`:

```java
@Configuration
public class JacksonConfig {

    @Bean
    public ObjectMapper objectMapper() {
        return new ObjectMapper();
    }
}
```

Javadoc класса объясняет, почему бин объявлен явно: это JavaFX-десктоп без `spring-boot-starter-web`, поэтому `JacksonAutoConfiguration` (часть веб-автоконфигурации) `ObjectMapper` не регистрирует.

- `services/SessionArchiveService`: удалено поле `private static final ObjectMapper MAPPER = new ObjectMapper();`, добавлено `private final ObjectMapper objectMapper;` (через `@RequiredArgsConstructor`); оба места записи используют `objectMapper.writeValueAsBytes(...)`.
- `web/OllamaTagsClient`: удалено поле `private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();`, добавлено `private final ObjectMapper objectMapper;`; чтение ответа — `objectMapper.readTree(response.body())`.
- Проверено: в `application.yml` исключены только `JdbcChatMemoryRepositoryAutoConfiguration` и `DataSourceAutoConfiguration`, `JacksonAutoConfiguration` не отключена; ручных `new SessionArchiveService(...)` / `new OllamaTagsClient(...)` в проекте нет.

## Задачи

1. Убедиться, что `spring.autoconfigure.exclude` не содержит `JacksonAutoConfiguration`.
2. Объявить бин `ObjectMapper` в `config/JacksonConfig`, если автоконфигурация его не даёт (десктоп без web-слоя).
3. Заменить статические поля на `private final ObjectMapper` в обоих классах.
4. Прогнать `./gradlew build`.

## Критерий завершения

- `grep -rn "new ObjectMapper()" src/main` даёт единственное вхождение — внутри `JacksonConfig`.
- Оба класса получают `ObjectMapper` через конструктор (`@RequiredArgsConstructor`).
- `./gradlew build` зелёный, включая IT сессий и `OllamaTagsClient`.
