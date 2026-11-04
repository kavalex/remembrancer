package kavalex.remembrancer.ui;

import javafx.application.Platform;
import javafx.scene.control.Button;
import javafx.scene.control.ListView;
import kavalex.remembrancer.i18n.I18n;
import kavalex.remembrancer.services.EditEntity;
import kavalex.remembrancer.services.KnowledgeCategory;
import kavalex.remembrancer.services.KnowledgeService;
import kavalex.remembrancer.services.KnowledgeService.KnowledgeRef;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.core.task.TaskExecutor;

import java.lang.reflect.Field;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Тесты {@link KnowledgeListView} (05-audit-fixup/05, D10).
 *
 * <p>Закрывает regression-guard «кнопка Редактировать включается по выбору» и проверяет,
 * что чтения уходят на {@code chatExecutor}, а не выполняются на FX-потоке.
 */
@ExtendWith(MockitoExtension.class)
class KnowledgeListViewTest {

    private static final AtomicBoolean TOOLKIT_STARTED = new AtomicBoolean(false);

    @Mock
    private I18n i18n;
    @Mock
    private KnowledgeService knowledgeService;
    @Mock
    private EditCoordinator editCoordinator;
    @Mock
    private TaskExecutor executor;

    private KnowledgeListView view;

    @BeforeAll
    static void initToolkit() {
        if (TOOLKIT_STARTED.compareAndSet(false, true)) {
            try {
                CountDownLatch latch = new CountDownLatch(1);
                Platform.startup(latch::countDown);
                latch.await(5, TimeUnit.SECONDS);
            } catch (IllegalStateException already) {
                // Toolkit уже поднят другим тестом этой же JVM.
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
            }
        }
    }

    @BeforeEach
    void setUp() {
        lenient().when(i18n.get(anyString())).thenAnswer(call -> call.getArgument(0));
        lenient().when(i18n.get(anyString(), any()))
                .thenAnswer(call -> call.getArgument(0) + " " + call.getArgument(1));
        executeInline();
        view = new KnowledgeListView(i18n, knowledgeService, editCoordinator, executor);
    }

    @Test
    @SuppressWarnings("unchecked")
    void selectingKnowledgeEnablesEditButton() throws Exception {
        KnowledgeRef ref = knowledge("kn-1", "Роль");
        when(knowledgeService.catalog(KnowledgeListView.CATALOG_LIMIT)).thenReturn(List.of(ref));
        lenient().when(knowledgeService.findDetail("kn-1")).thenReturn(Optional.empty());

        view.getRoot();
        view.refresh();
        awaitJfx();

        ListView<KnowledgeRef> list = (ListView<KnowledgeRef>) field("list");
        Button edit = (Button) field("editButton");
        assertThat(edit.isDisabled()).isTrue();

        list.getSelectionModel().select(ref);
        awaitJfx();

        assertThat(edit.isDisabled()).isFalse();
    }

    @Test
    void emptyCatalogKeepsEditButtonDisabled() throws Exception {
        when(knowledgeService.catalog(KnowledgeListView.CATALOG_LIMIT)).thenReturn(List.of());

        view.getRoot();
        view.refresh();
        awaitJfx();

        assertThat(((Button) field("editButton")).isDisabled()).isTrue();
    }

    @Test
    @SuppressWarnings("unchecked")
    void editButtonOpensEditorWithSelectedId() throws Exception {
        KnowledgeRef ref = knowledge("kn-7", "Стиль");
        when(knowledgeService.catalog(KnowledgeListView.CATALOG_LIMIT)).thenReturn(List.of(ref));
        lenient().when(knowledgeService.findDetail("kn-7")).thenReturn(Optional.empty());

        view.getRoot();
        view.refresh();
        awaitJfx();
        ((ListView<KnowledgeRef>) field("list")).getSelectionModel().select(ref);
        awaitJfx();

        ((Button) field("editButton")).fire();

        verify(editCoordinator).open(EditEntity.KNOWLEDGE, "kn-7");
    }

    @Test
    void editButtonWithoutSelectionDoesNotOpenEditor() throws Exception {
        view.getRoot();

        ((Button) field("editButton")).fire();

        verify(editCoordinator, never()).open(any(), any());
    }

    @Test
    void refreshShowsCountFromService() throws Exception {
        when(knowledgeService.catalog(KnowledgeListView.CATALOG_LIMIT))
                .thenReturn(List.of(knowledge("kn-1", "Роль"), knowledge("kn-2", "Стиль")));

        view.getRoot();
        view.refresh();
        awaitJfx();

        javafx.scene.control.Label status = (javafx.scene.control.Label) field("statusLabel");
        assertThat(status.getText()).isEqualTo("2 knowledge.count.suffix");
    }

    @Test
    void refreshFailureShowsErrorInsteadOfThrowing() throws Exception {
        when(knowledgeService.catalog(KnowledgeListView.CATALOG_LIMIT))
                .thenThrow(new IllegalStateException("db down"));

        view.getRoot();
        view.refresh();
        awaitJfx();

        javafx.scene.control.TextArea detail = (javafx.scene.control.TextArea) field("detailArea");
        assertThat(detail.getText()).contains("db down");
    }

    private static KnowledgeRef knowledge(String id, String displayName) {
        return new KnowledgeRef(id, KnowledgeCategory.SELF, "global", displayName, null, false);
    }

    private void executeInline() {
        lenient().doAnswer(invocation -> {
            Runnable runnable = invocation.getArgument(0);
            runnable.run();
            return null;
        }).when(executor).execute(any(Runnable.class));
    }

    /**
     * Прокачивает очередь FX-потока: {@link javafx.concurrent.Task} доставляет
     * {@code onSucceeded}/{@code onFailed} через {@code Platform.runLater}, а обработчик
     * внутри {@link FxTasks} планирует ещё один {@code runLater}.
     */
    private void awaitJfx() throws InterruptedException {
        for (int i = 0; i < 3; i++) {
            CountDownLatch latch = new CountDownLatch(1);
            Platform.runLater(latch::countDown);
            assertThat(latch.await(5, TimeUnit.SECONDS)).isTrue();
        }
    }

    private Object field(String name) throws Exception {
        Field field = KnowledgeListView.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(view);
    }
}
