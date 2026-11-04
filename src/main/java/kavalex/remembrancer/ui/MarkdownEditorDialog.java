package kavalex.remembrancer.ui;

import javafx.animation.PauseTransition;
import javafx.geometry.Insets;
import javafx.geometry.Orientation;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.SplitPane;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.web.WebView;
import javafx.stage.Modality;
import javafx.stage.Stage;
import javafx.util.Duration;
import kavalex.remembrancer.i18n.I18n;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.commonmark.node.Node;
import org.commonmark.parser.Parser;
import org.commonmark.renderer.html.HtmlRenderer;
import org.fxmisc.richtext.CodeArea;
import org.springframework.stereotype.Component;

import java.util.function.Consumer;

/**
 * Модальный Markdown-редактор с живым предпросмотром (шаг 05-09, FR-EDIT-01, D-UI-EDITOR).
 *
 * <p>Слева — {@link CodeArea} (RichTextFX: он нормально держит документы в сотни строк,
 * в отличие от {@code TextArea} с его однострочным буфером), справа — {@link WebView}
 * с HTML, отрендеренным commonmark. Правка предпросмотра дебаунсится на 250 мс:
 * полный ре-рендер HTML на каждое нажатие клавиши заметно подтормаживает на длинных
 * документах.
 *
 * <p>Диалог ничего не знает о БД: по кнопке «Сохранить» он лишь передаёт текст в колбэк
 * {@code onSave}, а сохранение (транзакция, пересчёт эмбеддинга) выполняет вызывающий —
 * обычно {@link EditCoordinator} на {@code chatExecutor}.
 *
 * <p>Безопасность: {@link HtmlRenderer} собирается с {@code escapeHtml(true)}, а сырой
 * HTML из Markdown не встраивается в страницу; внешние ресурсы не загружаются —
 * {@code WebView} показывает только сгенерированную строку через {@code loadContent}.
 */
@Component
@Slf4j
@RequiredArgsConstructor
public class MarkdownEditorDialog {

    /** Ширина окна редактора. */
    private static final double WIDTH = 900;

    /** Высота окна редактора. */
    private static final double HEIGHT = 650;

    /** Задержка перед перерисовкой предпросмотра. */
    private static final Duration PREVIEW_DELAY = Duration.millis(250);

    private static final String PAGE_STYLE = """
            body { font-family: -apple-system, "Segoe UI", sans-serif; font-size: 14px;
                   margin: 12px; line-height: 1.5; }
            h1, h2, h3 { margin-top: 0.8em; }
            code { background: #f0f0f0; padding: 0 3px; border-radius: 3px; }
            pre { background: #f6f6f6; padding: 8px; border-radius: 4px; overflow-x: auto; }
            blockquote { border-left: 3px solid #ccc; margin-left: 0; padding-left: 10px;
                         color: #555; }
            """;

    private final I18n i18n;

    private final Parser parser = Parser.builder().build();

    private final HtmlRenderer renderer = HtmlRenderer.builder().escapeHtml(true).build();

    /**
     * Показывает модальный редактор.
     *
     * @param title    заголовок окна (уже локализованный)
     * @param markdown исходное содержимое
     * @param onSave   получает отредактированный текст в FX-потоке
     */
    public void show(String title, String markdown, Consumer<String> onSave) {
        String initial = markdown == null ? "" : markdown;

        CodeArea codeArea = new CodeArea();
        codeArea.replaceText(initial);
        codeArea.setStyle("-fx-font-family: monospace; -fx-font-size: 13px;");

        WebView preview = new WebView();
        preview.setContextMenuEnabled(false);

        PauseTransition debounce = new PauseTransition(PREVIEW_DELAY);
        debounce.setOnFinished(e -> preview.getEngine().loadContent(render(codeArea.getText())));
        codeArea.textProperty().addListener((obs, oldText, newText) -> {
            debounce.playFromStart();
        });
        preview.getEngine().loadContent(render(initial));

        SplitPane split = new SplitPane(codeArea, preview);
        split.setOrientation(Orientation.HORIZONTAL);
        split.setDividerPositions(0.5);

        Button saveButton = new Button(i18n.get("edit.save"));
        Button cancelButton = new Button(i18n.get("edit.cancel"));
        Label hint = new Label(i18n.get("edit.preview.hint"));

        Stage stage = new Stage();
        stage.initModality(Modality.APPLICATION_MODAL);
        stage.setTitle(title);

        saveButton.setOnAction(e -> {
            String text = codeArea.getText();
            stage.close();
            onSave.accept(text);
        });
        cancelButton.setOnAction(e -> stage.close());

        HBox buttons = new HBox(hint, saveButton, cancelButton);
        buttons.setSpacing(8);
        buttons.setPadding(new Insets(8));
        HBox.setHgrow(hint, Priority.ALWAYS);

        BorderPane root = new BorderPane();
        root.setCenter(split);
        root.setBottom(buttons);

        stage.setScene(new Scene(root, WIDTH, HEIGHT));
        log.debug("Открыт Markdown-редактор: заголовок={}, длина={}", title, initial.length());
        stage.showAndWait();
        debounce.stop();
    }

    /**
     * Markdown → HTML-страница с минимальными стилями.
     *
     * <p>Пакетно-приватный, чтобы тест мог проверить рендер без запуска окна.
     */
    String render(String markdown) {
        Node document = parser.parse(markdown == null ? "" : markdown);
        String body = renderer.render(document);
        return "<html><head><meta charset=\"utf-8\"><style>" + PAGE_STYLE
                + "</style></head><body>" + body + "</body></html>";
    }
}
