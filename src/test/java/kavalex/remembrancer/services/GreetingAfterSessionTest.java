package kavalex.remembrancer.services;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Юнит-тест {@link GreetingAfterSession} (шаг 02-04).
 */
class GreetingAfterSessionTest {

    @Test
    void withoutSummaryReturnsFalseAndEmptySnippet() {
        GreetingAfterSession g = GreetingAfterSession.withoutSummary();
        assertFalse(g.withSummary());
        assertEquals("", g.summarySnippet());
    }

    @Test
    void withSummaryReturnsTrueAndSnippet() {
        GreetingAfterSession g = GreetingAfterSession.withSummary("Итог сессии");
        assertTrue(g.withSummary());
        assertEquals("Итог сессии", g.summarySnippet());
    }

    @Test
    void withSummaryEmptyThrows() {
        assertThrows(IllegalArgumentException.class, () -> GreetingAfterSession.withSummary(""));
    }

    @Test
    void withSummaryNullThrows() {
        assertThrows(IllegalArgumentException.class, () -> GreetingAfterSession.withSummary(null));
    }
}
