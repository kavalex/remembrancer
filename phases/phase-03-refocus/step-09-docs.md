# Шаг 03-09: Синхронизация документации

## Мета

| | |
|---|---|
| **Шаг** | 03-09 (refocus) |
| **Фаза** | 03 — Refocus |
| **Сложность** | M |
| **Обязательность** | Обязателен |
| **Зависит от** | 03-06, 03-07, 03-08 |
| **Разблокирует** | Phase 4 |

## Цель

Убрать GLiNER из нормативных документов и зафиксировать новые решения так, чтобы спецификация не расходилась с кодом (ENGINEERING §9: документ, помеченный ✅, не должен противоречить коду).

## Что уже сделано

- `docs/DECISIONS.md`: пять решений отменены — `D-LAYA-REPLACED`, `D-GLINER-ONNX-SETUP`, `D-GLINER-FP16-EXTERNAL-DATA`, `D-GLINER-PROMPT-CONTRACT`, `D-GLINER-PARALLEL-GUARDRAILS`. Добавлены `D-GLINER-RETIRED` (причина удаления, карта замен, состав удалённого, судьба `onnxruntime`) и `D-GUARDRAILS-IN-CHAIN` (два advisor'а, порядки, прямой `CallAdvisor`/`StreamAdvisor`, `GuardrailDeniedException`, confidence как пост-обработка, почему не параллельно).
- `docs/ARCHITECTURE.md`: таблица §11 переписана (точка 1 → эмбеддинги Phase 4, точка 9 → правила + судья, точка 10 → судья); §11.1 заменён описанием guardrails/confidence; удалён разбор «почему GLiNER, а не Laya»; из §20 убраны `decision/` и `models/decision/`; поправлены таблица моделей, свойства `remembrancer.decision`, таблица отказов, список классов.
- `docs/INVARIANTS.md`: I-44…I-47 переписаны под новые механизмы (guardrails внутри цепочки; отказ не сохраняется как ответ; низкая уверенность не удаляет ответ; судья не проходит через собственные guardrails); в I-24 убран GLiNER из списка критичных проверок.
- `docs/GLOSSARY.md`: разделы `GLiNER2.5-Decide` и `DecisionService` заменены на `Guardrails (input guardrails)`, `ConfidenceService`, `JudgeService`.
- `docs/CONCEPT.md`, `docs/README.md`, `docs/ROADMAP.md`, `docs/INDEX.md`, `docs/WORKFLOWS.md` (WF-6, WF-21), `docs/REQUIREMENTS.md` (FR-D-13, FR-G-02, FR-G-07, FR-JEV-03…08, NFR-L-03, NFR-PF-02, AC-2/AC-3/AC-6), `docs/DATA_MODEL.md`, `docs/ENGINEERING.md` (§1 слои, §2 пакеты, §4 Lombok) — синхронизированы.
- `ralph/DECISIONS.md`: добавлена запись `## refocus/03 — …` (журнал отклонений, append-only).
- `docs/INDEX.md`: шаги 03-01/03-02/03-03/03-05 помечены отменёнными, 03-06 — переписанным; добавлен блокquote со ссылкой на этот каталог.

## Задачи

1. **Различать отмену решения и его пересмотр.** Пять GLiNER-решений не удалены молча: `D-GLINER-RETIRED` явно перечисляет, что отменяет, иначе читатель решит, что они действуют.
2. **Оставить исторические упоминания в спецификациях фаз.** `phases/phase-00/step-08` (spike), `phases/phase-03/step-01..06` — это записи о том, что было спроектировано и измерено; переписывать их задним числом нельзя. Отменённые шаги получают баннер «отменён (D-GLINER-RETIRED)», текст сохраняется.
3. **Инварианты — не список пожеланий.** I-44…I-47 переписаны под то, что реально проверяется тестами; ссылки на исчезнувшие классы убраны.
4. **Свойства в документации — по факту.** Вместо одной секции `remembrancer.decision` описаны три: `remembrancer.guardrails`, `remembrancer.judge`, `remembrancer.confidence`.
5. **Phase 19 не забыта.** В `ROADMAP` явно записано, что `spring-ai-starter-tool-search-advisor` удалён в cleanup-фазе и должен вернуться в Phase 19, где он впервые нужен.

## Критерий завершения

- `grep -ri gliner docs/` даёт только исторические ссылки внутри `D-GLINER-RETIRED`/`D-GUARDRAILS-IN-CHAIN` и записей журнала.
- В `docs/` нет `remembrancer.decision`, `DecisionService`, `AutoAssign`.
- `docs/INDEX.md` не помечает отменённые шаги как ✅.
