package kavalex.remembrancer.services;

import kavalex.remembrancer.decision.Choice;
import kavalex.remembrancer.decision.ChoiceOption;
import kavalex.remembrancer.decision.DecisionService;
import kavalex.remembrancer.decision.TopicCandidate;
import kavalex.remembrancer.properties.RemembrancerProperties;
import kavalex.remembrancer.storage.TopicRepository;
import kavalex.remembrancer.storage.TopicRow;
import org.junit.jupiter.api.BeforeEach;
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
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * Юнит-тесты {@link TopicRouter} (шаг 03-05, FX-02, критерии №1, №2, №3, №4).
 *
 * <p>Инференс замокан: проверяется логика маршрутизации и порогов, а не поведение
 * GLiNER (оно — в {@code DecisionServiceTest} и {@code DecisionServiceIT}).
 */
@ExtendWith(MockitoExtension.class)
class TopicRouterTest {

    private static final double AUTO_THRESHOLD = 0.7;
    private static final double LIST_THRESHOLD = 0.4;

    @Mock
    private DecisionService decisionService;

    @Mock
    private TopicRepository topicRepository;

    private TopicRouter router;

    private static TopicRow topic(String id, String name) {
        return new TopicRow(id, name, "описание " + name, Instant.parse("2026-01-01T00:00:00Z"),
                TopicRow.STATUS_ACTIVE);
    }

    private static TopicCandidate candidate(String id, String name) {
        return new TopicCandidate(id, name, "описание " + name);
    }

    private void givenTopics(TopicRow... rows) {
        given(topicRepository.findActive()).willReturn(List.of(rows));
    }

    private void givenChoice(String... topicIdsAndProbabilities) {
        java.util.List<ChoiceOption> options = new java.util.ArrayList<>();
        for (int i = 0; i < topicIdsAndProbabilities.length; i += 2) {
            options.add(new ChoiceOption(topicIdsAndProbabilities[i],
                    Double.parseDouble(topicIdsAndProbabilities[i + 1])));
        }
        given(decisionService.choose(anyString(), any())).willReturn(Choice.sorted(options));
    }

    @BeforeEach
    void setUp() {
        RemembrancerProperties properties = new RemembrancerProperties();
        properties.getDecision().getGreetingRouter().setThresholdAuto(AUTO_THRESHOLD);
        properties.getDecision().getGreetingRouter().setThresholdList(LIST_THRESHOLD);
        router = new TopicRouter(decisionService, topicRepository, properties);
    }

    // --- критерий №1: тема уже есть → без инференса ---

    @Test
    void route_existingTopic_keepsItWithoutInference() {
        TopicDecision decision = router.route("любое сообщение", "payments");

        assertInstanceOf(TopicDecision.KeepExisting.class, decision);
        assertEquals("payments", ((TopicDecision.KeepExisting) decision).topicId());
        verify(decisionService, never()).choose(anyString(), any());
        verify(topicRepository, never()).findActive();
    }

    @Test
    void route_blankTopicIsTreatedAsAbsent() {
        givenTopics(topic("payments", "Оплата счетов"));
        givenChoice("payments", "0.9");

        TopicDecision decision = router.route("реплика", "   ");

        assertInstanceOf(TopicDecision.AutoAssign.class, decision);
    }

    // --- критерий №2: авто-выбор выше порога ---

    @Test
    void route_aboveAutoThreshold_autoAssigns() {
        givenTopics(topic("payments", "Оплата счетов"), topic("hr", "Сотрудники"));
        givenChoice("payments", "0.85", "hr", "0.10");

        TopicDecision decision = router.route("вопрос про счёт", null);

        TopicDecision.AutoAssign assign = assertInstanceOf(TopicDecision.AutoAssign.class, decision);
        assertEquals("payments", assign.topicId());
        assertEquals("Оплата счетов", assign.displayName(), "display_name едет из строки темы");
        assertEquals(0.85, assign.probability(), 1e-9);
    }

    @Test
    void route_exactlyAtAutoThreshold_requiresSelection() {
        // Граница строгая: авто-выбор при p > 0.7, при p == 0.7 — выбор (FR-G-07).
        givenTopics(topic("payments", "Оплата счетов"), topic("hr", "Сотрудники"));
        givenChoice("payments", "0.70", "hr", "0.20");

        TopicDecision decision = router.route("вопрос", null);

        assertInstanceOf(TopicDecision.NeedsSelection.class, decision);
    }

    @Test
    void route_justAboveAutoThreshold_autoAssigns() {
        givenTopics(topic("payments", "Оплата счетов"));
        givenChoice("payments", "0.71");

        assertInstanceOf(TopicDecision.AutoAssign.class, router.route("вопрос", null));
    }

    // --- критерий №2: ниже порога — NeedsSelection ---

    @Test
    void route_belowAutoThreshold_requiresSelection() {
        givenTopics(topic("payments", "Оплата счетов"), topic("hr", "Сотрудники"));
        givenChoice("payments", "0.55", "hr", "0.30");

        TopicDecision.NeedsSelection selection =
                assertInstanceOf(TopicDecision.NeedsSelection.class, router.route("что-то", null));

        assertEquals(1, selection.options().size(),
                "в список попадают только кандидаты с p >= 0.4; «hr» с p=0.30 отфильтрован");
        assertEquals("payments", selection.options().get(0).topicId(), "отсортировано по убыванию");
    }

    @Test
    void route_needsSelection_keepsTop3AboveListThreshold() {
        givenTopics(topic("a", "A"), topic("b", "B"), topic("c", "C"), topic("d", "D"), topic("e", "E"));
        givenChoice("a", "0.65", "b", "0.60", "c", "0.50", "d", "0.45", "e", "0.10");

        TopicDecision.NeedsSelection selection =
                assertInstanceOf(TopicDecision.NeedsSelection.class, router.route("реплика", null));

        assertEquals(3, selection.options().size(), "показываем топ-3 при p >= 0.4");
        assertEquals(List.of("a", "b", "c"),
                selection.options().stream().map(TopicChoice::topicId).toList());
    }

    @Test
    void route_needsSelection_showsAllTopicsWhenNoneReachesListThreshold() {
        givenTopics(topic("a", "A"), topic("b", "B"), topic("c", "C"), topic("d", "D"), topic("e", "E"));
        givenChoice("a", "0.39", "b", "0.30", "c", "0.20", "d", "0.05", "e", "0.01");

        TopicDecision.NeedsSelection selection =
                assertInstanceOf(TopicDecision.NeedsSelection.class, router.route("реплика", null));

        assertEquals(5, selection.options().size(), "ни один кандидат не достиг порога — показываем все темы");
    }

    @Test
    void route_needsSelection_exactlyAtListThresholdIncluded() {
        givenTopics(topic("a", "A"), topic("b", "B"));
        givenChoice("a", "0.60", "b", "0.40");

        TopicDecision.NeedsSelection selection =
                assertInstanceOf(TopicDecision.NeedsSelection.class, router.route("реплика", null));

        assertEquals(List.of("a", "b"),
                selection.options().stream().map(TopicChoice::topicId).toList(),
                "p == 0.4 попадает в список");
    }

    @Test
    void route_needsSelection_carriesDisplayName() {
        givenTopics(topic("it-support", "Технические проблемы"));
        givenChoice("it-support", "0.55");

        TopicDecision.NeedsSelection selection =
                assertInstanceOf(TopicDecision.NeedsSelection.class, router.route("не работает VPN", null));

        assertEquals(1, selection.options().size());
        assertEquals("Технические проблемы", selection.options().get(0).displayName(),
                "UI не делает повторный findById ради заголовка");
    }

    @Test
    void route_noTopics_returnsEmptySelection() {
        givenTopics();

        TopicDecision.NeedsSelection selection =
                assertInstanceOf(TopicDecision.NeedsSelection.class, router.route("реплика", null));

        assertTrue(selection.options().isEmpty());
        verify(decisionService, never()).choose(anyString(), any());
    }

    // --- критерий №3: fail-fast без fallback ---

    @Test
    void route_modelUnavailable_propagatesException() {
        givenTopics(topic("payments", "Оплата счетов"));
        given(decisionService.choose(anyString(), any()))
                .willThrow(new IllegalStateException("GLiNER2.5-Decide недоступна"));

        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> router.route("реплика", null));

        assertTrue(ex.getMessage().contains("GLiNER2.5-Decide"),
                "сбой Decision-слоя не маскируется под «тема не определена»: " + ex.getMessage());
    }

    // --- конструктор сообщения ---

    @Test
    void needsSelection_optionsAreImmutable() {
        TopicDecision.NeedsSelection selection = new TopicDecision.NeedsSelection(
                List.of(new TopicChoice("a", "A", 0.5)));

        assertThrows(UnsupportedOperationException.class, () -> selection.options().add(
                new TopicChoice("b", "B", 0.4)));
    }

    @Test
    void candidatesCarryDisplayNameAsLabel() {
        givenTopics(topic("it-support", "Технические проблемы"));
        org.mockito.ArgumentCaptor<List<TopicCandidate>> captor =
                org.mockito.ArgumentCaptor.forClass(List.class);
        givenChoice("it-support", "0.95");

        router.route("не работает VPN", null);

        verify(decisionService).choose(anyString(), captor.capture());
        TopicCandidate candidate = captor.getValue().get(0);
        assertEquals("it-support", candidate.topicId());
        assertEquals("Технические проблемы", candidate.displayName(),
                "меткой классификатора служит display_name, а не идентификатор");
    }
}
