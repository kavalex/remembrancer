package kavalex.remembrancer.llm;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.ollama.api.OllamaApi;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * Клиент Ollama {@code GET /api/tags} (шаг 00-06, WORKFLOWS §3 WF-1).
 *
 * <p>Использует автоконфигурируемый Spring AI {@link OllamaApi#listModels()}: тот же
 * вызов, который делает сам фреймворк, вместо ручного {@code HttpClient} + Jackson.
 * Это убирает дублирование адреса, таймаутов и разбора ответа (аудит фазы 06).
 *
 * <p>Возвращает {@link OllamaTags} с разобранным списком моделей, не бросая исключений —
 * недоступность сервера передаётся в {@link OllamaTags#reachable()}.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OllamaTagsClient {

    private final OllamaApi ollamaApi;

    public OllamaTags fetch() {
        try {
            OllamaApi.ListModelResponse response = ollamaApi.listModels();
            List<String> models = new ArrayList<>();
            if (response != null && response.models() != null) {
                for (OllamaApi.Model model : response.models()) {
                    if (model != null && model.name() != null) {
                        models.add(model.name());
                    }
                }
            }
            return new OllamaTags(true, null, models);
        } catch (RuntimeException e) {
            log.debug("Ollama /api/tags недоступна: {}", e.getMessage());
            return new OllamaTags(false, e.getMessage(), List.of());
        }
    }
}
