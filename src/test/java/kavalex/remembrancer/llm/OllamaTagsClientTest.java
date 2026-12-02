package kavalex.remembrancer.llm;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.ai.ollama.api.OllamaApi;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

/**
 * Проверки обёртки над {@code OllamaApi.listModels()} (аудит фазы 06).
 */
@ExtendWith(MockitoExtension.class)
class OllamaTagsClientTest {

    @Mock
    private OllamaApi ollamaApi;

    @Test
    void fetchMapsSpringAiModels() {
        when(ollamaApi.listModels()).thenReturn(new OllamaApi.ListModelResponse(List.of(
                model("qwen2.5:14b"), model("nomic-embed-text:latest"))));

        OllamaTags tags = new OllamaTagsClient(ollamaApi).fetch();

        assertTrue(tags.reachable());
        assertNull(tags.error());
        assertEquals(List.of("qwen2.5:14b", "nomic-embed-text:latest"), tags.models());
        assertTrue(tags.hasModel("nomic-embed-text"), ":latest нормализуется как раньше");
    }

    @Test
    void fetchReportsUnreachableOnApiError() {
        when(ollamaApi.listModels()).thenThrow(new IllegalStateException("connection refused"));

        OllamaTags tags = new OllamaTagsClient(ollamaApi).fetch();

        assertFalse(tags.reachable());
        assertEquals("connection refused", tags.error());
        assertTrue(tags.models().isEmpty());
    }

    @Test
    void fetchToleratesEmptyResponse() {
        when(ollamaApi.listModels()).thenReturn(new OllamaApi.ListModelResponse(List.of()));

        OllamaTags tags = new OllamaTagsClient(ollamaApi).fetch();

        assertTrue(tags.reachable());
        assertTrue(tags.models().isEmpty());
    }

    private static OllamaApi.Model model(String name) {
        return new OllamaApi.Model(name, name, null, null, null, null);
    }
}
