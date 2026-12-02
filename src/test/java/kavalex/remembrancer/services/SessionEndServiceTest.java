package kavalex.remembrancer.services;

import kavalex.remembrancer.properties.RemembrancerProperties;
import kavalex.remembrancer.properties.TestProperties;
import kavalex.remembrancer.storage.MessageRepository;
import kavalex.remembrancer.storage.ProcessingRepository;
import kavalex.remembrancer.storage.SessionRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;

/**
 * Тесты планирования монитора таймаута (05-audit-58).
 *
 * <p>Проверяется контракт, который нельзя увидеть в коде вызова: первый тик монитора
 * не должен выполняться сразу при создании бина. {@code @PostConstruct} идёт раньше
 * {@code ApplicationRunner}, где прогоняется Flyway, поэтому немедленный запуск на
 * чистом workspace обращался к ещё не созданной таблице {@code sessions}.
 */
@ExtendWith(MockitoExtension.class)
class SessionEndServiceTest {

    @Mock
    private SessionRepository sessionRepository;
    @Mock
    private SessionService sessionService;
    @Mock
    private SessionArchiveService archiveService;
    @Mock
    private MessageRepository messageRepository;
    @Mock
    private ProcessingRepository processingRepository;
    @Mock
    private ConcurrencyGuard concurrencyGuard;
    @Mock
    private TransactionTemplate transactionTemplate;
    @Mock
    private SummarizationService summarizationService;
    @Mock
    private SummaryService summaryService;
    @Mock
    private PendingOperationsService pendingOperationsService;
    @Mock
    private SummarizePendingHandler summarizePendingHandler;
    @Mock
    private ObjectProvider<DialogStreamControl> streamControlProvider;
    @Mock
    private ApplicationEventPublisher eventPublisher;
    @Mock
    private TaskScheduler sessionTimeoutScheduler;

    private SessionEndService service() {
        RemembrancerProperties properties = TestProperties.defaults();
        return new SessionEndService(sessionRepository, sessionService, archiveService, messageRepository,
                processingRepository, concurrencyGuard, transactionTemplate, properties,
                summarizationService, summaryService, pendingOperationsService, summarizePendingHandler,
                streamControlProvider, eventPublisher, sessionTimeoutScheduler, Clock.systemUTC());
    }

    @Test
    void startTimeoutMonitor_doesNotFireImmediately() {
        Instant before = Instant.now();

        service().startTimeoutMonitor(Duration.ofSeconds(60));

        ArgumentCaptor<Instant> startTime = ArgumentCaptor.forClass(Instant.class);
        verify(sessionTimeoutScheduler).scheduleWithFixedDelay(any(Runnable.class),
                startTime.capture(), any(Duration.class));

        // Первая проверка — не раньше периода: активной сессии при старте быть не может,
        // а таблица sessions к этому моменту уже создана.
        assertThat(startTime.getValue()).isAfter(before.plusSeconds(30));
    }

    @Test
    void startTimeoutMonitor_repeatsWithPeriod() {
        service().startTimeoutMonitor(Duration.ofSeconds(60));

        ArgumentCaptor<Instant> startTime = ArgumentCaptor.forClass(Instant.class);
        ArgumentCaptor<Duration> period = ArgumentCaptor.forClass(Duration.class);
        verify(sessionTimeoutScheduler).scheduleWithFixedDelay(any(Runnable.class),
                startTime.capture(), period.capture());

        // Интервал между тиками равен начальной задержке — одна константа периода.
        assertThat(period.getValue()).isEqualTo(Duration.ofSeconds(60));
        assertThat(startTime.getValue())
                .isAfterOrEqualTo(Instant.now().plus(period.getValue()).minusSeconds(5));
    }
}
