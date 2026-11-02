# Шаг 04-04: `TopicRouter` — короткий список по cosine и авто-выбор

## Мета

| | |
|---|---|
| **Шаг** | 04-04 |
| **Фаза** | 04 — Embedding Router тем |
| **Сложность** | высокая |
| **Обязательность** | обязательный |
| **Зависит от** | 04-02, 04-03 |
| **Разблокирует** | 04-05 |

## Цель

Вернуть авто-выбор темы в `TopicRouter`, но на эмбеддингах: сравнить первое сообщение сессии с темами по косинусу, при уверенном совпадении назначить тему, иначе показать не весь список, а короткий (не более трёх кандидатов).

Логика порогов переносится из удалённого `DecisionService.choose` без изменений по смыслу: `AutoAssign` при `similarity > threshold-auto`, иначе `NeedsSelection` из тем с `similarity >= threshold-list` (но не более `max-candidates`), иначе все активные (пользователь не должен остаться без выбора из-за строгого порога).

Важное отличие от GLiNER: similarity — величина порядка 0.6–0.9 у близких текстов, и её распределение зависит от модели эмбеддингов. Порги по умолчанию подбираются эмпирически (см. п. 6) и живут в одном месте — `RemembrancerProperties`.

## Что уже сделано

Текущее состояние (после `D-GLINER-RETIRED`):

```java
public TopicDecision route(String currentTopicId) {
    if (currentTopicId != null && !currentTopicId.isBlank()) return new TopicDecision.KeepExisting(currentTopicId);
    List<TopicRow> active = topicRepository.findActive();
    if (active.isEmpty()) { log.warn(...); return new TopicDecision.NeedsSelection(List.of()); }
    return new TopicDecision.NeedsSelection(active.stream().map(...).toList());
}
```

`TopicDecision.AutoAssign(topicId, displayName, probability)` удалён вместе с GLiNER — его нужно вернуть (поле `probability` переименовать в `similarity`: это косинус, а не вероятность softmax; UI его не показывает, но имя обязано не врать).

## Задачи

1. `RemembrancerProperties`: добавить вложенный `record TopicRouter(double autoThreshold, double listThreshold, int maxCandidates)` с `@DefaultValue` (предлагаемые стартовые значения: `0.82`, `0.72`, `3`) и Javadoc, что значения подлежат эмпирической проверке. Удалить неиспользуемые пороги, если они остались от предыдущей итерации.
2. `services/TopicDecision`: вернуть `AutoAssign(String topicId, String displayName, double similarity)`.
3. `services/TopicRouter`:
   - зависимости: `TopicRepository`, `TopicEmbeddingService`, `EmbeddingService`, `RemembrancerProperties`;
   - сигнатура `TopicDecision route(String firstMessage, String currentTopicId)` — сообщение нужно только при отсутствии темы;
   - валидация входа: `firstMessage` пустой/`null` → `NeedsSelection(activeTopics)`, без вызова модели (не тратим эмбеддинг на пустую строку);
   - `active.size() == 1` → `AutoAssign` без вызова модели: одна тема не требует выбора (это и экономия, и предсказуемость);
   - иначе: `embeddingService.embed(firstMessage)`, `topicEmbeddingService.embeddingsFor(active)`, косинус по каждой теме, сортировка по убыванию (стабильная: при равенстве — по `displayName`, чтобы порядок кнопок не «прыгал» между сообщениями);
   - `best.similarity > autoThreshold` → `AutoAssign`; иначе `NeedsSelection(top N с similarity >= listThreshold, не более maxCandidates)`; если таких нет — все активные.
4. Логирование — `DEBUG` на решение (лучшая тема, similarity, порог) и на ветку «список целиком»; `WARN` только при пустой таблице тем. `INFO` не используется (это рутинная операция на каждое первое сообщение, `ENGINEERING` §3.6).
5. `TopicRouter` не должен зависеть от `llm` и от `storage` напрямую — только `TopicRepository` (порт) и сервисы.
6. После реализации прогнать вручную на реальных темах из `application.yml`: 3–5 фраз на тему из `topics.defaults`, зафиксировать фактические similarity в `ralph/DECISIONS.md` и при необходимости скорректировать дефолты порогов.
7. Обновить `ui/ChatController.routeTopic`: вызов становится `topicRouter.route(text, sessionService.currentTopicId())`; обработка `AutoAssign` в `TopicPresenter` — назначить тему так же, как при выборе пользователя (без диалога).
8. Синхронизировать `ARCHITECTURE` §11 (строка 1 таблицы решений), `WORKFLOWS` WF-6, `REQUIREMENTS` FR-G-02/FR-G-07, `GLOSSARY` (термин «embedding-router»), `ROADMAP` (Phase 4).

## Критерий завершения

- Первое сообщение при уверенном совпадении назначает тему без участия пользователя; иначе показывается не более трёх кнопок.
- Порядок кандидатов детерминирован.
- Пустое сообщение и единственная тема не вызывают модель.
- Сбой эмбеддингов → исключение наружу, UI показывает `topic.route.error` (`FR-G-07`, `D-FAIL-FAST`).
- `./gradlew build` зелёный.
