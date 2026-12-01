package kavalex.remembrancer.ui;

import javafx.application.Platform;
import javafx.geometry.Orientation;
import javafx.scene.Scene;
import javafx.scene.control.SplitPane;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.StackPane;
import javafx.stage.Stage;
import kavalex.remembrancer.i18n.I18n;
import kavalex.remembrancer.llm.LlmRuntimeInfo;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Главное окно приложения (шаги 00-06, чат-форма — 00-07, статус-бар — 01-05,
 * панель саммари — 02-05, экран сессий — 04-03, экран артефактов — 05-02,
 * экран знаний — 05-09). Открывается только после
 * успешного pre-flight — по событию {@link MainWindowReadyEvent}.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MainWindow {

    private final I18n i18n;
    private final ChatView chatView;
    private final StatusBar statusBar;
    private final SummaryView summaryView;
    private final TopicTreeView topicTreeView;
    private final SessionListView sessionListView;
    private final ArtifactListView artifactListView;
    private final KnowledgeListView knowledgeListView;
    private final LlmRuntimeInfo llmRuntimeInfo;
    private final OverlayBlocker overlayBlocker;

    /** Защита от повторной публикации события завершения при повторном закрытии окна. */
    private boolean shuttingDown;

    /** Окно, которое нужно скрыть по завершении сессии; {@code null} до {@code MainWindowReady}. */
    private Stage stage;

    @EventListener
    public void onMainWindowReady(MainWindowReadyEvent event) {
        stage = event.getStage();

        SplitPane leftColumn = new SplitPane(topicTreeView.getRoot(), summaryView.getRoot());
        leftColumn.setOrientation(Orientation.VERTICAL);
        leftColumn.setDividerPositions(0.4);
        // 05-audit-57: SplitPane складывает минимальные высоты детей (TreeView 437 + ListView 557),
        // и BorderPane растягивал центр до 1003 при сцене 800 — панель ввода уезжала за границу
        // окна. Сброс mins у детей и у самой колонки позволяет центру ужиматься под окно.
        leftColumn.setMinHeight(0);
        topicTreeView.getRoot().setMinHeight(0);
        summaryView.getRoot().setMinHeight(0);

        BorderPane chatContent = new BorderPane();
        chatContent.setLeft(leftColumn);
        chatContent.setCenter(chatView.getRoot());

        Tab chatTab = new Tab(i18n.get("session.tab.chat"), chatContent);
        chatTab.setClosable(false);

        Tab sessionsTab = new Tab(i18n.get("session.tab.sessions"), sessionListView.getRoot());
        sessionsTab.setClosable(false);
        sessionsTab.setOnSelectionChanged(e -> {
            if (sessionsTab.isSelected()) {
                sessionListView.refresh();
            }
        });

        Tab artifactsTab = new Tab(i18n.get("artifact.tab.title"), artifactListView.getRoot());
        artifactsTab.setClosable(false);
        artifactsTab.setOnSelectionChanged(e -> {
            if (artifactsTab.isSelected()) {
                artifactListView.refresh();
            }
        });

        Tab knowledgeTab = new Tab(i18n.get("knowledge.tab.title"), knowledgeListView.getRoot());
        knowledgeTab.setClosable(false);
        knowledgeTab.setOnSelectionChanged(e -> {
            if (knowledgeTab.isSelected()) {
                knowledgeListView.refresh();
            }
        });

        topicTreeView.setTopicSelectedHandler(summaryView::showTopic);

        TabPane tabPane = new TabPane(chatTab, sessionsTab, artifactsTab, knowledgeTab);

        BorderPane root = new BorderPane();
        root.setCenter(tabPane);
        root.setBottom(statusBar.getRoot());

        // Оверлей блокировки живёт поверх содержимого окна (шаг 06-06): он перехватывает
        // клики, пока идёт критичная операция завершения сессии.
        StackPane host = new StackPane();
        host.getChildren().add(root);
        overlayBlocker.attach(host);

        // Окно открывается только после успешного pre-flight — LLM уже доступна (шаг 01-05).
        statusBar.setLlmOk();
        statusBar.setModel(llmRuntimeInfo.chatModel());

        stage.setTitle(i18n.get("app.title"));
        stage.setScene(new Scene(host, 1280, 800));
        stage.setMinWidth(800);
        stage.setMinHeight(600);
        // Закрытие окна — не мгновенный выход, а «сохрани сессию и выйди» (05-audit-19):
        // окно остаётся видимым с индикатором прогресса, пока идёт суммаризация.
        stage.setOnCloseRequest(e -> {
            if (shuttingDown) {
                // Повторное закрытие = принудительный выход. Сессия закроется как crash
                // при следующем старте — штатный сценарий восстановления (FR-RP-05).
                log.warn("Повторное закрытие окна — принудительный выход без завершения сессии");
                Platform.exit();
                return;
            }
            shuttingDown = true;
            e.consume();
            // Выход выполнит onShutdownCompleted, когда сессия будет сохранена (05-audit-44).
            event.getContext().publishEvent(new ApplicationShutdownEvent(this));
        });

        // Шаг 02-05: первичная загрузка саммари после показа окна.
        summaryView.refresh();
        topicTreeView.refresh();
        stage.show();
    }

    /**
     * Завершение сессии при закрытии закончилось — выходим (05-audit-44).
     *
     * <p>Событие приходит с фонового потока {@code chatExecutor} или из планировщика
     * (watchdog), поэтому {@code hide}/{@code exit} маршалятся в JavaFX-поток.
     *
     * <p><b>Почему выход вынесен в {@link #exitApplication()} (05-audit-51).</b>
     * {@code Platform.exit()} гасит JavaFX для всего JVM и необратим, поэтому тест
     * главного окна не может вызвать его напрямую, не сломав остальные UI-тесты.
     * Отдельный метод — минимальный шов, который делает проверяемым контракт
     * «слушатель факта закрывает окно и просит выход».
     */
    @EventListener
    public void onShutdownCompleted(ShutdownCompletedEvent event) {
        Platform.runLater(() -> {
            if (stage != null) {
                stage.hide();
            }
            exitApplication();
        });
    }

    /** Останавливает JavaFX. Отдельный метод — точка подмены в тестах (см. {@link #onShutdownCompleted}). */
    void exitApplication() {
        Platform.exit();
    }
}
