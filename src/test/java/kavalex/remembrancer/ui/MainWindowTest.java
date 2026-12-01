package kavalex.remembrancer.ui;

import javafx.application.Platform;
import javafx.stage.Stage;
import kavalex.remembrancer.i18n.I18n;
import kavalex.remembrancer.llm.LlmRuntimeInfo;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;

/**
 * Тесты реакции главного окна на факт завершения (05-audit-51).
 *
 * <p>Проверяется контракт второго события: получив {@link ShutdownCompletedEvent},
 * окно скрывается и приложение просит выход. {@code Platform.exit()} гасит JavaFX для
 * всего JVM и необратим, поэтому он подменён через {@link MainWindow#exitApplication()} —
 * иначе этот тест сломал бы все последующие UI-тесты в том же процессе.
 *
 * <p>Окно собирается вручную: {@code onMainWindowReady} строит весь UI и здесь не нужен,
 * достаточно поля {@code stage}. Оно приватное — выставляется рефлексией, как и
 * {@code streamLock} в {@code ChatStreamCoordinatorTest}.
 */
class MainWindowTest {

    @BeforeAll
    static void initToolkit() throws InterruptedException {
        CountDownLatch started = new CountDownLatch(1);
        try {
            Platform.startup(started::countDown);
        } catch (IllegalStateException alreadyStarted) {
            started.countDown();
        }
        assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
    }

    private MainWindow mainWindowWith(Stage stage) throws Exception {
        MainWindow window = new MainWindow(
                mock(I18n.class),
                mock(ChatView.class),
                mock(StatusBar.class),
                mock(SummaryView.class),
                mock(TopicTreeView.class),
                mock(SessionListView.class),
                mock(ArtifactListView.class),
                mock(KnowledgeListView.class),
                mock(LlmRuntimeInfo.class),
                mock(OverlayBlocker.class));
        setField(window, "stage", stage);
        return window;
    }

    @Test
    void onShutdownCompleted_hidesStageAndRequestsExit() throws Exception {
        Stage stage = mock(Stage.class);
        MainWindow window = spy(mainWindowWith(stage));
        doNothing().when(window).exitApplication();

        window.onShutdownCompleted(new ShutdownCompletedEvent(this));

        verify(stage, timeout(5_000)).hide();
        verify(window, timeout(5_000)).exitApplication();
    }

    /** До {@code MainWindowReady} окна ещё нет: событие не должно падать на {@code null}. */
    @Test
    void onShutdownCompleted_withoutStage_stillRequestsExit() throws Exception {
        MainWindow window = spy(mainWindowWith(null));
        doNothing().when(window).exitApplication();

        window.onShutdownCompleted(new ShutdownCompletedEvent(this));

        verify(window, timeout(5_000)).exitApplication();
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        Field field = MainWindow.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }
}
