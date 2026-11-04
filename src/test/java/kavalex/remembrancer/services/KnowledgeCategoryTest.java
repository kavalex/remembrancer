package kavalex.remembrancer.services;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Тест {@link KnowledgeCategory} (шаг 05-03).
 */
class KnowledgeCategoryTest {

    @Test
    void fromDb_parsesLowerCase() {
        assertEquals(KnowledgeCategory.SELF, KnowledgeCategory.fromDb("self"));
        assertEquals(KnowledgeCategory.TOOL, KnowledgeCategory.fromDb("tool"));
        assertEquals(KnowledgeCategory.REPO, KnowledgeCategory.fromDb("repo"));
        assertEquals(KnowledgeCategory.GENERAL, KnowledgeCategory.fromDb("general"));
    }

    @Test
    void fromDb_isCaseInsensitive() {
        assertEquals(KnowledgeCategory.SELF, KnowledgeCategory.fromDb("SELF"));
        assertEquals(KnowledgeCategory.TOOL, KnowledgeCategory.fromDb("Tool"));
    }

    @Test
    void fromDb_rejectsUnknown() {
        assertThrows(IllegalArgumentException.class, () -> KnowledgeCategory.fromDb("unknown"));
    }

    @Test
    void fromDb_rejectsNullAndBlank() {
        assertThrows(IllegalArgumentException.class, () -> KnowledgeCategory.fromDb(null));
        assertThrows(IllegalArgumentException.class, () -> KnowledgeCategory.fromDb("  "));
    }

    @Test
    void dbValue_isLowerCaseName() {
        assertEquals("self", KnowledgeCategory.SELF.dbValue());
        assertEquals("tool", KnowledgeCategory.TOOL.dbValue());
        assertEquals("repo", KnowledgeCategory.REPO.dbValue());
        assertEquals("general", KnowledgeCategory.GENERAL.dbValue());
    }
}
