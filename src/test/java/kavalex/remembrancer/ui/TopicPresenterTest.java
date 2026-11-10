package kavalex.remembrancer.ui;

import javafx.application.Platform;
import kavalex.remembrancer.services.TopicChoice;
import kavalex.remembrancer.services.TopicDecision;
import kavalex.remembrancer.services.TopicSummary;
import kavalex.remembrancer.services.TopicUiService;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Тесты {@link TopicPresenter} (FX-10): маппинг {@link TopicDecision} в вызовы UI.
 *
 * <p>05-audit-18: presenter вызывается с фонового потока и сам маршалит обновления UI
 * через {@link Platform#runLater}, поэтому тестам нужен поднятый toolkit и прокачка
 * FX-очереди ({@link #awaitJfx()}) перед проверкой.
 */
@ExtendWith(MockitoExtension.class)
class TopicPresenterTest {

    private static final AtomicBoolean TOOLKIT_STARTED = new AtomicBoolean(false);

    @BeforeAll
    static void initToolkit() {
        if (TOOLKIT_STARTED.compareAndSet(false, true)) {
            try {
                CountDownLatch latch = new CountDownLatch(1);
                Platform.startup(latch::countDown);
                latch.await(5, TimeUnit.SECONDS);
            } catch (IllegalStateException already) {
                // Toolkit уже поднят другим тестом той же JVM.
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
            }
        }
    }

    @Mock
    private ChatView chatView;

    @Mock
    private TopicTreeView topicTreeView;

    @Mock
    private TopicUiService topicUiService;

    private TopicPresenter presenter() {
        return new TopicPresenter(chatView, topicTreeView, topicUiService);
    }

    @Test
    void keepExisting_nullTopic_setsHeaderNone() throws Exception {
        presenter().applyTopicDecision(new TopicDecision.KeepExisting(null));
        awaitJfx();

        verify(chatView).setTopicHeader(null);
    }

    @Test
    void keepExisting_knownTopic_setsHeaderFromLookup() throws Exception {
        when(topicUiService.findById("payments"))
                .thenReturn(Optional.of(new TopicSummary("payments", "Оплата счетов")));

        presenter().applyTopicDecision(new TopicDecision.KeepExisting("payments"));
        awaitJfx();

        verify(chatView).setTopicHeader("Оплата счетов");
    }

    @Test
    void needsSelection_showsMappedOptions() throws Exception {
        TopicDecision decision = new TopicDecision.NeedsSelection(List.of(
                new TopicChoice("payments", "Оплата счетов"),
                new TopicChoice("hr", "Сотрудники")));

        presenter().applyTopicDecision(decision);
        awaitJfx();

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<TopicOption>> captor = ArgumentCaptor.forClass(List.class);
        verify(chatView).showTopicChoice(captor.capture());
        assertEquals(2, captor.getValue().size());
        assertEquals(new TopicOption("payments", "Оплата счетов"), captor.getValue().get(0));
        assertEquals(new TopicOption("hr", "Сотрудники"), captor.getValue().get(1));
    }

    @Test
    void refreshTree_swallowsFailure() {
        doThrow(new RuntimeException("boom")).when(topicTreeView).refresh();

        presenter().refreshTree();

        verify(topicTreeView).refresh();
    }

    private static void awaitJfx() throws InterruptedException {
        for (int i = 0; i < 3; i++) {
            CountDownLatch latch = new CountDownLatch(1);
            Platform.runLater(latch::countDown);
            assertTrue(latch.await(5, TimeUnit.SECONDS));
        }
    }
}
