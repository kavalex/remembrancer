# Шаг 04-06: Синхронизация документации

## Мета

| | |
|---|---|
| **Шаг** | 04-06 (audit-fixup) |
| **Фаза** | Phase 4 — Audit Fixup |
| **Сложность** | низкая |
| **Обязательность** | обязательный |
| **Зависит от** | 04-01…04-05 |
| **Разблокирует** | Phase 5 |

## Цель

Убрать расхождения между документацией и кодом, возникшие за фазы 03–04: устаревшая терминология
схемы `vec_embeddings`, объём `/search`, формулировка I-27, javadoc команд, сигнатура `SearchHit`.

## Правки

1. `docs/ROADMAP.md` §7 — `vec_embeddings` описывается как metadata-колонки `scope`/`entity_id` +
   auxiliary `+model`/`+updated_at` (D-VEC-SCOPE-METADATA) вместо `+scope`/`+entity_id`.
2. `docs/README.md` — строка `/search` уточняет: саммари (RRF), артефакты и знания — Phase 5.
3. `docs/REQUIREMENTS.md` FR-IDX-01 — та же терминология metadata/auxiliary.
4. `docs/INVARIANTS.md` I-27 — формулировка «не создаёт дубликатов **того же содержимого**»,
   реализация через `(session_id, content_hash)` + `superseded_by IS NULL`; согласовано с WF-8 шаг 4.
5. `src/main/java/…/ui/ChatCommandHandler.java` — javadoc класса перечисляет `/reindex` и ссылается
   на шаг 04-06.
6. `phases/phase-04/step-05-search.md` — сигнатура `SearchHit` из 6 компонентов (включая
   `Instant created`) с методом `marker()`; пояснение, почему маркер живёт в record, а не в UI;
   формат даты через `ui/UiFormats`.
7. `ralph/DECISIONS.md` — запись о фазе 04-audit-fixup: находки, классификация (ошибка/задел),
   принятые решения (в т.ч. отвергнутый `@DependsOn`), обоснование дедупа по `content_hash`.
8. `docs/INDEX.md` — критерий фазы 4 уточнён: «клик на теме — список саммари» выполнен.

## Критерий завершения

- `grep -n "+scope" docs/ROADMAP.md docs/REQUIREMENTS.md` → пусто.
- `grep -n "reindex" src/main/java/…/ui/ChatCommandHandler.java` → есть в javadoc класса и в коде.
- `grep -n "Instant created" phases/phase-04/step-05-search.md` → есть.
- `./gradlew build` зелёный.
