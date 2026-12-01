package kavalex.remembrancer.services;

import kavalex.remembrancer.storage.ProcessingRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

/**
 * Юнит-тесты {@link EditingGuard} (шаг 05-09, I-23).
 *
 * <p>Проверяется <b>активный</b> шаг: блокировка действует только во время шага
 * завершения сессии, а не после него.
 */
@ExtendWith(MockitoExtension.class)
class EditingGuardTest {

    @Mock
    private ProcessingRepository processingRepository;

    private EditingGuard guard;

    @BeforeEach
    void setUp() {
        guard = new EditingGuard(processingRepository);
    }

    @Test
    void blockedWhileArchiving() {
        when(processingRepository.getActiveStep()).thenReturn(SessionEndService.STEP_ARCHIVE);

        assertTrue(guard.isBlocked());
    }

    @Test
    void blockedWhileSummarizing() {
        when(processingRepository.getActiveStep()).thenReturn(SessionEndService.STEP_SUMMARIZE);

        assertTrue(guard.isBlocked());
    }

    @Test
    void blockedWhilePersisting() {
        when(processingRepository.getActiveStep()).thenReturn(SessionEndService.STEP_PERSIST);

        assertTrue(guard.isBlocked());
    }

    @Test
    void idleIsNotBlocked() {
        when(processingRepository.getActiveStep()).thenReturn(null);

        assertFalse(guard.isBlocked());
    }

    @Test
    void reflectionDoesNotBlock() {
        when(processingRepository.getActiveStep()).thenReturn("reflect-L3");

        assertFalse(guard.isBlocked());
    }

    /**
     * Регрессия: после завершения сессии шаг оставался в строке {@code processing},
     * а правка проверяла только шаг — редактор блокировался навсегда (в том числе
     * после перезапуска приложения). Сейчас блокировка опирается на активный шаг.
     */
    @Test
    void staleStepOfFinishedSessionDoesNotBlock() {
        when(processingRepository.getActiveStep()).thenReturn(null);
        lenient().when(processingRepository.getStep()).thenReturn(SessionEndService.STEP_SUMMARIZE);

        assertFalse(guard.isBlocked());
    }
}
