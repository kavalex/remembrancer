package kavalex.remembrancer.ui;

import javafx.application.Platform;
import javafx.scene.control.Button;
import javafx.scene.control.ListView;
import kavalex.remembrancer.i18n.I18n;
import kavalex.remembrancer.services.ArtifactService;
import kavalex.remembrancer.services.ArtifactService.ArtifactRef;
import kavalex.remembrancer.services.TopicUiService;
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
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

/**
 * Тест шага 05-02: выбор артефакта включает «Удалить» и «Перепривязать».
 *
 * <p>Регрессия из {@code SessionListView} (04-audit-fixup/02) не повторяется —
 * {@code updateButtons()} вызывается и из listener'а выбора.
 */
@ExtendWith(MockitoExtension.class)
class ArtifactListViewTest {

    private static final AtomicBoolean TOOLKIT_STARTED = new AtomicBoolean(false);

    @Mock
    private I18n i18n;
    @Mock
    private ArtifactService artifactService;
    @Mock
    private TopicUiService topicUiService;
    @Mock
    private TaskExecutor executor;
    @Mock
    private EditCoordinator editCoordinator;

    private ArtifactListView view;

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
        lenient().when(i18n.get(anyString(), any()))
                .thenAnswer(call -> call.getArgument(0) + " " + call.getArgument(1));
        lenient().doAnswer(invocation -> {
            Runnable runnable = invocation.getArgument(0);
            runnable.run();
            return null;
        }).when(executor).execute(any(Runnable.class));
        view = new ArtifactListView(i18n, artifactService, topicUiService, editCoordinator, executor);
    }

    @Test
    @SuppressWarnings("unchecked")
    void selectingArtifactEnablesDeleteAndReassign() throws Exception {
        ArtifactRef ref = new ArtifactRef("ar-1", "Счёт за март", "note",
                Instant.parse("2026-01-01T10:00:00Z"));
        when(artifactService.recent(ArtifactListView.RECENT_LIMIT)).thenReturn(List.of(ref));
        lenient().when(artifactService.findDetail("ar-1")).thenReturn(Optional.empty());

        view.refresh();
        awaitJfx();

        ListView<ArtifactRef> list = (ListView<ArtifactRef>) field("list");
        Button delete = (Button) field("deleteButton");
        Button reassign = (Button) field("reassignButton");

        assertThat(delete.isDisabled()).isTrue();
        assertThat(reassign.isDisabled()).isTrue();

        list.getSelectionModel().select(ref);
        awaitJfx();

        assertThat(delete.isDisabled()).isFalse();
        assertThat(reassign.isDisabled()).isFalse();
    }

    @Test
    void emptyListKeepsActionsDisabled() throws Exception {
        when(artifactService.recent(ArtifactListView.RECENT_LIMIT)).thenReturn(List.of());

        view.refresh();
        awaitJfx();

        assertThat(((Button) field("deleteButton")).isDisabled()).isTrue();
        assertThat(((Button) field("reassignButton")).isDisabled()).isTrue();
    }

    /**
     * Прокачивает очередь FX-потока: {@link FxTasks} доставляет результат через
     * {@code Platform.runLater} из обработчика {@link javafx.concurrent.Task}.
     */
    private void awaitJfx() throws InterruptedException {
        for (int i = 0; i < 3; i++) {
            CountDownLatch latch = new CountDownLatch(1);
            Platform.runLater(latch::countDown);
            assertThat(latch.await(5, TimeUnit.SECONDS)).isTrue();
        }
    }

    private Object field(String name) throws Exception {
        Field field = ArtifactListView.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(view);
    }
}
