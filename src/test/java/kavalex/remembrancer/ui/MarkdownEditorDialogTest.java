package kavalex.remembrancer.ui;

import javafx.application.Platform;
import kavalex.remembrancer.i18n.I18n;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;

/**
 * Тесты {@link MarkdownEditorDialog} (шаг 05-09, FR-EDIT-01).
 *
 * <p>Окно не открывается: проверяется рендеринг Markdown в HTML, который показывает
 * {@code WebView}. Отдельно фиксируется требование экранирования сырого HTML —
 * документ редактируется вручную и не должен исполнять встроенные теги.
 */
@ExtendWith(MockitoExtension.class)
class MarkdownEditorDialogTest {

    private static final AtomicBoolean TOOLKIT_STARTED = new AtomicBoolean(false);

    @Mock
    private I18n i18n;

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

    private MarkdownEditorDialog dialog() {
        lenient().when(i18n.get(anyString())).thenAnswer(call -> call.getArgument(0));
        return new MarkdownEditorDialog(i18n);
    }

    @Test
    void render_markdownHeadingBecomesHtmlHeading() {
        String html = dialog().render("## Раздел\n\nтекст");

        assertThat(html).contains("<h2>Раздел</h2>");
        assertThat(html).contains("текст");
    }

    @Test
    void render_escapesRawHtmlTags() {
        String html = dialog().render("<script>alert(1)</script>");

        assertThat(html).doesNotContain("<script>alert(1)</script>");
        assertThat(html).contains("&lt;script&gt;");
    }

    @Test
    void render_emptyMarkdownProducesValidPage() {
        String html = dialog().render("");

        assertThat(html).startsWith("<html>").endsWith("</body></html>");
    }

    @Test
    void render_nullMarkdownTreatedAsEmpty() {
        String html = dialog().render(null);

        assertThat(html).contains("<body>");
    }
}
