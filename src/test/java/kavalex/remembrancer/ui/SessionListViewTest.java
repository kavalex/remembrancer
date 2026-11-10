package kavalex.remembrancer.ui;

import javafx.application.Platform;
import javafx.scene.control.Button;
import javafx.scene.control.ListView;
import kavalex.remembrancer.i18n.I18n;
import kavalex.remembrancer.services.ArchiveProcessingService;
import kavalex.remembrancer.services.SessionListService;
import kavalex.remembrancer.services.SessionListService.SessionRef;
import kavalex.remembrancer.services.SummaryRef;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.core.task.TaskExecutor;

import java.lang.reflect.Field;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

/**
 * Тест шага 04-audit-fixup/02: выбор саммари включает кнопки «Перегенерировать»/«Удалить».
 *
 * <p>Регрессия: у {@code summaryList} не было listener'а на выделение, поэтому
 * {@code updateButtons()} не вызывался и кнопки оставались заблокированными навсегда.
 */
@ExtendWith(MockitoExtension.class)
class SessionListViewTest {

    private static final AtomicBoolean TOOLKIT_STARTED = new AtomicBoolean(false);

    @Mock
    private I18n i18n;
    @Mock
    private SessionListService sessionListService;
    @Mock
    private ArchiveProcessingService archiveProcessingService;
    @Mock
    private TaskExecutor executor;

    private SessionListView view;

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

    @BeforeEach
    void setUp() {
        lenient().when(i18n.get(anyString())).thenAnswer(call -> call.getArgument(0));
        // 05-audit-17: чтения переведены на FxTasks — исполняем задачи синхронно,
        // чтобы тест оставался детерминированным без реального пула.
        lenient().doAnswer(invocation -> {
            Runnable runnable = invocation.getArgument(0);
            runnable.run();
            return null;
        }).when(executor).execute(any(Runnable.class));
        view = new SessionListView(i18n, sessionListService, archiveProcessingService, executor);
    }

    /**
     * Прокачивает очередь FX-потока: {@link javafx.concurrent.Task} доставляет
     * {@code onSucceeded} через {@code Platform.runLater}.
     */
    private static void awaitJfx() throws InterruptedException {
        for (int i = 0; i < 3; i++) {
            CountDownLatch latch = new CountDownLatch(1);
            Platform.runLater(latch::countDown);
            assertThat(latch.await(5, TimeUnit.SECONDS)).isTrue();
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void selectingSummaryEnablesRegenerateAndDelete() throws Exception {
        SessionRef session = new SessionRef("s-1", Instant.parse("2026-01-01T10:00:00Z"),
                Instant.parse("2026-01-01T11:00:00Z"), "t-1", "Тема", 3, "user_command", true);
        SummaryRef summary = new SummaryRef("sum-1",
                Instant.parse("2026-01-01T11:00:00Z"), "короткое саммари");

        when(sessionListService.recent(SessionListView.RECENT_LIMIT)).thenReturn(List.of(session));
        when(archiveProcessingService.summariesOf("s-1")).thenReturn(List.of(summary));

        view.refresh();
        awaitJfx();

        ListView<SessionRef> sessions = (ListView<SessionRef>) field("sessionList");
        ListView<SummaryRef> summaries = (ListView<SummaryRef>) field("summaryList");
        Button regenerate = (Button) field("regenerateButton");
        Button delete = (Button) field("deleteButton");

        assertThat(regenerate.isDisabled()).isTrue();
        assertThat(delete.isDisabled()).isTrue();

        sessions.getSelectionModel().select(session);
        awaitJfx();
        assertThat(summaries.getItems()).hasSize(1);
        assertThat(regenerate.isDisabled()).isTrue();

        summaries.getSelectionModel().select(summary);

        assertThat(regenerate.isDisabled()).isFalse();
        assertThat(delete.isDisabled()).isFalse();
    }

    @Test
    void createButtonRequiresSelectedSession() throws Exception {
        when(sessionListService.recent(SessionListView.RECENT_LIMIT)).thenReturn(List.of());

        view.refresh();
        awaitJfx();

        Button create = (Button) field("createButton");
        assertThat(create.isDisabled()).isTrue();
    }

    private Object field(String name) throws Exception {
        Field field = SessionListView.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(view);
    }
}
