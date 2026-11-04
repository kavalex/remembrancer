package kavalex.remembrancer;

import kavalex.remembrancer.storage.ProfileRepository;
import kavalex.remembrancer.storage.ProfileRepository.Profile;
import kavalex.remembrancer.storage.ProfileRepository.Soul;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Интеграционный тест {@link ProfileRepository} (шаг 05-05, DATA_MODEL §3.2, I-3).
 *
 * <p>Проверяет чтение seed-строк {@code soul} и {@code user_profile} ({@code id = 1}),
 * round-trip обновлений и сохранение единственной строки.
 */
@SpringBootTest(classes = RemembrancerConfig.class,
        properties = "remembrancer.workspace=build/step-0505-profile-workspace")
class ProfileRepositoryIT {

    @Autowired
    private ProfileRepository profileRepository;

    @Autowired
    private DataSource dataSource;

    private JdbcTemplate jdbc;

    @BeforeEach
    void setUp() {
        this.jdbc = new JdbcTemplate(dataSource);
        jdbc.update("""
                INSERT OR REPLACE INTO soul (id, content, version, updated)
                VALUES (1, '## Характер\n\n- seed', 1, '2026-01-01T00:00:00Z')
                """);
        jdbc.update("""
                INSERT OR REPLACE INTO user_profile (id, content, updated)
                VALUES (1, '## Интересы\n\n- seed', '2026-01-01T00:00:00Z')
                """);
    }

    @Test
    void seedRowsAreReadable() {
        Optional<Profile> profile = profileRepository.findProfile();
        Optional<Soul> soul = profileRepository.findSoul();

        assertTrue(profile.isPresent());
        assertTrue(soul.isPresent());
        assertEquals("## Интересы\n\n- seed", profile.get().content());
        assertEquals(Instant.parse("2026-01-01T00:00:00Z"), profile.get().updated());
        assertEquals("## Характер\n\n- seed", soul.get().content());
        assertEquals(1, soul.get().version());
    }

    @Test
    void onlySingleRowExists() {
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM soul", Integer.class));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM user_profile", Integer.class));
    }

    @Test
    void updateProfile_roundTripsContentAndUpdated() {
        Instant updated = Instant.parse("2026-06-01T12:00:00Z");

        int rows = profileRepository.updateProfile("## Интересы\n\n- Java", updated);

        assertEquals(1, rows);
        Profile profile = profileRepository.findProfile().orElseThrow();
        assertEquals("## Интересы\n\n- Java", profile.content());
        assertEquals(updated, profile.updated());
    }

    @Test
    void updateSoul_bumpsVersionAndContent() {
        Instant updated = Instant.parse("2026-06-01T12:00:00Z");

        int rows = profileRepository.updateSoul("## Характер\n\n- спокойный", 2, updated);

        assertEquals(1, rows);
        Soul soul = profileRepository.findSoul().orElseThrow();
        assertEquals("## Характер\n\n- спокойный", soul.content());
        assertEquals(2, soul.version());
        assertEquals(updated, soul.updated());
    }

    @Test
    void updateProfile_doesNotTouchSoul() {
        profileRepository.updateProfile("новый профиль", Instant.now());

        Soul soul = profileRepository.findSoul().orElseThrow();
        assertEquals("## Характер\n\n- seed", soul.content());
        assertEquals(1, soul.version());
    }

    @Test
    void findProfile_missingRowIsEmpty() {
        jdbc.update("DELETE FROM user_profile");

        assertFalse(profileRepository.findProfile().isPresent());
    }

    @Test
    void findSoul_missingRowIsEmpty() {
        jdbc.update("DELETE FROM soul");

        assertFalse(profileRepository.findSoul().isPresent());
    }
}
