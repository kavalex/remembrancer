package kavalex.remembrancer.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * Клиент Ollama {@code GET /api/tags} (шаг 00-06, WORKFLOWS §3 WF-1).
 *
 * <p>Возвращает {@link OllamaTags} с разобранным списком моделей (Jackson), не бросая
 * исключений — недоступность сервера передаётся в {@link OllamaTags#reachable()}.
 */
@Slf4j
@Service
public class OllamaTagsClient {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private static final Duration HTTP_TIMEOUT = Duration.ofSeconds(3);

    private final HttpClient httpClient;
    private final String baseUrl;

    public OllamaTagsClient(
            HttpClient httpClient,
            @Value("${spring.ai.ollama.base-url:http://localhost:11434}") String baseUrl) {
        this.httpClient = httpClient;
        this.baseUrl = baseUrl;
    }

    public OllamaTags fetch() {
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + "/api/tags"))
                    .timeout(HTTP_TIMEOUT)
                    .GET()
                    .build();
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                return new OllamaTags(false, "HTTP " + response.statusCode(), List.of());
            }
            JsonNode root = OBJECT_MAPPER.readTree(response.body());
            List<String> models = new ArrayList<>();
            for (JsonNode node : root.path("models")) {
                String name = node.path("name").asText(null);
                if (name != null) {
                    models.add(name);
                }
            }
            return new OllamaTags(true, null, models);
        } catch (Exception e) {
            return new OllamaTags(false, e.getMessage(), List.of());
        }
    }
}
