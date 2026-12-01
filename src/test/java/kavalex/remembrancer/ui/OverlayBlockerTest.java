package kavalex.remembrancer.ui;

import javafx.application.Platform;
import javafx.scene.layout.StackPane;
import kavalex.remembrancer.i18n.I18n;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

/**
 * Тест шага 06-06: UI блокируется только на {@code archive}, {@code summarize},
 * {@code persist} и не блокируется на шагах рефлексии (I-23,
 * D-REFLECTION-NON-BLOCKING-UI).
 */
class OverlayBlockerTest {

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

    @Test
    void blockingStepsBlockTheUi() throws Exception {
        assertBlocked("archive", true);
        assertBlocked("summarize", true);
        assertBlocked("persist", true);
    }

    @Test
    void reflectionStepsDoNotBlockTheUi() throws Exception {
        assertBlocked("reflect-L1", false);
        assertBlocked("reflect-L2", false);
        assertBlocked("reflect-L3", false);
        assertBlocked("reflect-user", false);
        assertBlocked("reflect-soul", false);
        assertBlocked("reflect-knowledge", false);
    }

    @Test
    void otherStepsDoNotBlockTheUi() throws Exception {
        assertBlocked("analyze", false);
        assertBlocked("cleanup", false);
        assertBlocked(null, false);
    }

    @Test
    void overlayIsRemovedWhenTheStepEnds() throws Exception {
        OverlayBlocker blocker = blockerWithHost();
        applyOnFx(blocker, "archive");
        assertThat(blocker.isBlocked()).isTrue();

        applyOnFx(blocker, null);
        assertThat(blocker.isBlocked()).isFalse();
    }

    @Test
    void stepChangeEventReachesTheBlocker() throws Exception {
        OverlayBlocker blocker = blockerWithHost();
        CountDownLatch done = new CountDownLatch(1);
        Platform.runLater(() -> {
            blocker.onStepChanged(new kavalex.remembrancer.services.ProcessingStepChanged("archive"));
            done.countDown();
        });
        assertThat(done.await(5, TimeUnit.SECONDS)).isTrue();
        awaitFx();

        assertThat(blocker.isBlocked()).isTrue();
    }

    private void assertBlocked(String step, boolean expected) throws Exception {
        OverlayBlocker blocker = blockerWithHost();
        applyOnFx(blocker, step);
        assertThat(blocker.isBlocked()).isEqualTo(expected);
    }

    private OverlayBlocker blockerWithHost() throws Exception {
        I18n i18n = mock(I18n.class);
        lenient().when(i18n.get(anyString())).thenAnswer(call -> call.getArgument(0));
        OverlayBlocker blocker = new OverlayBlocker(i18n);
        CountDownLatch done = new CountDownLatch(1);
        Platform.runLater(() -> {
            blocker.attach(new StackPane());
            done.countDown();
        });
        assertThat(done.await(5, TimeUnit.SECONDS)).isTrue();
        awaitFx();
        return blocker;
    }

    private void applyOnFx(OverlayBlocker blocker, String step) throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        Platform.runLater(() -> {
            blocker.apply(step);
            done.countDown();
        });
        assertThat(done.await(5, TimeUnit.SECONDS)).isTrue();
        awaitFx();
    }

    private void awaitFx() throws InterruptedException {
        CountDownLatch done = new CountDownLatch(1);
        Platform.runLater(done::countDown);
        assertThat(done.await(5, TimeUnit.SECONDS)).isTrue();
    }
}
