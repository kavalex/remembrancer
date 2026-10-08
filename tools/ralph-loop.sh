#!/usr/bin/env bash
# ralph-loop.sh — Ralph Loop для Remembrancer через `opencode run`
# Запуск: ./tools/ralph-loop.sh  (из корня проекта)
#
# Промпт:    ralph/PROMPT.md
# Состояние: ralph/STATE.md (читает агент)
# Лог:       ralph-loop.log
#
# Переменные окружения:
#   MAX_ITERATIONS  — лимит итераций (по умолчанию 50)
#   SLEEP_BETWEEN   — пауза между итерациями, сек (по умолчанию 3)
#   OPENCODE_MODEL  — модель, формат provider/model#variant
#   DEBUG           — 1 → передавать --print-logs в opencode run

set -uo pipefail

readonly PROMPT_FILE="ralph/PROMPT.md"
readonly MAX_ITERATIONS="${MAX_ITERATIONS:-50}"
readonly SLEEP_BETWEEN="${SLEEP_BETWEEN:-3}"
readonly LOG_FILE="${LOG_FILE:-ralph-loop.log}"

[[ -f "$PROMPT_FILE" ]] || { echo "Ошибка: $PROMPT_FILE не найден. Запускайте из корня проекта." >&2; exit 1; }
command -v jq       >/dev/null || { echo "Ошибка: jq не установлен (brew install jq)." >&2; exit 1; }
command -v opencode >/dev/null || { echo "Ошибка: opencode не найден в PATH." >&2; exit 1; }

: > "$LOG_FILE"
log() { echo "$*" | tee -a "$LOG_FILE"; }

# Собираем аргументы для opencode run.
OC_ARGS=(run --format json --auto)
[[ -n "${OPENCODE_MODEL:-}" ]] && OC_ARGS+=(--model "$OPENCODE_MODEL")
[[ "${DEBUG:-0}" == "1" ]] && OC_ARGS+=(--print-logs)

log "=== Ralph Loop запущен ==="
log "Промпт:    $PROMPT_FILE"
log "Итераций:  $MAX_ITERATIONS"
log "Флаги:     ${OC_ARGS[*]}"
log "Лог:       $LOG_FILE"
log ""

for (( i=1; i<=MAX_ITERATIONS; i++ )); do
    log "=================================================="
    log "--- Итерация $i из $MAX_ITERATIONS ---"
    log "=================================================="

    # Промпт — через stdin. Это безопасно для backticks, $, <, > в PROMPT.md.
    # stderr (диагностика, --print-logs) — в лог.
    set +e
    RESPONSE=$(cat "$PROMPT_FILE" | opencode "${OC_ARGS[@]}" 2>>"$LOG_FILE")
    EXIT_CODE=$?
    set -e

    if (( EXIT_CODE != 0 )); then
        log "❌ opencode run завершился с кодом $EXIT_CODE."
        printf '%s\n' "$RESPONSE" | tail -30 | tee -a "$LOG_FILE"
        exit 1
    fi

    # В лог — только сырые JSON-строки (они уже NDJSON).
    printf '%s\n' "$RESPONSE" | grep '^{' >> "$LOG_FILE" || true

    # Фильтруем только строки-объекты; jq ожидает по одному JSON на строку.
    JSON_LINES=$(printf '%s\n' "$RESPONSE" | grep '^{' || true)

    if [[ -z "$JSON_LINES" ]]; then
        log "⚠️  JSON-событий нет. Сырой вывод (первые 20 строк):"
        printf '%s\n' "$RESPONSE" | head -20 | tee -a "$LOG_FILE"
        log "Продолжаем через ${SLEEP_BETWEEN}с..."
        sleep "$SLEEP_BETWEEN"
        continue
    fi

    # Текст ответа ассистента: все события type=="text", поле .part.text.
    RESPONSE_TEXT=$(printf '%s\n' "$JSON_LINES" \
        | jq -r 'select(.type=="text") | .part.text' 2>/dev/null \
        || true)

    # Ошибки: события type=="error".
    ERROR_MSG=$(printf '%s\n' "$JSON_LINES" \
        | jq -r 'select(.type=="error") | .error.data.message' 2>/dev/null \
        | head -1 || true)
    if [[ -n "$ERROR_MSG" ]]; then
        log "❌ Ошибка в событии: $ERROR_MSG"
        exit 1
    fi

    # Маркер завершения: PHASE_DONE (граница фазы), DONE (все шаги), BLOCKED (ручное).
    MARKER=$(printf '%s\n' "$RESPONSE_TEXT" \
        | grep -oE '<promise>(PHASE_DONE|DONE|BLOCKED)</promise>' \
        | head -1 || true)

    if [[ -n "$MARKER" ]]; then
        log "🛑 Найден маркер: $MARKER — останавливаем цикл."
        exit 0
    fi

    log "--- Маркер завершения не найден. Продолжаем. ---"
    sleep "$SLEEP_BETWEEN"
done

log "❌ Достигнут лимит итераций ($MAX_ITERATIONS)."
exit 1