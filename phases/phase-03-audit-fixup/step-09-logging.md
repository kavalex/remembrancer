# Шаг FX-09: Уровни логирования Decision-слоя

> Фаза **phase-03-audit-fixup**, шаг `09`. Ручной запуск.

## Мета

| Поле | Значение |
|---|---|
| Шаг | `FX-09` |
| Фаза | Phase 03 — Audit Fixup |
| Сложность | низкая |
| Обязательность | обязательный |
| Зависит от | `FX-01` (DecisionService в `decision/`), `FX-03` (фасад) |
| Разблокирует | — |

## Цель

Привести логирование Decision-слоя к `ARCHITECTURE §24`: вызовы GLiNER2.5-Decide относятся к **DEBUG**, а не INFO. INFO зарезервирован за событиями уровня сессии/обработки/tool-вызовов; вызовы Decision-инференса происходят на каждом сообщении и не должны засорять INFO-лог.

## Что уже сделано (честное состояние)

`ARCHITECTURE §24` — таблица уровней: INFO = старт/конец сессии, обработка, рефлексия, retry, tool-вызовы, knowledge, retrieval; **DEBUG = вызовы LLM, SQL, GLiNER2.5-Decide**; WARN = только ресурсы; ERROR = функциональные сбои/таймауты/ошибки парсинга.

В `decision/DecisionService` (после `FX-01`) успешные исходы логируются на **INFO**:
- `choose()` — `log.info(...)` с округлёнными вероятностями;
- `score()` — `log.info(...)` со значением уверенности;
- `noul()` — `log.info(...)` с вердиктом;
- `infer()` — уже `log.debug(...)` с latency.

Дополнительно: `TopicRouter` (после `FX-02` в `services`) логирует результат маршрутизации на INFO — это **продуктовое** событие (выбор темы), его уровень стоит пересмотреть отдельно: если считать маршрутизацию частью обработки сообщения — INFO допустим; если это «вызов Decision» — DEBUG.

## Задачи

1. **`decision/DecisionService`**: понизить `choose()`, `score()`, `noul()` с `log.info` до `log.debug`. Сохранить формат сообщений и `Locale.ROOT`-округление. Исключения — по-прежнему на уровне вызывающего (`ChatController`/`GuardrailService`), ERROR.
2. **`services/TopicRouter`**: решить и зафиксировать уровень лога маршрутизации. Рекомендация: INFO **оставить только для итогового решения** (`AutoAssign`/`KeepExisting`/число опций `NeedsSelection`), т.к. это продуктовое событие уровня обработки сообщения (`§24` INFO=обработка). Детали вероятностей — на DEBUG.
3. **Проверить `GuardrailService` (`FX-03`)**: лог вердикта guardrail и низкой уверенности — не INFO-«шум». Рекомендация: вердикт DENY — `log.info` (значимое событие), ALLOW — `log.debug`; низкая уверенность — `log.debug` (в UI уже есть пометка).
4. **Ничего не логировать на INFO в горячем пути инференса** (каждое сообщение ×2 вызова: Noul + Score).
5. **Регресс**: `./gradlew build`; тесты логирование не проверяют — убедиться, что ни один тест не ассертит сообщения логов Decision-слоя (иначе обновить).

## Ссылки

- `ARCHITECTURE.md §24` (таблица уровней логирования; GLiNER2.5-Decide → DEBUG).
- `ENGINEERING.md §3.6` (логирование только через SLF4J/`@Slf4j`).
- `decision/DecisionService.java`, `services/TopicRouter.java`, `services/GuardrailService.java`.

## Критерий завершения

1. `./gradlew build` зелёный.
2. `DecisionService.choose/score/noul` логируют на DEBUG.
3. Уровни `TopicRouter` и `GuardrailService` соответствуют принятому решению и записаны в `ralph/DECISIONS.md` (при необходимости).
4. INFO-лог не содержит построчных записей на каждый вызов Decision-инференса.

## Что НЕ делается

- Изменение формата лога (`timestamp | level | task | message`) — отдельная инфраструктура.
- Настройка `logback`-уровней/аппендеров.
- Логирование в `DecisionModel`/`DecisionTokenizer` (там только lifecycle-события — INFO уместен).

## Выполнено (журнал)

- `decision/DecisionService.java`: `choose()`, `score()`, `noul()` понижены `log.info` → `log.debug` (формат сообщений и `Locale.ROOT`-округление сохранены); `infer()` уже был `debug`.
- `services/TopicRouter.java`: горячий путь вероятностей вынесен на `log.debug`; на `log.info` оставлено только продуктовое решение — `«авто-выбор темы {id}»` и `«нужен выбор темы, кандидатов показано={n}»` (без чисел вероятности).
- `services/GuardrailService.java`: `isAllowed` — `DENY` логируется `log.info` (значимое событие), `ALLOW` — `log.debug`; `isLowConfidence` — `log.debug`.
- Проверено: ни один тест не ассертит сообщения логов Decision-слоя (`grep` по `ListAppender`/текстам логов в `src/test` — нет совпадений).
- Верификация: `./gradlew build` зелёный; итог `tests=205 skipped=9 failures=0 errors=0`.
