# Шаг 04-05: тесты и документация эмбеддинг-роутера

## Мета

| | |
|---|---|
| **Шаг** | 04-05 |
| **Фаза** | 04 — Embedding Router тем |
| **Сложность** | средняя |
| **Обязательность** | обязательный |
| **Зависит от** | 04-04 |
| **Разблокирует** | — |

## Цель

Закрыть фазу тестами роутера и привести документацию в соответствие с кодом.

`TopicRouter` — единственное место, где решение принимается по числовому порогу, и единственное, где эмбеддинг-модель вызывается до генерации. Без прямых тестов на ветвление (авто/список/все/одна тема/пустое сообщение) пороги будут «настроены» правкой кода, а не проверены.

## Что уже сделано

- `TopicRouterTest` переписан в `phase-03-refocus` под поведение без GLiNER (7 тестов).
- `CosineSimilarityTest`, `TopicEmbeddingServiceTest`, `TopicEmbeddingServiceIT` появляются в 04-02/04-03.

## Задачи

### Тесты `TopicRouterTest` (переписать)

Моки: `TopicRepository`, `TopicEmbeddingService`, `EmbeddingService`, `RemembrancerProperties` (через `TestProperties`).

1. `route_existingTopic_keepsIt` — тема задана → `KeepExisting`, модель не вызывается.
2. `route_singleActiveTopic_assignsWithoutModel` — одна тема → `AutoAssign`, модель не вызывается.
3. `route_highSimilarity_autoAssigns` — similarity выше `autoThreshold` → `AutoAssign` с верными `topicId`/`similarity`.
4. `route_similarityAtAutoThreshold_listsInstead` — граница: строгое `>`; при равенстве — `NeedsSelection` (зафиксировать строгость, чтобы правка `>` → `>=` ломала тест).
5. `route_mediumSimilarity_shortListsAboveListThreshold` — отдаются только темы с `>= listThreshold`, в порядке убывания.
6. `route_shortListIsCappedByMaxCandidates` — 5 тем выше порога, `maxCandidates=3` → 3 кнопки.
7. `route_noTopicAboveListThreshold_listsAllActive` — пользователь не остаётся без выбора.
8. `route_blankMessage_listsActiveWithoutModel`.
9. `route_noActiveTopics_returnsEmptySelection` — `WARN`, пустой список.
10. `route_ties_areOrderedByDisplayName` — детерминированный порядок.
11. `route_embeddingFailure_propagates` — исключение модели не проглатывается (D-FAIL-FAST).

### Тесты `TopicPresenterTest` (дополнить)

- `autoAssign_assignsTopicAndRefreshesTree` — `AutoAssign` назначает тему и обновляет заголовок без диалога выбора.

### Тесты `ChatControllerTest` (поправить)

- `send_firstMessage_callsRouterWithTextAndCurrentTopic` — проверка новой сигнатуры `route(text, currentTopicId)`.

### Документация

- `docs/ARCHITECTURE.md` §11: строка 1 таблицы — эмбеддинги как действующий механизм (убрать «Phase 4»); описать пороги и короткий список; пороги в таблице свойств.
- `docs/ROADMAP.md`: Phase 4 — эмбеддинг-роутер тем в объёме задачи; отметить, что GLiNER-точка решения закрыта.
- `docs/WORKFLOWS.md` WF-6: авто-выбор по эмбеддингам как действующий шаг, список — как fallback.
- `docs/REQUIREMENTS.md`: FR-G-02 / FR-G-07 — снять формулировку «Phase 4», описать пороги и поведение при сбое.
- `docs/DATA_MODEL.md`: `topics.embedding` — кэш заполняется `TopicEmbeddingService`.
- `docs/GLOSSARY.md`: термин «embedding-router».
- `docs/DECISIONS.md`: новый D-record `D-TOPIC-ROUTER-EMBEDDINGS` (пороги, кэш в `topics.embedding`, отказ от `vec0` для тем).
- `docs/INDEX.md`: Phase 4 — строка о роутере тем.
- `ralph/DECISIONS.md`: запись `phase-04/embedding-router` с фактическими similarity, полученными в п. 6 шага 04-04.

## Критерий завершения

- Все перечисленные тесты есть и проходят.
- `./gradlew build` зелёный, включая ArchUnit.
- В документации нет утверждений, расходящихся с кодом (`INDEX` помечает фазу как завершённую только после этого).
- Фактические значения similarity из ручного прогона зафиксированы в `ralph/DECISIONS.md`.
