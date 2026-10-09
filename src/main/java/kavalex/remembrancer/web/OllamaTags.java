package kavalex.remembrancer.web;

import java.util.List;

/**
 * Результат опроса Ollama {@code /api/tags}.
 *
 * @param reachable сервер ответил HTTP 200
 * @param error     текст ошибки, если {@code reachable == false}
 * @param models    имена доступных моделей
 */
public record OllamaTags(boolean reachable, String error, List<String> models) {

    public boolean hasModel(String model) {
        return models.contains(model);
    }
}
