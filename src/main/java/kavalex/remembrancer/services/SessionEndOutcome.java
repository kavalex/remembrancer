package kavalex.remembrancer.services;

import java.util.Optional;

/**
 * Результат завершения сессии (шаг 02-02, WF-2 §4.2).
 *
 * @param sessionId идентификатор сессии (не {@code null})
 * @param summary   саммари сессии; {@code Optional.empty()} для сессии без реплик
 */
public record SessionEndOutcome(
        String sessionId,
        Optional<SummaryContent> summary
) {
}
