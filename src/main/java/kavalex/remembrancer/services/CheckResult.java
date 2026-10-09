package kavalex.remembrancer.services;

import java.util.List;

/**
 * Агрегат pre-flight проверок (шаг 00-06).
 *
 * @param ok              {@code true}, если нет провалов критичных проверок
 * @param items           все выполненные проверки
 * @param failedCritical  имена критичных проверок со статусом FAIL
 * @param warnings        сообщения warning-проверок
 */
public record CheckResult(
        boolean ok,
        java.util.List<CheckItem> items,
        java.util.List<String> failedCritical,
        java.util.List<String> warnings
) {
    public CheckResult {
        items = java.util.List.copyOf(items);
        failedCritical = java.util.List.copyOf(failedCritical);
        warnings = java.util.List.copyOf(warnings);
    }
}
