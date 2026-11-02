# Шаг 03-01: Детерминированный guardrail на правилах

## Мета

| | |
|---|---|
| **Шаг** | 03-01 (refocus) |
| **Фаза** | 03 — Refocus |
| **Сложность** | M |
| **Обязательность** | Обязателен |
| **Зависит от** | — |
| **Разблокирует** | 03-02, 03-03, 03-04 |

## Цель

Ввести первый рубеж input guardrails как advisor внутри цепочки `ChatClient`: он ловит то, что не требует модели (пустой ввод, превышение длины, стоп-фразы), и **прерывает** вызов до провайдера, не тратя токены и не создавая подписку, которую потом пришлось бы отменять.

## Что уже сделано

Реализовано:

- `llm/GuardrailDeniedException` — `RuntimeException` с полем `Reason` (`RULE`, `JUDGE`) и конструктором `(Reason, String message)`.
- `llm/RulesGuardAdvisor` — `@Slf4j @Component @RequiredArgsConstructor implements CallAdvisor, StreamAdvisor`; `ORDER = Ordered.HIGHEST_PRECEDENCE + 100`, `NAME = "RulesGuardAdvisor"`; проверяет `request.prompt().getUserMessage().getText()` на пустоту, `remembrancer.guardrails.max-length` и `remembrancer.guardrails.denylist` (без учёта регистра, `Locale.ROOT`).
- `RemembrancerProperties.Guardrails(maxLength, denylist)`.

## Задачи

1. **Отказ — исключение, а не синтетический ответ.** `SafeGuardAdvisor` из Spring AI возвращает поддельный `ChatClientResponse`; для нас это неверно: такой ответ выглядел бы как ответ ассистента и мог попасть в персист. Поэтому `GuardrailDeniedException` летит наружу, а UI показывает локализованный `guard.deny`.
2. **Реализовывать `CallAdvisor`/`StreamAdvisor` напрямую.** `BaseAdvisor` не умеет прерывать цепочку (`before` обязан вернуть запрос), а его дефолтный `adviseStream` оборачивает ошибки в `IllegalStateException("Stream processing failed")` — исходная причина отказа теряется.
3. **Порядок снаружи памяти диалога.** `HIGHEST_PRECEDENCE + 100` меньше `MessageChatMemoryAdvisor` (`HIGHEST_PRECEDENCE + 200`), поэтому отклонённая реплика не попадает в историю.
4. **`adviseStream` не бросает, а возвращает `Flux.error`.** Проверка выполняется синхронно, исключение оборачивается в `Flux.error(ex)`, чтобы не ломать контракт реактивной цепочки.
5. **Настройки — в `@ConfigurationProperties`.** Длина и стоп-лист читаются из `remembrancer.guardrails.*`; дефолты (`4000`, пустой список) заданы только в классе свойств, в `application.yml` не дублируются.

## Критерий завершения

- Пустой запрос, превышение длины и стоп-фраза дают `GuardrailDeniedException` с `Reason.RULE`; валидный запрос проходит в `chain.nextCall`.
- В стриме отказ приходит ошибкой, `chain.nextStream` не вызывается.
- `Properties.getGuardrails()` не содержит дублей значений из `application.yml`.
