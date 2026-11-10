package kavalex.remembrancer.ui;

import javafx.application.Platform;
import kavalex.remembrancer.i18n.I18n;
import kavalex.remembrancer.llm.AssistantStream;
import kavalex.remembrancer.llm.AssistantStreamer;
import kavalex.remembrancer.llm.GuardrailDeniedException;
import kavalex.remembrancer.services.ConfidenceService;
import kavalex.remembrancer.services.RawPersistService;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.ChatClient.ChatClientRequestSpec;
import org.springframework.ai.chat.client.ChatClient.StreamResponseSpec;
import org.springframework.core.task.TaskExecutor;
import reactor.core.publisher.Flux;

import java.time.Instant;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Тесты {@link ChatStreamCoordinator} (шаг 03-refocus/08).
 *
 * <p>Здесь зафиксирован регресс P0 из аудита фазы 03: в прежней схеме input guardrail
 * выполнялся <b>до</b> подписки на стрим и не мог его прервать, а на самой первой
 * реплике падал с {@code NullPointerException}. Теперь отказ приходит из advisor-цепочки
 * как {@link GuardrailDeniedException}, и координатор лишь показывает сообщение — без
 * сохранения реплики и без второй попытки генерации.
 */
@ExtendWith(MockitoExtension.class)
class ChatStreamCoordinatorTest {

    private static final AtomicBoolean TOOLKIT_STARTED = new AtomicBoolean(false);

    @BeforeAll
    static void initToolkit() {
        if (TOOLKIT_STARTED.compareAndSet(false, true)) {
            try {
                CountDownLatch latch = new CountDownLatch(1);
                Platform.startup(latch::countDown);
                latch.await(5, TimeUnit.SECONDS);
            } catch (IllegalStateException already) {
                // Toolkit уже поднят другим тестом — ок.
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
            }
        }
    }

    @Mock
    private ChatView chatView;

    @Mock
    private StatusBar statusBar;

    @Mock
    private RawPersistService rawPersistService;

    @Mock
    private ConfidenceService confidenceService;

    @Mock
    private I18n i18n;

    @Mock
    private TaskExecutor executor;

    private ChatClientRequestSpec requestSpec;
    private StreamResponseSpec streamSpec;
    private ChatStreamCoordinator coordinator;

    @BeforeEach
    void setUp() {
        ChatClient chatClient = mock(ChatClient.class);
        requestSpec = mock(ChatClientRequestSpec.class);
        streamSpec = mock(StreamResponseSpec.class);
        // lenient: тесты гонки P54 подставляют собственный AssistantStreamer и эти
        // заготовки не используют — иначе Mockito ругается на лишний стаббинг.
        lenient().when(chatClient.prompt()).thenReturn(requestSpec);
        lenient().when(requestSpec.user(anyString())).thenReturn(requestSpec);
        lenient().when(requestSpec.advisors(any(Consumer.class))).thenReturn(requestSpec);
        lenient().when(requestSpec.stream()).thenReturn(streamSpec);
        // Исполнитель в тесте выполняет задачи синхронно: confidence gating не должен ждать пула.
        lenient().doAnswer(invocation -> {
            ((Runnable) invocation.getArgument(0)).run();
            return null;
        }).when(executor).execute(any(Runnable.class));

        coordinator = new ChatStreamCoordinator(
                new AssistantStreamer(chatClient), chatView, statusBar, rawPersistService,
                confidenceService, i18n, executor);
    }

    private void givenStreamContent(Flux<String> content) {
        when(streamSpec.content()).thenReturn(content);
    }

    @Test
    void guardrailDenied_showsNoticeWithoutPersistingOrStreaming() {
        when(i18n.get("guard.deny")).thenReturn("Запрос отклонён");
        givenStreamContent(Flux.error(
                new GuardrailDeniedException(GuardrailDeniedException.Reason.JUDGE, "недопустимо")));

        coordinator.startStream("s1", "плохой запрос");

        verify(chatView, timeout(5_000)).showInfo(eq("Запрос отклонён"));
        verify(chatView, timeout(5_000)).setBusy(false);
        verify(rawPersistService, never()).persistAssistant(anyString(), anyString(), any(Instant.class));
        verify(chatView, never()).showError(anyString());
    }

    @Test
    void guardrailDeniedOnFirstEverSend_doesNotThrow() {
        when(i18n.get("guard.deny")).thenReturn("Запрос отклонён");
        givenStreamContent(Flux.error(
                new GuardrailDeniedException(GuardrailDeniedException.Reason.RULE, "пустой запрос")));

        coordinator.startStream("first", " ");

        verify(chatView, timeout(5_000)).showInfo(anyString());
    }

    @Test
    void successfulStream_persistsAnswerOnceAndRunsConfidenceCheck() {
        givenStreamContent(Flux.just("При", "вет"));
        when(confidenceService.isLowConfidence("привет", "Привет")).thenReturn(false);

        coordinator.startStream("s1", "привет");

        verify(rawPersistService, timeout(5_000))
                .persistAssistant(eq("s1"), eq("Привет"), any(Instant.class));
        verify(confidenceService, timeout(5_000)).isLowConfidence("привет", "Привет");
        verify(statusBar, timeout(5_000)).setLlmOk();
    }

    @Test
    void lowConfidence_showsNoticeButKeepsAnswer() {
        givenStreamContent(Flux.just("Сомнительный ответ"));
        when(confidenceService.isLowConfidence("вопрос", "Сомнительный ответ")).thenReturn(true);
        when(i18n.get("confidence.low")).thenReturn("Низкая уверенность");

        coordinator.startStream("s1", "вопрос");

        verify(chatView, timeout(5_000)).showInfo(eq("Низкая уверенность"));
        verify(rawPersistService, timeout(5_000))
                .persistAssistant(eq("s1"), eq("Сомнительный ответ"), any(Instant.class));
    }

    @Test
    void confidenceFailure_doesNotBreakStream() {
        givenStreamContent(Flux.just("Ответ"));
        when(confidenceService.isLowConfidence("вопрос", "Ответ"))
                .thenThrow(new IllegalStateException("судья недоступен"));

        coordinator.startStream("s1", "вопрос");

        verify(confidenceService, timeout(5_000)).isLowConfidence("вопрос", "Ответ");
        verify(rawPersistService, timeout(5_000))
                .persistAssistant(eq("s1"), eq("Ответ"), any(Instant.class));
        verify(chatView, never()).showError(anyString());
    }

    /**
     * Инвариант 05-audit-42: запись реплики в SQLite никогда не выполняется под
     * монитором {@code streamLock}. Синхронный поток ({@code Flux.just}) доставляет
     * чанки и терминальное событие прямо внутри {@code subscribe()}, поэтому без выноса
     * подписки из {@code synchronized} запись попала бы под монитор и вернула фриз UI
     * при закрытии окна.
     *
     * <p>Проверка идёт через рефлексию: тестовый API в продакшн-класс не добавляется.
     */
    @Test
    void persistAssistant_neverRunsWhileHoldingStreamLock() throws Exception {
        Object streamLock = streamLockOf(coordinator);
        givenStreamContent(Flux.just("При", "вет"));

        doAnswer(invocation -> {
            assertThat(Thread.holdsLock(streamLock)).isFalse();
            return null;
        }).when(rawPersistService).persistAssistant(anyString(), anyString(), any(Instant.class));

        coordinator.startStream("s1", "привет");

        verify(rawPersistService, timeout(5_000))
                .persistAssistant(eq("s1"), eq("Привет"), any(Instant.class));
    }

    private static Object streamLockOf(ChatStreamCoordinator target) throws Exception {
        var field = ChatStreamCoordinator.class.getDeclaredField("streamLock");
        field.setAccessible(true);
        return field.get(target);
    }


    /**
     * 05-audit-54: сессию закрыли в окне между {@code AssistantStreamer.start(...)}
     * и присваиванием {@code activeStream}. {@code abortAndPersistPartial()} в этот
     * момент видит {@code activeStream == null} и ничего не сохраняет, поэтому текст,
     * накопленный за время подписки, обязан сохранить сам {@code startStream} —
     * иначе частичный ответ теряется молча.
     */
    @Test
    void startStream_whenAbortedBeforeAssignment_persistsAccumulatedText() {
        AssistantStreamer streamer = mock(AssistantStreamer.class);
        AssistantStream stream = mock(AssistantStream.class);
        when(stream.accumulated()).thenReturn("ранний текст");
        AtomicReference<ChatStreamCoordinator> holder = new AtomicReference<>();

        // Имитация гонки: abort входит ровно внутри start(...), до присваивания поля.
        when(streamer.start(anyString(), anyString(), any())).thenAnswer(invocation -> {
            holder.get().abortAndPersistPartial();
            return stream;
        });

        ChatStreamCoordinator racing = new ChatStreamCoordinator(
                streamer, chatView, statusBar, rawPersistService, confidenceService, i18n, executor);
        holder.set(racing);

        racing.startStream("s1", "вопрос");

        verify(stream).cancel();
        verify(rawPersistService).persistAssistant(eq("s1"), eq("ранний текст"), any(Instant.class));
    }

    @Test
    void startStream_whenAbortedBeforeAssignmentAndEmptyText_persistsNothing() {
        AssistantStreamer streamer = mock(AssistantStreamer.class);
        AssistantStream stream = mock(AssistantStream.class);
        when(stream.accumulated()).thenReturn("");
        AtomicReference<ChatStreamCoordinator> holder = new AtomicReference<>();

        when(streamer.start(anyString(), anyString(), any())).thenAnswer(invocation -> {
            holder.get().abortAndPersistPartial();
            return stream;
        });

        ChatStreamCoordinator racing = new ChatStreamCoordinator(
                streamer, chatView, statusBar, rawPersistService, confidenceService, i18n, executor);
        holder.set(racing);

        racing.startStream("s1", "вопрос");

        verify(stream).cancel();
        verify(rawPersistService, never())
                .persistAssistant(anyString(), anyString(), any(Instant.class));
    }

    /**
     * Отмена посреди потока: накопленный текст берётся из {@link AssistantStreamer}
     * ({@code accumulated()}), а не из {@code StringBuffer}, переданного UI (05-audit-52).
     */
    @Test
    void abortAndPersistPartial_savesAccumulatedText() {
        givenStreamContent(Flux.just("частичный").concatWith(Flux.never()));
        coordinator.startStream("s1", "вопрос");

        coordinator.abortAndPersistPartial();

        verify(rawPersistService).persistAssistant(eq("s1"), eq("частичный"), any(Instant.class));
    }

    @Test
    void abortAndPersistPartial_withNoTextYet_persistsNothing() {
        givenStreamContent(Flux.never());
        coordinator.startStream("s1", "вопрос");

        coordinator.abortAndPersistPartial();

        verify(rawPersistService, never())
                .persistAssistant(anyString(), anyString(), any(Instant.class));
    }
}
