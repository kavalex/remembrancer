package kavalex.remembrancer.ui;

import javafx.application.Platform;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.TextField;
import javafx.stage.Stage;
import kavalex.remembrancer.i18n.I18n;
import kavalex.remembrancer.llm.LlmRuntimeInfo;
import kavalex.remembrancer.services.SummaryRegenerationService;
import kavalex.remembrancer.services.SummaryService;
import kavalex.remembrancer.services.TopicUiService;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.task.TaskExecutor;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Вёрстка главного окна под реальным размером сцены (05-audit-57).
 *
 * <p>Регресс, найденный живым прогоном: при окне 1280×800 поле ввода уезжало за нижнюю
 * границу сцены, и пользователь видел окно без возможности напечатать. Причина — не
 * {@code ChatView}, а левая колонка: {@code SplitPane} складывает минимальные высоты
 * детей ({@code TreeView} + {@code ListView}), и {@code BorderPane} растягивал центр до
 * ~1003 px при доступных ~743, выдавливая нижнюю панель наружу.
 *
 * <p>Поэтому тест собирает окно целиком — с настоящими {@link ChatView},
 * {@link TopicTreeView} и {@link SummaryView}, — а не изолированный {@code ChatView}:
 * изолированная проверка этот дефект не воспроизводит и создавала ложную уверенность.
 */
class MainWindowLayoutTest {

    private static final AtomicBoolean TOOLKIT_STARTED = new AtomicBoolean(false);

    @BeforeAll
    static void initToolkit() throws Exception {
        if (TOOLKIT_STARTED.compareAndSet(false, true)) {
            CountDownLatch latch = new CountDownLatch(1);
            try {
                Platform.startup(latch::countDown);
            } catch (IllegalStateException alreadyStarted) {
                latch.countDown();
            }
            latch.await(5, TimeUnit.SECONDS);
            // Иначе JavaFX гасит toolkit после скрытия последнего окна и runLater не выполняется.
            Platform.runLater(() -> Platform.setImplicitExit(false));
        }
    }

    @Test
    void inputField_staysInsideScene_atDefaultWindowSize() throws Exception {
        LayoutProbe probe = showMainWindow(1280, 800);

        assertThat(probe.inputVisible()).as("поле ввода должно быть видимо").isTrue();
        assertThat(probe.inputBottom())
                .as("нижняя граница поля ввода (%s) должна быть внутри окна (%s)",
                        probe.inputBottom(), probe.height())
                .isLessThanOrEqualTo(probe.height());
    }

    /**
     * Минимальный размер окна ({@code MainWindow}: 800×600) — тот случай, где дефект
     * проявлялся сильнее всего: левая колонка растягивала центр почти вдвое.
     */
    @Test
    void inputField_staysInsideScene_atMinimumWindowSize() throws Exception {
        LayoutProbe probe = showMainWindow(800, 600);

        assertThat(probe.inputVisible()).isTrue();
        assertThat(probe.inputBottom()).isLessThanOrEqualTo(probe.height());
    }

    /** Снимок геометрии, снятый на FX-потоке. */
    private record LayoutProbe(double height, double inputBottom, boolean inputVisible) {
    }

    private LayoutProbe showMainWindow(double width, double height) throws Exception {
        I18n i18n = mock(I18n.class);
        when(i18n.get(anyString())).thenAnswer(call -> "<" + call.getArgument(0) + ">");
        when(i18n.get(anyString(), any())).thenAnswer(call -> "<msg>");

        TaskExecutor inlineExecutor = mock(TaskExecutor.class);
        doAnswer(invocation -> {
            ((Runnable) invocation.getArgument(0)).run();
            return null;
        }).when(inlineExecutor).execute(any(Runnable.class));

        TopicUiService topicUiService = mock(TopicUiService.class);
        when(topicUiService.activeTopics()).thenReturn(List.of());
        when(topicUiService.findById(anyString())).thenReturn(null);

        SummaryService summaryService = mock(SummaryService.class);
        when(summaryService.recentSummaries(anyInt())).thenReturn(List.of());

        TopicTreeView topicTreeView = new TopicTreeView(i18n, topicUiService, inlineExecutor);
        SummaryView summaryView = new SummaryView(i18n, summaryService,
                mock(SummaryRegenerationService.class), topicUiService,
                mock(EditCoordinator.class), inlineExecutor);

        MainWindow window = new MainWindow(i18n,
                new ChatView(i18n),
                new StatusBar(i18n),
                summaryView,
                topicTreeView,
                mock(SessionListView.class),
                mock(ArtifactListView.class),
                mock(KnowledgeListView.class),
                mock(LlmRuntimeInfo.class),
                new OverlayBlocker(i18n));

        CountDownLatch done = new CountDownLatch(1);
        LayoutProbe[] result = new LayoutProbe[1];
        Throwable[] failure = new Throwable[1];

        Runnable task = () -> {
            try {
                Stage stage = new Stage();
                window.onMainWindowReady(new MainWindowReadyEvent(stage,
                        mock(ConfigurableApplicationContext.class)));
                // MainWindow создаёт Scene с фиксированным 1280×800. Чтобы проверить другой
                // размер, дерево переносится в новую сцену: Scene сама ресайзит корень,
                // уважая его минимальный размер — ровно то поведение, которое давало
                // выезд панели ввода за границу окна.
                Parent root = stage.getScene().getRoot();
                stage.getScene().setRoot(new javafx.scene.layout.StackPane());
                stage.setScene(new Scene(root, width, height));
                root.applyCss();
                root.layout();

                TextField input = (TextField) stage.getScene().getRoot().lookupAll(".text-field")
                        .stream()
                        .filter(TextField.class::isInstance)
                        .findFirst()
                        .orElseThrow(() -> new IllegalStateException("поле ввода не найдено"));
                double bottom = input.localToScene(input.getBoundsInLocal()).getMaxY();
                result[0] = new LayoutProbe(stage.getScene().getHeight(), bottom, input.isVisible());
                stage.hide();
            } catch (Throwable ex) {
                failure[0] = ex;
            } finally {
                done.countDown();
            }
        };

        Platform.runLater(task);
        assertThat(done.await(15, TimeUnit.SECONDS)).as("FX-поток не ответил").isTrue();
        if (failure[0] != null) {
            throw new IllegalStateException(failure[0]);
        }
        return result[0];
    }
}
