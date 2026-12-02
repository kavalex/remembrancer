package kavalex.remembrancer.services;

import kavalex.remembrancer.properties.RemembrancerProperties;
import kavalex.remembrancer.properties.TestProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Duration;

import static org.mockito.Mockito.inOrder;

/**
 * Проверка единой точки запуска фоновых задач (аудит фазы 06).
 */
@ExtendWith(MockitoExtension.class)
class BackgroundJobsStarterTest {

    @Mock
    private PendingRetryScheduler pendingRetryScheduler;
    @Mock
    private ResourceMonitor resourceMonitor;
    @Mock
    private SessionEndService sessionEndService;

    @Test
    void startsJobsAfterInitializationInSafeOrder() {
        RemembrancerProperties properties = TestProperties.defaults();
        RemembrancerProperties.Background background = properties.background();

        new BackgroundJobsStarter(pendingRetryScheduler, resourceMonitor, sessionEndService, properties)
                .start();

        InOrder order = inOrder(pendingRetryScheduler, resourceMonitor, sessionEndService);
        order.verify(pendingRetryScheduler).start(Duration.ofSeconds(30));
        order.verify(resourceMonitor).start(Duration.ofSeconds(30));
        order.verify(sessionEndService).startTimeoutMonitor(Duration.ofSeconds(60));
    }
}
