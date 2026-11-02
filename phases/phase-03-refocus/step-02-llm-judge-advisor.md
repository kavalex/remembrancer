# Шаг 03-02: LLM-судья как второй рубеж guardrails

## Мета

| | |
|---|---|
| **Шаг** | 03-02 (refocus) |
| **Фаза** | 03 — Refocus |
| **Сложность** | M |
| **Обязательность** | Обязателен |
| **Зависит от** | 03-01 |
| **Разблокирует** | 03-03, 03-04 |

## Цель

Добавить второй рубеж input guardrails: смысловые случаи, которые правилами не описать, оценивает отдельная LLM-модель-судья — тоже внутри цепочки `ChatClient`, до вызова модели-собеседника.

## Что уже сделано

Реализовано:

- `llm/JudgeVerdict` — `record(boolean allowed, String reason)` с `@JsonProperty`.
- `llm/JudgeService` — `@slf4j @Service`, конструктор `(@Qualifier("judgeChatClient") ChatClient, PromptLoader)`; промпты читаются один раз при создании бина (`guard`, `confidence`) с inline-фолбэком; методы `judgeInput(String)` → `JudgeVerdict` и `judgeAnswer(String question, String answer)` → `ConfidenceVerdict` через `.call().entity(...)`.
- `llm/LlmJudgeGuardAdvisor` — `@Component @RequiredArgsConstructor implements CallAdvisor, StreamAdvisor`; `ORDER = Ordered.HIGHEST_PRECEDENCE + 150`; уважает `remembrancer.judge.input-guard-enabled`.
- `llm/PromptLoader` — `@Component @RequiredArgsConstructor`, читает `workspace/prompts/<task>.md`, WARN + фолбэк при отсутствии.
- `src/main/resources/prompts-templates/guard.md`, `confidence.md` — правимые системные промпты (D-A3).
- Бин `judgeChatClient` в `llm/ChatClientConfig`: `qwen2.5:7b-instruct`, `temperature = 0.0`, без advisors и без памяти.
- `RemembrancerProperties.Judge(model, temperature, inputGuardEnabled)`.

## Задачи

1. **Отдельный клиент без advisors и памяти.** Иначе вызов судьи рекурсивно проходил бы через собственные guardrails, а его вопрос-ответ попадал бы в историю диалога.
2. **Порядок внутри правил.** `+150` больше `+100` у `RulesGuardAdvisor`, но меньше `+200` у `MessageChatMemoryAdvisor` — судья видит только запросы, прошедшие правила, и тоже снаружи истории.
3. **Структурированный ответ, а не парсинг строк.** `JudgeVerdict` разбирается через `BeanOutputConverter` (`.call().entity(...)`) — схема JSON подставляется автоматически, промпт в `.md` её не содержит.
4. **Fail-fast.** Недоступность модели или невалидный JSON — не «пропускаем на всякий случай», а `IllegalStateException` наружу (D-FAIL-FAST). Тихий пропуск скрыл бы поломку защиты.
5. **Флаг отключения.** `remembrancer.judge.input-guard-enabled=false` полностью убирает второй рубеж, оставляя правила: нужен для офлайн-сценариев и отладки.

## Критерий завершения

- `judgeInput` возвращает типизированный вердикт; `allowed == false` даёт `GuardrailDeniedException` с `Reason.JUDGE` и `reason` из вердикта.
- При `input-guard-enabled=false` судья не вызывается вовсе.
- Сбой судьи пробрасывается наружу, а не превращается в «допустимо».
- Промпт правится в `workspace/prompts/guard.md` без пересборки.
