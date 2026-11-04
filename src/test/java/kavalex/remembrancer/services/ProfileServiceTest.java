package kavalex.remembrancer.services;

import kavalex.remembrancer.storage.ProfileRepository;
import kavalex.remembrancer.storage.ProfileRepository.Profile;
import kavalex.remembrancer.storage.ProfileRepository.Soul;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

/**
 * Юнит-тесты {@link ProfileService} (шаг 05-05).
 */
@ExtendWith(MockitoExtension.class)
class ProfileServiceTest {

    @Mock
    private ProfileRepository profileRepository;

    @InjectMocks
    private ProfileService profileService;

    private static final Instant UPDATED = Instant.parse("2026-01-01T00:00:00Z");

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
}
