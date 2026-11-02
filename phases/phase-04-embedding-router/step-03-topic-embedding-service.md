# Шаг 04-03: эмбеддинги тем — ленивый расчёт и кэш

## Мета

| | |
|---|---|
| **Шаг** | 04-03 |
| **Фаза** | 04 — Embedding Router тем |
| **Сложность** | средняя |
| **Обязательность** | обязательный |
| **Зависит от** | 04-01 |
| **Разблокирует** | 04-04 |

## Цель

Считать и кэшировать эмбеддинги тем в колонке `topics.embedding`, чтобы роутер мог сравнивать первое сообщение с темами без вызова модели на каждое сообщение.

Колонка существует с Phase 0 и описана как «кэш эмбеддинга темы для greeting-router» (`DATA_MODEL` §3.1). `TopicRepository.updateEmbedding` / `findEmbedding` реализованы в 03-04, но никем не вызываются. Этап закрывает кэш: считаем один раз, читаем на каждом сообщении.

Расчёт идёт через `EmbeddingService.embed` — тот же `nomic-embed-text`, что у саммари (`D-EMBEDDINGS-LOCAL-ONLY`, 768). Отдельная модель для тем не вводится: это второй артефакт, вторая точка отказа и второй вектор в чужом пространстве.

## Что уже сделано

- `TopicRepository.updateEmbedding(String topicId, byte[] embedding)` и `Optional<byte[]> findEmbedding(String topicId)` — есть (03-04).
- `EmbeddingService.embed(String)` — есть, валидирует 768 и падает fail-fast.
- `topics.embedding BLOB` — в схеме Flyway, менять не нужно.

## Задачи

1. Создать `services/TopicEmbeddingService` (`@Service`, `@Slf4j`, `@RequiredArgsConstructor`).
   Зависимости: `TopicRepository`, `EmbeddingService`, `ConcurrencyGuard`, `TransactionTemplate`.
2. Метод `float[] ensureEmbedding(TopicRow topic)`:
   - читает `findEmbedding(topicId)`; если есть — декодирует `VectorCodec.toVector` и возвращает;
   - иначе строит текст для эмбеддинга: `displayName` + (при наличии) `description`, разделитель — `"\n"` (описание содержит пояснение, которое помогает различить близкие темы);
   - считает `embeddingService.embed(text)`, пишет через `concurrencyGuard.withWriteLock(() -> transactionTemplate.execute(...))` и возвращает вектор.
3. Идемпотентность: повторный вызов для той же темы не должен снова обращаться к модели. Проверять кэш дважды — до и внутри write-lock (double-checked): между чтением и записью тему мог заполнить другой поток.
4. Ошибка модели не кэшируется и не подменяется нулевым вектором — исключение уходит наружу (`D-FAIL-FAST`).
5. Метод `Map<String, float[]> embeddingsFor(List<TopicRow> topics)` — пакетная форма для роутера: одна транзакция на все недостающие темы, а не на каждую.
6. Тесты `TopicEmbeddingServiceTest` (Mockito, без Spring):
   - кэш попадает → модель не вызывается;
   - кэша нет → модель вызывается один раз, `updateEmbedding` вызван с BLOB правильной длины;
   - второй вызов → модель больше не вызывается;
   - текст эмбеддинга содержит имя и описание;
   - ошибка модели → исключение наружу, `updateEmbedding` не вызван.
7. IT `TopicEmbeddingServiceIT` (реальная SQLite + замоканный `EmbeddingModel`): round-trip через `topics.embedding`.

## Критерий завершения

- Повторный расчёт для той же темы не вызывает модель.
- Текст для эмбеддинга строится единообразно (одна приватная функция, не разбросано по вызовам).
- Ошибка эмбеддинга не оставляет в БД «полузаписанный» вектор.
- `./gradlew build` зелёный.
