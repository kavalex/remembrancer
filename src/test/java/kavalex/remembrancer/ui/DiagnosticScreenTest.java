package kavalex.remembrancer.ui;

import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.layout.VBox;
import kavalex.remembrancer.i18n.I18n;
import kavalex.remembrancer.services.CheckCategory;
import kavalex.remembrancer.services.CheckItem;
import kavalex.remembrancer.services.CheckStatus;
import kavalex.remembrancer.services.StartupChecker;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.core.task.TaskExecutor;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

/**
 * Тест шага 06-02: экран диагностики показывает конкретную инструкцию из
 * {@link CheckItem} (и падает back на бандл, если поле не заполнено).
 */
class DiagnosticScreenTest {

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
    void checkItemInstructionIsShown() throws Exception {
        DiagnosticScreen screen = screen();
        CheckItem item = new CheckItem("llm", CheckCategory.CRITICAL, CheckStatus.FAIL,
                "llm: Ollama недоступна", "Запустите Ollama командой `ollama serve`");

        assertThat(rendered(screen, item)).contains("Запустите Ollama командой `ollama serve`");
    }

    @Test
    void bundleInstructionIsFallback() throws Exception {
        DiagnosticScreen screen = screen();
        CheckItem item = new CheckItem("llm", CheckCategory.CRITICAL, CheckStatus.FAIL,
                "llm: Ollama недоступна");

        assertThat(rendered(screen, item)).contains("старый текст из бандла");
    }

    @Test
    void successfulCheckHasNoInstruction() throws Exception {
        DiagnosticScreen screen = screen();
        CheckItem item = new CheckItem("llm", CheckCategory.CRITICAL, CheckStatus.OK, "llm: OK");

        assertThat(rendered(screen, item)).doesNotContain("старый текст из бандла");
    }

    private DiagnosticScreen screen() {
        I18n i18n = mock(I18n.class);
        lenient().when(i18n.get("diagnostic.check.llm")).thenReturn("LLM");
        lenient().when(i18n.get("error.llm")).thenReturn("старый текст из бандла");
        return new DiagnosticScreen(mock(StartupChecker.class), i18n,
                mock(TaskExecutor.class));
    }

    private String rendered(DiagnosticScreen screen, CheckItem item) throws Exception {
        VBox box = onFx(() -> screen.renderItem(item));
        return box.getChildren().stream()
                .map(DiagnosticScreenTest::text)
                .collect(Collectors.joining(" | "));
    }

    private static String text(Node node) {
        return node instanceof Label label ? label.getText() : "";
    }

    private <T> T onFx(Supplier<T> supplier) throws InterruptedException {
        AtomicReference<T> result = new AtomicReference<>();
        CountDownLatch latch = new CountDownLatch(1);
        Platform.runLater(() -> {
            result.set(supplier.get());
            latch.countDown();
        });
        assertTrue(latch.await(5, TimeUnit.SECONDS), "FX-поток не ответил");
        return result.get();
    }
}
