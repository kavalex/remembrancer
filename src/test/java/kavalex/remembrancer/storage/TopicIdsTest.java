package kavalex.remembrancer.storage;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Юнит-тесты генерации {@code topic_id} (шаг 03-04, критерий №4).
 */
class TopicIdsTest {

    @Test
    void kebab_lowercasesAndKeepsAscii() {
        assertEquals("payments", TopicIds.kebab("payments"));
        assertEquals("it-support", TopicIds.kebab("IT Support"));
    }

    @Test
    void kebab_replacesSpacesWithSingleDash() {
        assertEquals("oplata-schetov", TopicIds.kebab("Оплата Счетов"));
    }

    @Test
    void kebab_mapsYoToE() {
        assertEquals("elki-palki-elka", TopicIds.kebab("Ёлки-Палки Ёлка"));
        assertEquals("elki", TopicIds.kebab("Ёлки"));
    }

    @Test
    void kebab_collapsesRepeatedSeparators() {
        assertEquals("a-b", TopicIds.kebab("a  -  b"));
        assertEquals("a-b", TopicIds.kebab("a___b"));
    }

    @Test
    void kebab_trimsLeadingAndTrailingDashes() {
        assertEquals("core", TopicIds.kebab("  core  "));
        assertEquals("core", TopicIds.kebab("-core-"));
        assertEquals("core", TopicIds.kebab("!!!core!!!"));
    }

    @Test
    void kebab_dropsUnsupportedCharacters() {
        assertEquals("2024-review-god", TopicIds.kebab("2024 Review «год»"));
    }

    @Test
    void kebab_keepsDigits() {
        assertEquals("release-2-0", TopicIds.kebab("Release 2.0"));
    }

    @Test
    void kebab_emptyRejected() {
        assertThrows(IllegalArgumentException.class, () -> TopicIds.kebab(""));
        assertThrows(IllegalArgumentException.class, () -> TopicIds.kebab("   "));
        assertThrows(IllegalArgumentException.class, () -> TopicIds.kebab(null));
    }

    @Test
    void kebab_onlySeparatorsRejected() {
        // Нет символов, пригодных для идентификатора, — fail-fast, а не topic_id из дефисов.
        assertThrows(IllegalArgumentException.class, () -> TopicIds.kebab("---"));
        assertThrows(IllegalArgumentException.class, () -> TopicIds.kebab("«»"));
        assertThrows(IllegalArgumentException.class, () -> TopicIds.kebab("ъь"));
    }

    @Test
    void kebab_transliteratesCyrillic() {
        assertEquals("sotrudniki", TopicIds.kebab("Сотрудники"));
        assertEquals("tekhnicheskie-problemy", TopicIds.kebab("Технические проблемы"));
        assertEquals("lichnoe", TopicIds.kebab("Личное"));
    }

    @Test
    void kebab_resultMatchesAllowedCharacterSet() {
        String id = TopicIds.kebab("Оплата счетов №42 за 2024 год!");
        assertTrue(id.matches("[a-z0-9]+(-[a-z0-9]+)*"),
                "идентификатор в kebab-case: " + id);
    }
}