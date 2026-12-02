package kavalex.remembrancer.properties;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Валидация конфигурации backoff (аудит фазы 06): некорректные значения обязаны
 * останавливать старт, а не молча клампироваться в сервисе очереди.
 */
class RemembrancerPropertiesValidationTest {

    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

    @Test
    void defaultsAreValid() {
        assertTrue(validator.validate(TestProperties.defaults().pending()).isEmpty());
    }

    @Test
    void negativeBackoffIsRejected() {
        RemembrancerProperties.Pending pending =
                new RemembrancerProperties.Pending(4, List.of(1, -5, 15, 60));

        assertFalse(validator.validate(pending).isEmpty());
    }

    @Test
    void emptyBackoffIsRejected() {
        RemembrancerProperties.Pending pending = new RemembrancerProperties.Pending(4, List.of());

        assertFalse(validator.validate(pending).isEmpty());
    }

    @Test
    void shortBackoffListIsRejected() {
        RemembrancerProperties.Pending pending = new RemembrancerProperties.Pending(4, List.of(1, 5, 15));

        assertFalse(validator.validate(pending).isEmpty(),
                "список должен покрывать все попытки (I-26)");
    }
}
