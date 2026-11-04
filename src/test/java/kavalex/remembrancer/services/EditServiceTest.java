package kavalex.remembrancer.services;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.EmptyResultDataAccessException;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Юнит-тесты {@link EditService} и {@link EditEntity} (шаг 05-09, FR-EDIT-01).
 *
 * <p>Проверяется, что сервис только маршрутизирует: валидирует и вызывает ровно один
 * метод владеющего сервиса, не касаясь storage.
 */
@ExtendWith(MockitoExtension.class)
class EditServiceTest {

    @Mock
    private EditingGuard editingGuard;
    @Mock
    private ProfileService profileService;
    @Mock
    private KnowledgeService knowledgeService;
    @Mock
    private ArtifactService artifactService;
    @Mock
    private SummaryService summaryService;

    private EditService editService;

    private final EditorValidator validator = new EditorValidator();

    private static final String VALID_SOUL = """
            ## Характер

            - спокойный

            ## Ценности

            - честность

            ## Стиль

            - кратко
            """;

    private static final String VALID_PROFILE = "## Интересы\n\n- Java\n";

    @BeforeEach
    void setUp() {
        editService = new EditService(editingGuard, profileService, knowledgeService,
                artifactService, summaryService, validator);
    }

    @Test
    void load_soulUsesProfileService() {
        when(profileService.soulContent()).thenReturn(Optional.of("## Характер"));

        assertEquals(Optional.of("## Характер"), editService.load(EditEntity.SOUL, null));
    }

    @Test
    void load_profileUsesProfileService() {
        when(profileService.profileContent()).thenReturn(Optional.of("## Интересы"));

        assertEquals(Optional.of("## Интересы"), editService.load(EditEntity.PROFILE, "ignored"));
    }

    @Test
    void load_knowledgeUsesKnowledgeService() {
        when(knowledgeService.findDetail("kn-1")).thenReturn(Optional.of(detail("kn-1")));

        assertEquals(Optional.of("тело"), editService.load(EditEntity.KNOWLEDGE, "kn-1"));
    }

    @Test
    void load_knowledgeWithoutIdRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> editService.load(EditEntity.KNOWLEDGE, " "));
    }

    @Test
    void load_artifactUsesArtifactService() {
        when(artifactService.findDetail("ar-1")).thenReturn(Optional.of(artifactDetail()));

        assertEquals(Optional.of("тело"), editService.load(EditEntity.ARTIFACT, "ar-1"));
    }

    @Test
    void load_summaryUsesSummaryService() {
        when(summaryService.findDetail("s-1")).thenReturn(Optional.of(summaryDetail()));

        assertEquals(Optional.of("тело"), editService.load(EditEntity.SUMMARY, "s-1"));
    }

    @Test
    void save_soulDelegatesToProfileService() {
        editService.save(EditEntity.SOUL, null, VALID_SOUL);

        verify(profileService).updateSoul(VALID_SOUL);
        verifyNoInteractions(knowledgeService, artifactService, summaryService);
    }

    @Test
    void save_soulWithoutRequiredSectionRejected() {
        String invalid = VALID_SOUL.replace("## Ценности", "## Принципы");

        assertThrows(IllegalArgumentException.class,
                () -> editService.save(EditEntity.SOUL, null, invalid));
        verifyNoInteractions(profileService);
    }

    @Test
    void save_profileDelegatesToProfileService() {
        editService.save(EditEntity.PROFILE, null, VALID_PROFILE);

        verify(profileService).updateProfile(VALID_PROFILE);
    }

    @Test
    void save_knowledgeDelegatesToKnowledgeService() {
        editService.save(EditEntity.KNOWLEDGE, "kn-1", "новое тело");

        verify(knowledgeService).updateContent("kn-1", "новое тело");
        verifyNoInteractions(profileService, artifactService, summaryService);
    }

    @Test
    void save_knowledgeBlankContentRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> editService.save(EditEntity.KNOWLEDGE, "kn-1", "  "));
        verifyNoInteractions(knowledgeService);
    }

    @Test
    void save_knowledgeWithoutIdRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> editService.save(EditEntity.KNOWLEDGE, "", "тело"));
    }

    @Test
    void save_artifactDelegatesToArtifactService() {
        editService.save(EditEntity.ARTIFACT, "ar-1", "новое тело");

        verify(artifactService).updateContent("ar-1", "новое тело");
    }

    @Test
    void save_summaryDelegatesToSummaryService() {
        editService.save(EditEntity.SUMMARY, "s-1", "новое тело");

        verify(summaryService).applyEdit("s-1", "новое тело");
    }

    @Test
    void save_summaryBlankContentRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> editService.save(EditEntity.SUMMARY, "s-1", ""));
        verifyNoInteractions(summaryService);
    }

    @Test
    void save_missingSummaryPropagatesException() {
        org.mockito.Mockito.doThrow(new EmptyResultDataAccessException(1))
                .when(summaryService).applyEdit("missing", "тело");

        assertThrows(EmptyResultDataAccessException.class,
                () -> editService.save(EditEntity.SUMMARY, "missing", "тело"));
    }

    @Test
    void isEditingBlocked_delegatesToGuard() {
        when(editingGuard.isBlocked()).thenReturn(true);
        assertTrue(editService.isEditingBlocked());

        when(editingGuard.isBlocked()).thenReturn(false);
        assertFalse(editService.isEditingBlocked());
    }

    @Test
    void editEntityParse_acceptsSynonyms() {
        assertEquals(EditEntity.SOUL, EditEntity.parse("Soul"));
        assertEquals(EditEntity.PROFILE, EditEntity.parse("profile"));
        assertEquals(EditEntity.PROFILE, EditEntity.parse("user_profile"));
    }

    @Test
    void editEntityParse_rejectsUnknown() {
        assertThrows(IllegalArgumentException.class, () -> EditEntity.parse("calendar"));
        assertThrows(IllegalArgumentException.class, () -> EditEntity.parse(" "));
    }

    private static KnowledgeService.KnowledgeDetail detail(String id) {
        return new KnowledgeService.KnowledgeDetail(id, KnowledgeCategory.SELF, "global",
                "Кто я", "тело", java.time.Instant.parse("2026-01-01T00:00:00Z"), null, false);
    }

    private static ArtifactService.ArtifactDetail artifactDetail() {
        return new ArtifactService.ArtifactDetail("ar-1", null, "note", "Заголовок", "тело",
                java.time.Instant.parse("2026-01-01T00:00:00Z"),
                java.time.Instant.parse("2026-01-01T00:00:00Z"));
    }

    private static SummaryDetail summaryDetail() {
        return new SummaryDetail("s-1", java.time.Instant.parse("2026-01-01T00:00:00Z"),
                "L1", "active", 1, "тело");
    }
}
