package kavalex.remembrancer.ui;

import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.control.TextArea;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import kavalex.remembrancer.i18n.I18n;
import kavalex.remembrancer.services.SummaryDetail;
import kavalex.remembrancer.services.SummaryRef;
import kavalex.remembrancer.services.SummaryService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Optional;

/**
 * Read-only панель сохранённых L1-саммари (шаг 02-05, FR-M-02/03, NFR-U-01).
 *
 * <p>Слева — плоский список {@link SummaryRef}, отсортированный по {@code created DESC}
 * (LIMIT = {@link #RECENT_LIMIT} = 50). По клику — детальное содержимое {@link SummaryDetail}
 * в read-only {@code TextArea}. UI получает только DTO из {@code services}-слоя
 * (граница {@code ui ∤ storage}, ENGINEERING §1).
 *
 * <p>Контролы создаются лениво в {@link #getRoot()} — Spring создаёт бин раньше,
 * чем инициализируется JavaFX toolkit (см. {@link ChatView}).
 */
@Component
@Slf4j
@RequiredArgsConstructor
public class SummaryView {

    /** Жёсткий лимит списка — не грузить всю таблицу (шаг 02-05 §5). */
    public static final int RECENT_LIMIT = 50;

    private final I18n i18n;
    private final SummaryService summaryService;

    private BorderPane root;
    private ListView<SummaryRef> list;
    private TextArea detailArea;
    private Label statusLabel;
    private boolean built;

    public BorderPane getRoot() {
        ensureBuilt();
        return root;
    }

    /**
     * Перечитывает список саммари из БД.
     *
     * <p>Вызывается из {@link MainWindow} по {@link MainWindowReadyEvent}
     * и по кнопке «Обновить».
     */
    public void refresh() {
        ensureBuilt();
        java.util.List<SummaryRef> items = summaryService.recentSummaries(RECENT_LIMIT);
        list.getItems().setAll(items);
        if (items.isEmpty()) {
            statusLabel.setText(i18n.get("summary.list.empty"));
        } else {
            statusLabel.setText(items.size() + " " + i18n.get("summary.count.suffix"));
        }
    }

    private void ensureBuilt() {
        if (built) {
            return;
        }
        Label title = new Label(i18n.get("summary.panel.title"));
        title.setStyle("-fx-font-weight: bold;");

        list = new ListView<>();
        list.setPrefWidth(300);
        list.setCellFactory(v -> new javafx.scene.control.ListCell<>() {
            @Override
            protected void updateItem(SummaryRef item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) {
                    setText(null);
                } else {
                    String formatted = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ROOT)
                            .format(LocalDateTime.ofInstant(item.created(), ZoneId.systemDefault()));
                    setText(formatted + " — " + item.snippet());
                }
            }
        });
        list.getSelectionModel().selectedItemProperty().addListener((obs, oldV, newV) -> showDetail(newV));

        Button refreshButton = new Button(i18n.get("summary.refresh"));
        refreshButton.setOnAction(e -> refresh());

        HBox topBar = new HBox(title, refreshButton);
        topBar.setSpacing(8);
        HBox.setHgrow(title, Priority.ALWAYS);

        detailArea = new TextArea();
        detailArea.setEditable(false);
        detailArea.setWrapText(true);
        detailArea.setPrefRowCount(8);
        detailArea.setPromptText(i18n.get("summary.detail.prompt"));

        statusLabel = new Label();

        VBox left = new VBox(topBar, list, statusLabel);
        left.setSpacing(8);
        left.setPadding(new Insets(8));

        root = new BorderPane();
        root.setTop(left);
        root.setCenter(detailArea);
        BorderPane.setMargin(detailArea, new Insets(0, 8, 8, 8));

        built = true;
    }

    private void showDetail(SummaryRef ref) {
        if (ref == null) {
            detailArea.clear();
            return;
        }
        Optional<SummaryDetail> detail = summaryService.findDetail(ref.summaryId());
        if (detail.isEmpty()) {
            detailArea.setText(i18n.get("summary.detail.missing"));
            return;
        }
        SummaryDetail d = detail.get();
        String header = i18n.get("summary.detail.title", formatDate(d.created())) + "\n\n";
        detailArea.setText(header + d.content());
    }

    private static String formatDate(Instant instant) {
        return DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ROOT)
                .format(LocalDateTime.ofInstant(instant, ZoneId.systemDefault()));
    }
}
