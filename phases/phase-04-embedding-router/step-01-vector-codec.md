# Шаг 04-01: `VectorCodec` — общий кодек `float[]` ↔ `byte[]`

## Мета

| | |
|---|---|
| **Шаг** | 04-01 |
| **Фаза** | 04 — Embedding Router тем |
| **Сложность** | низкая |
| **Обязательность** | обязательный |
| **Зависит от** | фаза 03 (завершена) |
| **Разблокирует** | 04-02, 04-03 |

## Цель

Вынести преобразование вектора в BLOB и обратно из `JdbcEmbeddingRepository` в отдельный класс, чтобы чтением `topics.embedding` мог пользоваться и роутер тем.

Сейчас `vecToBlob` — `static`-метод внутри JDBC-репозитория, а обратного преобразования нет вообще: никто ещё не читал вектор из БД. Как только появляется чтение (этап 04-03), `storage/JdbcEmbeddingRepository` не должен становиться владельцем математики ни по смыслу (репозиторий отвечает за SQL), ни по слою: `services/TopicRouter` не может зависеть от внутренностей JDBC-адаптера.

Формат обязан совпадать с тем, что пишет `vec0`: little-endian `float`, 4 байта на компоненту, 3072 байта на вектор 768 (ARCHITECTURE §vec, `D-VEC-EMBEDDINGS-ONE-TABLE`). Расхождение в порядке байт даст «похожие» векторы с мусорными расстояниями — ошибка, которую легко не заметить.

## Что уже сделано

Ничего. Существующий код:

```java
// storage/JdbcEmbeddingRepository
static byte[] vecToBlob(float[] v) { ... ByteOrder.LITTLE_ENDIAN ... }
```

## Задачи

1. Создать `storage/VectorCodec` — `final` класс, приватный конструктор, константы `VECTOR_SIZE = 768`, `FLOAT_BYTES = 4`.
2. Методы:
   - `static byte[] toBytes(float[] v)` — валидация `null` и длины, `IllegalArgumentException` с текущим текстом сообщения;
   - `static float[] toVector(byte[] blob)` — валидация длины `FLOAT_BYTES * VECTOR_SIZE` (`IllegalStateException`: повреждённая БД — это не ошибка вызывающего кода), `ByteBuffer.wrap(...).order(LITTLE_ENDIAN)`.
3. `JdbcEmbeddingRepository.vecToBlob` заменить делегированием `VectorCodec.toBytes` (метод остаётся package-private, чтобы не ломать существующий тест; либо удалить его и поправить тест — предпочтительно второе).
4. Round-trip тест `vectorCodec_roundTrip_preservesValues`, включая значения `0.0f`, `-0.0f`, `Float.NaN`, `±∞` и очень малые denormal — BLOB не должен их искажать.
5. Тест на неверную длину BLOB (`toVector(new byte[10])` → `IllegalStateException`).

## Критерий завершения

- `storage/VectorCodec` — единственное место преобразования в проекте.
- Round-trip сохраняет битовую точность для всех `float`.
- `./gradlew build` зелёный; `EmbeddingRepository`-тесты проходят без изменения формата BLOB.
