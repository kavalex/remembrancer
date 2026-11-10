package kavalex.remembrancer.ui;

import javafx.application.Platform;
import javafx.scene.Scene;
import javafx.scene.control.ListView;
import javafx.scene.control.TextArea;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import kavalex.remembrancer.i18n.I18n;
import kavalex.remembrancer.services.SummaryRegenerationService;
import kavalex.remembrancer.services.SummaryService;
import kavalex.remembrancer.services.TopicUiService;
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
 * Вёрстка панели саммари (05-audit-59).
 *
 * <p>Регресс, найденный живым прогоном: {@code list} и {@code detailArea} делили высоту
 * через {@code BorderPane(top, center)}, и {@code ListView} забирал всю вычисленную высоту
 * (332 px из 441 при окне 1280×800). Текстовому полю саммари оставалось 39 px — полоска,
 * в которой не видно ни строки. Пользователь видит список, но не видит саммари.
 *
 * <p>Тест проверяет контракт панели, а не пиксели окна: при высоте панели, равной той, что
 * даёт левая колонка главного окна (около 440 px), оба региона получают осмысленную долю.
 */
class SummaryViewLayoutTest {

    private static final AtomicBoolean TOOLKIT_STARTED = new AtomicBoolean(false);

    /** Высота панели саммари в левой колонке при сцене 1280×800 (замер). */
    private static final double PANEL_HEIGHT = 440;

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
            Platform.runLater(() -> Platform.setImplicitExit(false));
        }
    }

    @Test
    void detailAreaGetsSubstantialShareOfPanel() throws Exception {
        Layout layout = layoutPanel(PANEL_HEIGHT);

        assertThat(layout.detailHeight())
                .as("поле саммари (%s) не должно сжиматься до полоски при панели %s",
                        layout.detailHeight(), PANEL_HEIGHT)
                .isGreaterThan(PANEL_HEIGHT * 0.3);
        assertThat(layout.listHeight())
                .as("список саммари (%s) должен остаться читаемым", layout.listHeight())
                .isGreaterThan(PANEL_HEIGHT * 0.2);
    }

    /** Высота панели в минимальном окне 800×600: меньше места, но оба региона видны. */
    @Test
    void detailAreaStaysVisibleInSmallPanel() throws Exception {
        Layout layout = layoutPanel(320);

        assertThat(layout.detailHeight()).isGreaterThan(60);
        assertThat(layout.listHeight()).isGreaterThan(60);
    }

    private record Layout(double listHeight, double detailHeight) {
    }

    private Layout layoutPanel(double panelHeight) throws Exception {
        I18n i18n = mock(I18n.class);
        when(i18n.get(anyString())).thenAnswer(call -> "<" + call.getArgument(0) + ">");
        when(i18n.get(anyString(), any())).thenAnswer(call -> "<msg>");

        TaskExecutor inline = mock(TaskExecutor.class);
        doAnswer(invocation -> {
            ((Runnable) invocation.getArgument(0)).run();
            return null;
        }).when(inline).execute(any(Runnable.class));

        TopicUiService topicUiService = mock(TopicUiService.class);
        SummaryService summaryService = mock(SummaryService.class);
        when(summaryService.recentSummaries(anyInt())).thenReturn(List.of());

        SummaryView view = new SummaryView(i18n, summaryService,
                mock(SummaryRegenerationService.class), topicUiService,
                mock(EditCoordinator.class), inline);

        CountDownLatch done = new CountDownLatch(1);
        Layout[] result = new Layout[1];
        Throwable[] failure = new Throwable[1];

        Platform.runLater(() -> {
            try {
                Scene scene = new Scene(view.getRoot(), 500, panelHeight);
                // Как в MainWindow: панель не должна раздуваться своим содержимым.
                view.getRoot().setMinHeight(0);
                view.getRoot().applyCss();
                view.getRoot().layout();

                ListView<?> list = (ListView<?>) view.getRoot().lookupAll(".list-view")
                        .iterator().next();
                TextArea detail = (TextArea) view.getRoot().lookupAll(".text-area").stream()
                        .filter(TextArea.class::isInstance)
                        .findFirst()
                        .orElseThrow(() -> new IllegalStateException("поле саммари не найдено"));
                assertThat(scene.getHeight()).isEqualTo(panelHeight);
                result[0] = new Layout(list.getHeight(), detail.getHeight());
            } catch (Throwable ex) {
                failure[0] = ex;
            } finally {
                done.countDown();
            }
        });

        assertThat(done.await(15, TimeUnit.SECONDS)).as("FX-поток не ответил").isTrue();
        if (failure[0] != null) {
            throw new IllegalStateException(failure[0]);
        }
        return result[0];
    }
}
