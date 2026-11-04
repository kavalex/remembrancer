package kavalex.remembrancer.ui;

import javafx.application.Platform;
import kavalex.remembrancer.i18n.I18n;
import kavalex.remembrancer.services.EditEntity;
import kavalex.remembrancer.services.EditService;
import kavalex.remembrancer.services.ValidationException;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.core.task.TaskExecutor;

import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Юнит-тесты {@link EditCoordinator} (шаг 05-09, FR-EDIT-01, I-23).
 */
@ExtendWith(MockitoExtension.class)
class EditCoordinatorTest {

    private static final AtomicBoolean TOOLKIT_STARTED = new AtomicBoolean(false);

    @Mock
    private EditService editService;
    @Mock
    private MarkdownEditorDialog dialog;
    @Mock
    private ChatView chatView;
    @Mock
    private I18n i18n;
    @Mock
    private TaskExecutor executor;

    private EditCoordinator coordinator;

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
        lenient().when(i18n.get(anyString(), any())).thenAnswer(call -> call.getArgument(0));
        coordinator = new EditCoordinator(editService, dialog, chatView, i18n, executor);
    }

    @Test
    void open_whenEditingBlocked_showsErrorAndDoesNotOpenDialog() {
        when(editService.isEditingBlocked()).thenReturn(true);

        coordinator.open(EditEntity.SOUL, null);

        verify(chatView).showError("edit.blocked");
        verify(dialog, never()).show(anyString(), anyString(), any());
        verify(executor, never()).execute(any(Runnable.class));
    }

    @Test
    void open_missingContent_showsNotFound() throws Exception {
        when(editService.isEditingBlocked()).thenReturn(false);
        when(editService.load(EditEntity.KNOWLEDGE, "kn-missing")).thenReturn(Optional.empty());
        executeInline();

        coordinator.open(EditEntity.KNOWLEDGE, "kn-missing");
        awaitJfx();

        verify(chatView).showError("edit.notFound");
        verify(dialog, never()).show(anyString(), anyString(), any());
    }

    @Test
    void open_loadsContentAndShowsDialog() throws Exception {
        when(editService.isEditingBlocked()).thenReturn(false);
        when(editService.load(EditEntity.SOUL, null)).thenReturn(Optional.of("## Характер"));
        executeInline();

        coordinator.open(EditEntity.SOUL, null);
        awaitJfx();

        verify(dialog).show(eq("edit.title.soul"), eq("## Характер"), any());
    }

    @Test
    @SuppressWarnings("unchecked")
    void save_goesThroughExecutorAndReportsSuccess() throws Exception {
        executeInline();

        coordinator.save(EditEntity.KNOWLEDGE, "kn-1", "тело");
        awaitJfx();

        verify(editService).save(EditEntity.KNOWLEDGE, "kn-1", "тело");
        verify(chatView).showInfo("edit.saved");
    }

    @Test
    void save_validationErrorRendersKeyThroughI18n() throws Exception {
        doThrow(new ValidationException("edit.validation.soul"))
                .when(editService).save(EditEntity.SOUL, null, "тело");
        when(i18n.get("edit.validation.soul")).thenReturn("нужны разделы");
        executeInline();

        coordinator.save(EditEntity.SOUL, null, "тело");
        awaitJfx();

        verify(chatView).showError("нужны разделы");
        verify(chatView, never()).showError("edit.error");
    }

    @Test
    void save_failureReportsError() throws Exception {
        doThrow(new IllegalStateException("boom"))
                .when(editService).save(EditEntity.SUMMARY, "s-1", "тело");
        executeInline();

        coordinator.save(EditEntity.SUMMARY, "s-1", "тело");
        awaitJfx();

        verify(chatView).showError("edit.error");
    }

    @Test
    @SuppressWarnings("unchecked")
    void dialogSaveCallbackInvokesService() throws Exception {
        when(editService.isEditingBlocked()).thenReturn(false);
        when(editService.load(EditEntity.ARTIFACT, "ar-1")).thenReturn(Optional.of("тело"));
        doAnswer(invocation -> {
            Consumer<String> onSave = invocation.getArgument(2);
            onSave.accept("новое тело");
            return null;
        }).when(dialog).show(anyString(), anyString(), any(Consumer.class));
        executeInline();

        coordinator.open(EditEntity.ARTIFACT, "ar-1");
        awaitJfx();

        ArgumentCaptor<String> content = ArgumentCaptor.forClass(String.class);
        verify(editService).save(eq(EditEntity.ARTIFACT), eq("ar-1"), content.capture());
        assertThat(content.getValue()).isEqualTo("новое тело");
    }

    private void executeInline() {
        doAnswer(invocation -> {
            Runnable runnable = invocation.getArgument(0);
            runnable.run();
            return null;
        }).when(executor).execute(any(Runnable.class));
    }

    private void awaitJfx() throws InterruptedException {
        CountDownLatch latch = new CountDownLatch(1);
        Platform.runLater(latch::countDown);
        assertThat(latch.await(5, TimeUnit.SECONDS)).isTrue();
    }
}
