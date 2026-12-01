package kavalex.remembrancer.services;

import kavalex.remembrancer.llm.OllamaTags;
import kavalex.remembrancer.llm.OllamaTagsClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.TaskScheduler;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Проверки монитора доступности LLM (шаг 06-04).
 */
@ExtendWith(MockitoExtension.class)
class ResourceMonitorTest {

    @Mock
    private OllamaTagsClient ollamaTagsClient;

    @Mock
    private ApplicationEventPublisher eventPublisher;

    @Mock
    private TaskScheduler scheduler;

    @Test
    void llmIsConsideredAvailableBeforeFirstCheck() {
        assertTrue(new ResourceMonitor(ollamaTagsClient, eventPublisher, scheduler).isLlmAvailable(),
                "до первой проверки LLM считается доступной: pre-flight её уже проверил (I-24)");
    }

    @Test
    void transitionToUnavailablePublishesEvent() {
        when(ollamaTagsClient.fetch()).thenReturn(new OllamaTags(false, "connection refused", List.of()));

        ResourceMonitor monitor = new ResourceMonitor(ollamaTagsClient, eventPublisher, scheduler);
        monitor.check();

        assertFalse(monitor.isLlmAvailable());
        ArgumentCaptor<LlmAvailabilityChanged> captor =
                ArgumentCaptor.forClass(LlmAvailabilityChanged.class);
        verify(eventPublisher).publishEvent(captor.capture());
        assertFalse(captor.getValue().available());
    }

    @Test
    void recoveryPublishesEvent() {
        ResourceMonitor monitor = new ResourceMonitor(ollamaTagsClient, eventPublisher, scheduler);
        when(ollamaTagsClient.fetch()).thenReturn(new OllamaTags(false, "down", List.of()));
        monitor.check();
        when(ollamaTagsClient.fetch()).thenReturn(new OllamaTags(true, null, List.of("qwen2.5:14b")));

        monitor.check();

        assertTrue(monitor.isLlmAvailable());
        ArgumentCaptor<LlmAvailabilityChanged> captor =
                ArgumentCaptor.forClass(LlmAvailabilityChanged.class);
        verify(eventPublisher, org.mockito.Mockito.times(2)).publishEvent(captor.capture());
        assertTrue(captor.getAllValues().get(1).available());
    }

    @Test
    void unchangedAvailabilityDoesNotPublishEvent() {
        when(ollamaTagsClient.fetch()).thenReturn(new OllamaTags(true, null, List.of("qwen2.5:14b")));

        ResourceMonitor monitor = new ResourceMonitor(ollamaTagsClient, eventPublisher, scheduler);
        monitor.check();
        monitor.check();

        verify(eventPublisher, never()).publishEvent(org.mockito.ArgumentMatchers.any());
    }

    @Test
    void modelsAreNotRequiredForAvailability() {
        when(ollamaTagsClient.fetch()).thenReturn(new OllamaTags(true, null, List.of()));

        ResourceMonitor monitor = new ResourceMonitor(ollamaTagsClient, eventPublisher, scheduler);
        monitor.check();

        assertTrue(monitor.isLlmAvailable());
        verify(eventPublisher, never()).publishEvent(org.mockito.ArgumentMatchers.any());
    }
}
