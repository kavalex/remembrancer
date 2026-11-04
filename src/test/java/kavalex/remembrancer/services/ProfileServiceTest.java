package kavalex.remembrancer.services;

import kavalex.remembrancer.storage.ProfileRepository;
import kavalex.remembrancer.storage.ProfileRepository.Profile;
import kavalex.remembrancer.storage.ProfileRepository.Soul;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.Optional;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Юнит-тесты {@link ProfileService} (чтение — шаг 05-05, запись — шаг 05-09).
 */
@ExtendWith(MockitoExtension.class)
class ProfileServiceTest {

    @Mock
    private ProfileRepository profileRepository;

    @Mock
    private ConcurrencyGuard concurrencyGuard;

    private ProfileService profileService;

    private static final Instant UPDATED = Instant.parse("2026-01-01T00:00:00Z");

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        TransactionTemplate transactionTemplate = new TransactionTemplate() {
            @Override
            public <T> T execute(TransactionCallback<T> action) {
                return action.doInTransaction(null);
            }
        };
        profileService = new ProfileService(profileRepository, concurrencyGuard, transactionTemplate);
        lenient().doAnswer(invocation -> {
            Supplier<Object> supplier = invocation.getArgument(0);
            return supplier.get();
        }).when(concurrencyGuard).withWriteLock(any(Supplier.class));
    }

    @Test
    void profileContent_returnsRepositoryContent() {
        when(profileRepository.findProfile())
                .thenReturn(Optional.of(new Profile("## Интересы\n\n- Java", UPDATED)));

        assertEquals(Optional.of("## Интересы\n\n- Java"), profileService.profileContent());
    }

    @Test
    void profileContent_missingRowIsEmpty() {
        when(profileRepository.findProfile()).thenReturn(Optional.empty());

        assertTrue(profileService.profileContent().isEmpty());
    }

    @Test
    void soulContent_returnsRepositoryContent() {
        when(profileRepository.findSoul())
                .thenReturn(Optional.of(new Soul("## Характер", 3, UPDATED)));

        assertEquals(Optional.of("## Характер"), profileService.soulContent());
    }

    @Test
    void soulContent_missingRowIsEmpty() {
        when(profileRepository.findSoul()).thenReturn(Optional.empty());

        assertTrue(profileService.soulContent().isEmpty());
    }

    @Test
    void updateProfile_writesContentOnce() {
        when(profileRepository.updateProfile(anyString(), any(Instant.class))).thenReturn(1);

        profileService.updateProfile("## Интересы\n\n- Rust");

        verify(profileRepository).updateProfile(anyString(), any(Instant.class));
    }

    @Test
    void updateProfile_blankContentRejected() {
        assertThrows(IllegalArgumentException.class, () -> profileService.updateProfile("  "));
    }

    @Test
    void updateProfile_missingRowThrows() {
        when(profileRepository.updateProfile(anyString(), any(Instant.class))).thenReturn(0);

        assertThrows(EmptyResultDataAccessException.class,
                () -> profileService.updateProfile("## Интересы\n\n- Go"));
    }

    @Test
    void updateSoul_incrementsVersion() {
        when(profileRepository.findSoul())
                .thenReturn(Optional.of(new Soul("## Характер", 4, UPDATED)));
        when(profileRepository.updateSoul(anyString(), anyInt(), any(Instant.class))).thenReturn(1);

        profileService.updateSoul("## Характер\n\n- спокойный");

        verify(profileRepository).updateSoul(anyString(), org.mockito.ArgumentMatchers.eq(5),
                any(Instant.class));
    }

    @Test
    void updateSoul_missingRowThrows() {
        when(profileRepository.findSoul()).thenReturn(Optional.empty());

        assertThrows(EmptyResultDataAccessException.class,
                () -> profileService.updateSoul("## Характер"));
    }
}
