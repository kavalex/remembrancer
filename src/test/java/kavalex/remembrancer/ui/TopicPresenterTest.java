package kavalex.remembrancer.ui;

import kavalex.remembrancer.services.SessionService;
import kavalex.remembrancer.services.TopicChoice;
import kavalex.remembrancer.services.TopicDecision;
import kavalex.remembrancer.services.TopicSummary;
import kavalex.remembrancer.services.TopicUiService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Тесты {@link TopicPresenter} (FX-10): маппинг {@link TopicDecision} в вызовы UI.
 */
@ExtendWith(MockitoExtension.class)
class TopicPresenterTest {

    @Mock
    private ChatView chatView;

    @Mock
    private TopicTreeView topicTreeView;

    @Mock
    private TopicUiService topicUiService;

    @Mock
    private SessionService sessionService;

    private TopicPresenter presenter() {
        return new TopicPresenter(chatView, topicTreeView, topicUiService, sessionService);
    }

    @Test
    void keepExisting_nullTopic_setsHeaderNone() {
        when(sessionService.currentTopicId()).thenReturn(null);

        presenter().applyTopicDecision("s1", new TopicDecision.KeepExisting(null));

        verify(chatView).setTopicHeader(null);
    }

    @Test
    void keepExisting_knownTopic_setsHeaderFromLookup() {
        when(sessionService.currentTopicId()).thenReturn("payments");
        when(topicUiService.findById("payments"))
                .thenReturn(Optional.of(new TopicSummary("payments", "Оплата счетов")));

        presenter().applyTopicDecision("s1", new TopicDecision.KeepExisting("payments"));

        verify(chatView).setTopicHeader("Оплата счетов");
    }

    @Test
    void autoAssign_assignsSetsHeaderAndRefreshesTree() {
        presenter().applyTopicDecision("s1",
                new TopicDecision.AutoAssign("payments", "Оплата счетов", 0.9));

        verify(sessionService).assignTopic("s1", "payments");
        verify(chatView).hideTopicChoice();
        verify(chatView).setTopicHeader("Оплата счетов");
        verify(topicTreeView).refresh();
    }

    @Test
    void needsSelection_showsMappedOptions() {
        TopicDecision decision = new TopicDecision.NeedsSelection(List.of(
                new TopicChoice("payments", "Оплата счетов", 0.6),
                new TopicChoice("hr", "Сотрудники", 0.5)));

        presenter().applyTopicDecision("s1", decision);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<TopicOption>> captor = ArgumentCaptor.forClass(List.class);
        verify(chatView).showTopicChoice(captor.capture());
        assertEquals(2, captor.getValue().size());
        assertEquals(new TopicOption("payments", "Оплата счетов"), captor.getValue().get(0));
        assertEquals(new TopicOption("hr", "Сотрудники"), captor.getValue().get(1));
        verify(sessionService, never()).assignTopic(anyString(), anyString());
    }

    @Test
    void refreshTree_swallowsFailure() {
        doThrow(new RuntimeException("boom")).when(topicTreeView).refresh();

        presenter().refreshTree();

        verify(topicTreeView).refresh();
    }
}
