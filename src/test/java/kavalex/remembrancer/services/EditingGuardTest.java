package kavalex.remembrancer.services;

import kavalex.remembrancer.storage.ProcessingRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

/**
 * Юнит-тесты {@link EditingGuard} (шаг 05-09, I-23).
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
        when(processingRepository.getStep()).thenReturn(SessionEndService.STEP_ARCHIVE);

        assertTrue(guard.isBlocked());
    }

    @Test
    void blockedWhileSummarizing() {
        when(processingRepository.getStep()).thenReturn(SessionEndService.STEP_SUMMARIZE);

        assertTrue(guard.isBlocked());
    }

    @Test
    void blockedWhilePersisting() {
        when(processingRepository.getStep()).thenReturn(SessionEndService.STEP_PERSIST);

        assertTrue(guard.isBlocked());
    }

    @Test
    void idleIsNotBlocked() {
        when(processingRepository.getStep()).thenReturn(null);

        assertFalse(guard.isBlocked());
    }

    @Test
    void reflectionDoesNotBlock() {
        when(processingRepository.getStep()).thenReturn("reflect-L3");

        assertFalse(guard.isBlocked());
    }
}
