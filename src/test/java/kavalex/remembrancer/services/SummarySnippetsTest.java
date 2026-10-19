package kavalex.remembrancer.services;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Юнит-тест {@link SummarySnippets} (шаг 02-04).
 */
class SummarySnippetsTest {

    @Test
    void nullReturnsEmpty() {
        assertEquals("", SummarySnippets.snippet(null));
    }

    @Test
    void emptyReturnsEmpty() {
        assertEquals("", SummarySnippets.snippet(""));
    }

    @Test
    void blankReturnsEmpty() {
        assertEquals("", SummarySnippets.snippet("   "));
    }

    @Test
    void singleLineReturnedAsIs() {
        assertEquals("Первая строка", SummarySnippets.snippet("Первая строка"));
    }

    @Test
    void firstNonEmptyLineReturned() {
        assertEquals("first", SummarySnippets.snippet("first\nsecond"));
    }

    @Test
    void leadingBlankLinesSkipped() {
        assertEquals("first", SummarySnippets.snippet("\n\nfirst\nsecond"));
    }

    @Test
    void exactly200CharsNotTruncated() {
        String text = "a".repeat(200);
        assertEquals(text, SummarySnippets.snippet(text));
    }

    @Test
    void moreThan200CharsTruncatedWithEllipsis() {
        String text = "a".repeat(201);
        assertEquals("a".repeat(200) + "…", SummarySnippets.snippet(text));
    }
}
