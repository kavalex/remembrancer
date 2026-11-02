package kavalex.remembrancer.services;

import kavalex.remembrancer.storage.TopicRepository;
import kavalex.remembrancer.storage.TopicRow;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * Юнит-тесты {@link TopicRouter} (шаг 03-refocus/04, FX-02, FR-D-06).
 *
 * <p>После отказа от GLiNER (D-GLINER-RETIRED) роутер не классифицирует первое
 * сообщение: он либо сохраняет уже выбранную тему, либо предлагает пользователю
 * список активных тем. Авто-выбор вернётся в фазе 4 на эмбеддингах.
 */
@ExtendWith(MockitoExtension.class)
class TopicRouterTest {

    @Mock
    private TopicRepository topicRepository;

    private TopicRouter router() {
        return new TopicRouter(topicRepository);
    }

    private static TopicRow topic(String id, String name) {
        return new TopicRow(id, name, "описание " + name, Instant.parse("2026-01-01T00:00:00Z"),
                TopicRow.STATUS_ACTIVE);
    }

    @Test
    void route_existingTopic_keepsItWithoutLookup() {
        TopicDecision decision = router().route("payments");

        TopicDecision.KeepExisting keep = assertInstanceOf(TopicDecision.KeepExisting.class, decision);
        assertEquals("payments", keep.topicId());
        verify(topicRepository, never()).findActive();
    }

    @Test
    void route_blankTopicIsTreatedAsAbsent() {
        given(topicRepository.findActive()).willReturn(List.of(topic("payments", "Оплата счетов")));

        TopicDecision decision = router().route("   ");

        assertInstanceOf(TopicDecision.NeedsSelection.class, decision);
        verify(topicRepository).findActive();
    }

    @Test
    void route_nullTopic_listsActiveTopics() {
        given(topicRepository.findActive()).willReturn(List.of(
                topic("payments", "Оплата счетов"),
                topic("hr", "Сотрудники")));

        TopicDecision.NeedsSelection selection =
                assertInstanceOf(TopicDecision.NeedsSelection.class, router().route(null));

        assertEquals(List.of("payments", "hr"),
                selection.options().stream().map(TopicChoice::topicId).toList());
    }

    @Test
    void route_carriesDisplayNameSoUiAvoidsSecondLookup() {
        given(topicRepository.findActive()).willReturn(List.of(
                topic("it-support", "Технические проблемы")));

        TopicDecision.NeedsSelection selection =
                assertInstanceOf(TopicDecision.NeedsSelection.class, router().route(null));

        assertEquals("Технические проблемы", selection.options().get(0).displayName());
    }

    @Test
    void route_noTopics_returnsEmptySelection() {
        given(topicRepository.findActive()).willReturn(List.of());

        TopicDecision.NeedsSelection selection =
                assertInstanceOf(TopicDecision.NeedsSelection.class, router().route(null));

        assertTrue(selection.options().isEmpty());
    }

    @Test
    void route_repositoryFailure_propagates() {
        given(topicRepository.findActive()).willThrow(new IllegalStateException("БД недоступна"));

        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> router().route(null));

        assertTrue(ex.getMessage().contains("БД недоступна"),
                "сбой хранилища не маскируется под «нет тем»: " + ex.getMessage());
    }

    @Test
    void needsSelection_optionsAreImmutable() {
        TopicDecision.NeedsSelection selection = new TopicDecision.NeedsSelection(
                List.of(new TopicChoice("a", "A")));

        assertThrows(UnsupportedOperationException.class,
                () -> selection.options().add(new TopicChoice("b", "B")));
    }
}
