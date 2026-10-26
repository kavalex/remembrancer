package kavalex.remembrancer.ui;

import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.TextInputDialog;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import kavalex.remembrancer.i18n.I18n;
import kavalex.remembrancer.ui.TopicOption;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Главный чат-компонент (шаг 00-07): история сообщений, поле ввода, кнопка
 * «Отправить» и строка ошибок. Компонент только готовит UI — вся логика вызова
 * LLM находится в {@link ChatController}.
 *
 * <p>JavaFX-контролы создаются лениво, при первом обращении к {@link #getRoot()},
 * а не в конструкторе: Spring создаёт бин раньше, чем инициализируется JavaFX
 * toolkit, и создание контролов до этого падает.
 */
@Component
@RequiredArgsConstructor
public class ChatView {

    private final I18n i18n;

    private static final String ERROR_STYLE = "-fx-text-fill: #b00020;";
    private static final String INFO_STYLE = "-fx-text-fill: #2e7d32;";

    private Runnable sendAction;
    private Runnable endSessionAction;
    private java.util.function.BiConsumer<String, Runnable> topicCreateRequest;
    private java.util.function.Consumer<String> topicAssignRequest;
    private Runnable topicClearRequest;
    private boolean built;
    private boolean assistantLineStarted;

    private TextArea historyArea;
    private TextField inputField;
    private Button sendButton;
    private Button endSessionButton;
    private Label errorLabel;
    private Label topicHeaderLabel;
    private HBox topicChoiceRow;
    private VBox centerBox;
    private BorderPane root;

    /**
     * Регистрирует действие отправки (кнопка и клавиша Enter).
     */
    public void onSend(Runnable action) {
        this.sendAction = action;
        if (built) {
            wireSend();
        }
    }

    /**
     * Регистрирует действие завершения сессии (кнопка «Завершить сессию», шаг 01-04).
     */
    public void onEndSession(Runnable action) {
        this.endSessionAction = action;
        if (built) {
            wireEndSession();
        }
    }

    public BorderPane getRoot() {
        ensureBuilt();
        return root;
    }

    public void requestTopicHeaderRefresh() {
        ensureBuilt();
        if (topicClearRequest != null) {
            // placeholder hook not used
        }
    }

    /**
     * Читает и очищает поле ввода. Пустой/пробельный ввод не изменяет историю —
     * вызывающий код должен проверить результат.
     */
    public String consumeInput() {
        ensureBuilt();
        String text = inputField.getText();
        if (text == null || text.isBlank()) {
            return "";
        }
        inputField.clear();
        return text.trim();
    }

    public void appendUser(String text) {
        ensureBuilt();
        historyArea.appendText(i18n.get("chat.user.prefix") + " " + text + "\n");
    }

    /**
     * Used by Phase 2 — on-demand summarization.
     */
    public void appendAssistant(String text) {
        ensureBuilt();
        historyArea.appendText(i18n.get("chat.assistant.prefix") + " " + text + "\n");
    }

    /**
     * Дописывает фрагмент потокового ответа ассистента (шаг 01-02, FR-D-03).
     *
     * <p>При первом фрагменте выводится префикс ассистента; последующие фрагменты
     * только дописывают текст. Строка закрывается {@link #endAssistant()}.
     */
    public void appendAssistantChunk(String chunk) {
        ensureBuilt();
        if (!assistantLineStarted) {
            historyArea.appendText(i18n.get("chat.assistant.prefix") + " ");
            assistantLineStarted = true;
        }
        historyArea.appendText(chunk);
    }

    /**
     * Закрывает текущую строку ассистента (перевод строки), сбрасывает флаг.
     * Безопасно вызывать, если строка не начиналась.
     */
    public void endAssistant() {
        ensureBuilt();
        if (assistantLineStarted) {
            historyArea.appendText("\n");
            assistantLineStarted = false;
        }
    }

    public void showError(String text) {
        ensureBuilt();
        errorLabel.setStyle(ERROR_STYLE);
        errorLabel.setText(i18n.get("chat.error.llm") + ": " + text);
    }

    /**
     * Информационное сообщение (зелёное) без префикса ошибки — например, «сессия
     * завершена» (шаг 01-04).
     */
    public void showInfo(String text) {
        ensureBuilt();
        errorLabel.setStyle(INFO_STYLE);
        errorLabel.setText(text);
    }

    /**
     * Ошибка завершения сессии (шаг 01-04): красная строка без префикса {@code chat.error.llm}.
     */
    public void showSessionError(String text) {
        ensureBuilt();
        errorLabel.setStyle(ERROR_STYLE);
        errorLabel.setText(text);
    }

    public void clearError() {
        ensureBuilt();
        errorLabel.setText("");
    }

    public void setBusy(boolean busy) {
        ensureBuilt();
        sendButton.setDisable(busy);
        inputField.setDisable(busy);
        endSessionButton.setDisable(busy);
    }

    public void setTopicHeader(String displayName) {
        ensureBuilt();
        if (displayName == null || displayName.isBlank()) {
            topicHeaderLabel.setText(i18n.get("topic.header.none"));
        } else {
            topicHeaderLabel.setText(i18n.get("topic.header", displayName));
        }
    }

    public void showTopicChoice(List<TopicOption> options) {
        ensureBuilt();
        hideTopicChoice();
        if (options == null || options.isEmpty()) {
            Button create = new Button(i18n.get("topic.choice.create"));
            create.setOnAction(e -> onCreateTopic());
            Button none = new Button(i18n.get("topic.choice.none"));
            none.setOnAction(e -> {
                hideTopicChoice();
                if (topicClearRequest != null) {
                    topicClearRequest.run();
                }
                setTopicHeader(null);
            });
            topicChoiceRow.getChildren().addAll(create, none);
        } else {
            for (TopicOption option : options) {
                Button btn = new Button(option.displayName() != null ? option.displayName() : option.topicId());
                btn.setOnAction(e -> {
                    hideTopicChoice();
                    if (topicAssignRequest != null) {
                        topicAssignRequest.accept(option.topicId());
                    }
                    setTopicHeader(option.displayName() != null ? option.displayName() : option.topicId());
                });
                topicChoiceRow.getChildren().add(btn);
            }
            Button create = new Button(i18n.get("topic.choice.create"));
            create.setOnAction(e -> onCreateTopic());
            Button none = new Button(i18n.get("topic.choice.none"));
            none.setOnAction(e -> {
                hideTopicChoice();
                if (topicClearRequest != null) {
                    topicClearRequest.run();
                }
                setTopicHeader(null);
            });
            topicChoiceRow.getChildren().addAll(create, none);
        }
        topicChoiceRow.setVisible(true);
        topicChoiceRow.setManaged(true);
    }

    public void hideTopicChoice() {
        if (!built) {
            return;
        }
        topicChoiceRow.getChildren().clear();
        topicChoiceRow.setVisible(false);
        topicChoiceRow.setManaged(false);
    }

    private void onCreateTopic() {
        if (!built) {
            return;
        }
        TextInputDialog dialog = new TextInputDialog();
        dialog.setTitle(i18n.get("topic.create.title"));
        dialog.setHeaderText(null);
        dialog.setContentText(i18n.get("topic.create.prompt"));
        java.util.Optional<String> result = dialog.showAndWait();
        result.ifPresent(name -> {
            if (topicCreateRequest != null) {
                topicCreateRequest.accept(name, () -> {
                    Platform.runLater(() -> showSessionError(i18n.get("topic.create.error")));
                });
            }
        });
    }

    /**
     * Регистрирует обработчик создания новой темы (шаг 03-07).
     */
    public void setTopicCreateRequest(java.util.function.BiConsumer<String, Runnable> action) {
        this.topicCreateRequest = action;
    }

    public void setTopicAssignRequest(java.util.function.Consumer<String> action) {
        this.topicAssignRequest = action;
    }

    public void setTopicClearRequest(Runnable action) {
        this.topicClearRequest = action;
    }

    private void wireSend() {
        sendButton.setOnAction(e -> sendAction.run());
        inputField.setOnAction(e -> sendAction.run());
    }

    private void wireEndSession() {
        endSessionButton.setOnAction(e -> endSessionAction.run());
    }

    private void ensureBuilt() {
        if (built) {
            return;
        }
        historyArea = new TextArea();
        historyArea.setEditable(false);
        historyArea.setWrapText(true);
        historyArea.setPrefRowCount(24);

        inputField = new TextField();
        inputField.setPromptText(i18n.get("chat.input.placeholder"));

        sendButton = new Button(i18n.get("chat.send"));
        sendButton.setDefaultButton(true);

        endSessionButton = new Button(i18n.get("session.end.button"));

        errorLabel = new Label();
        errorLabel.setWrapText(true);

        topicHeaderLabel = new Label(i18n.get("topic.header.none"));

        topicChoiceRow = new HBox(6);
        topicChoiceRow.setVisible(false);
        topicChoiceRow.setManaged(false);

        HBox inputRow = new HBox(8, inputField, sendButton, endSessionButton);
        HBox.setHgrow(inputField, Priority.ALWAYS);

        VBox bottom = new VBox(4, topicChoiceRow, inputRow, errorLabel);
        bottom.setStyle("-fx-padding: 8 0 0 0;");

        centerBox = new VBox(4, topicHeaderLabel, historyArea);
        VBox.setVgrow(historyArea, Priority.ALWAYS);

        root = new BorderPane();
        root.setTop(topicHeaderLabel);
        root.setCenter(centerBox);
        root.setBottom(bottom);
        root.setStyle("-fx-padding: 8;");
        BorderPane.setMargin(topicHeaderLabel, new Insets(0, 0, 4, 0));

        built = true;
        if (sendAction != null) {
            wireSend();
        }
        if (endSessionAction != null) {
            wireEndSession();
        }
    }
}
