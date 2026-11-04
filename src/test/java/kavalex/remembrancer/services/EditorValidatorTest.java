package kavalex.remembrancer.services;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Юнит-тесты {@link EditorValidator} (шаг 05-09, FR-EDIT-03).
 */
class EditorValidatorTest {

    private final EditorValidator validator = new EditorValidator();

    private static final String VALID_SOUL = """
            ## Характер

            - спокойный

            ## Ценности

            - честность

            ## Стиль

            - короткие ответы
            """;

    private static final String VALID_PROFILE = """
            ## Интересы

            - Java
            """;

    @Test
    void validateSoul_acceptsAllRequiredSections() {
        assertDoesNotThrow(() -> validator.validateSoul(VALID_SOUL));
    }

    @Test
    void validateSoul_allowsExtraSections() {
        assertDoesNotThrow(() -> validator.validateSoul(VALID_SOUL + "\n## Прочее\n\n- что-то\n"));
    }

    @Test
    void validateSoul_rejectsMissingSection() {
        String withoutStyle = VALID_SOUL.replace("## Стиль", "## Манера");
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> validator.validateSoul(withoutStyle));
        assertTrue(error.getMessage().contains("## Стиль"));
    }

    @Test
    void validateSoul_rejectsBlank() {
        assertThrows(IllegalArgumentException.class, () -> validator.validateSoul("   "));
        assertThrows(IllegalArgumentException.class, () -> validator.validateSoul(null));
    }

    @Test
    void validateProfile_acceptsInterests() {
        assertDoesNotThrow(() -> validator.validateProfile(VALID_PROFILE));
    }

    @Test
    void validateProfile_rejectsMissingInterests() {
        assertThrows(IllegalArgumentException.class,
                () -> validator.validateProfile("## Стиль общения\n\n- кратко\n"));
    }

    @Test
    void validateKnowledge_rejectsBlank() {
        assertThrows(IllegalArgumentException.class, () -> validator.validateKnowledge(""));
        assertDoesNotThrow(() -> validator.validateKnowledge("## Заметка\n\nтекст"));
    }

    @Test
    void validateArtifact_rejectsBlank() {
        assertThrows(IllegalArgumentException.class, () -> validator.validateArtifact(" \n "));
        assertDoesNotThrow(() -> validator.validateArtifact("текст"));
    }
}
