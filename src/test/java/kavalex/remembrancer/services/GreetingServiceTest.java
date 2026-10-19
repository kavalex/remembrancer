package kavalex.remembrancer.services;

import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Юнит-тест {@link GreetingService} (шаг 02-04).
 */
class GreetingServiceTest {

    private final GreetingService service = new GreetingService();

    @Test
    void emptyOutcomeReturnsWithoutSummary() {
        SessionEndOutcome outcome = new SessionEndOutcome("s1", Optional.empty());
        GreetingAfterSession g = service.greetingAfterSession(outcome);
        assertFalse(g.withSummary());
        assertEquals("", g.summarySnippet());
    }

    @Test
    void nonEmptySummaryReturnsWithSummary() {
        SummaryContent content = new SummaryContent("Итог сессии", java.util.List.of(), java.util.List.of(), java.util.List.of());
        SessionEndOutcome outcome = new SessionEndOutcome("s1", Optional.of(content));
        GreetingAfterSession g = service.greetingAfterSession(outcome);
        assertTrue(g.withSummary());
        assertEquals("Итог сессии", g.summarySnippet());
    }

    @Test
    void emptySummaryTextReturnsWithoutSummary() {
        SummaryContent content = new SummaryContent("", java.util.List.of(), java.util.List.of(), java.util.List.of());
        SessionEndOutcome outcome = new SessionEndOutcome("s1", Optional.of(content));
        GreetingAfterSession g = service.greetingAfterSession(outcome);
        assertFalse(g.withSummary());
    }

    @Test
    void longSummaryIsTruncated() {
        String longText = "a".repeat(250);
        SummaryContent content = new SummaryContent(longText, java.util.List.of(), java.util.List.of(), java.util.List.of());
        SessionEndOutcome outcome = new SessionEndOutcome("s1", Optional.of(content));
        GreetingAfterSession g = service.greetingAfterSession(outcome);
        assertTrue(g.withSummary());
        assertEquals(201, g.summarySnippet().length()); // 200 + "…"
    }
}
