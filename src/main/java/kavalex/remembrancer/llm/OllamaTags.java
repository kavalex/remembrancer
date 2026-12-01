package kavalex.remembrancer.llm;

import java.util.List;

/**
 * Результат опроса Ollama {@code /api/tags}.
 *
 * @param reachable сервер ответил HTTP 200
 * @param error     текст ошибки, если {@code reachable == false}
 * @param models    имена доступных моделей
 */
public record OllamaTags(boolean reachable, String error, List<String> models) {

    /** Суффикс тега, который Ollama подставляет модели, скачанной без явного тега. */
    private static final String LATEST_SUFFIX = ":latest";

    /**
     * Есть ли модель среди доступных.
     *
     * <p>Сравнение нормализует суффикс {@code :latest} (аудит 2026-12-01): в
     * {@code /api/tags} модель, скачанная без тега, лежит как
     * {@code nomic-embed-text:latest}, а в конфигурации указано
     * {@code nomic-embed-text}. Без нормализации pre-flight сообщал бы о модели,
     * которой на самом деле нет, — и не пустил бы приложение.
     *
     * @param model имя модели (с тегом или без)
     * @return {@code true}, если модель установлена
     */
    public boolean hasModel(String model) {
        if (model == null || model.isBlank()) {
            return false;
        }
        String wanted = normalize(model);
        return models.stream().anyMatch(name -> normalize(name).equals(wanted));
    }

    /** Убирает суффикс {@code :latest}: «x» и «x:latest» — одна и та же модель. */
    private static String normalize(String name) {
        return name.endsWith(LATEST_SUFFIX)
                ? name.substring(0, name.length() - LATEST_SUFFIX.length())
                : name;
    }
}
