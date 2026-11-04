package kavalex.remembrancer.services;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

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
        ValidationException error = assertThrows(ValidationException.class,
                () -> validator.validateSoul(withoutStyle));
        assertEquals("edit.validation.soul", error.messageKey());
    }

    @Test
    void validateSoul_rejectsBlank() {
        ValidationException blank = assertThrows(ValidationException.class,
                () -> validator.validateSoul("   "));
        assertEquals("edit.validation.soul", blank.messageKey());
        assertThrows(ValidationException.class, () -> validator.validateSoul(null));
    }

    @Test
    void validateProfile_acceptsInterests() {
        assertDoesNotThrow(() -> validator.validateProfile(VALID_PROFILE));
    }

    @Test
    void validateProfile_rejectsMissingInterests() {
        ValidationException error = assertThrows(ValidationException.class,
                () -> validator.validateProfile("## Стиль общения\n\n- кратко\n"));
        assertEquals("edit.validation.profile", error.messageKey());
    }

    @Test
    void validateKnowledge_rejectsBlank() {
        ValidationException error = assertThrows(ValidationException.class,
                () -> validator.validateKnowledge(""));
        assertEquals("edit.validation.knowledge", error.messageKey());
        assertDoesNotThrow(() -> validator.validateKnowledge("## Заметка\n\nтекст"));
    }

    @Test
    void validateArtifact_rejectsBlank() {
        ValidationException error = assertThrows(ValidationException.class,
                () -> validator.validateArtifact(" \n "));
        assertEquals("edit.validation.artifact", error.messageKey());
        assertDoesNotThrow(() -> validator.validateArtifact("текст"));
    }
}
