package kavalex.remembrancer.llm;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.model.ollama.autoconfigure.OllamaConnectionProperties;
import org.springframework.ai.model.ollama.autoconfigure.OllamaEmbeddingProperties;
import org.springframework.stereotype.Component;

/**
 * Единственная точка соприкосновения приложения с autoconfigure-классами Spring AI.
 *
 * <p>Прикладные слои ({@code ui}, {@code services}, {@code web}) не должны импортировать
 * {@code org.springframework.ai.model.ollama.autoconfigure.*}: пакеты autoconfigure подвижны
 * между минорными версиями Spring AI. Здесь они изолированы, и при апгрейде
 * (2.0 → 2.1) проверять нужно только этот класс.
 *
 * <p>Имя chat-модели берётся из <b>публичного</b> API — {@link ChatModel#getOptions()}:
 * {@code OllamaChatModel} переопределяет его как {@code OllamaChatOptions}, у которого есть
 * {@code getModel()}. ({@code getDefaultOptions()} использовать нельзя — он помечен
 * {@code @Deprecated(forRemoval = true)} в 2.0.x.)
 *
 * <p>Для embedding-модели и {@code base-url} публичной альтернативы в Spring AI 2.0.1 нет:
 * {@code EmbeddingModel} не предоставляет аксессора опций, {@code OllamaEmbeddingModel}
 * его тоже не отдаёт. Поэтому эти два значения читаются из autoconfigure-properties —
 * осознанно и точечно.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class LlmRuntimeInfo {

    private final ChatModel chatModel;
    private final OllamaEmbeddingProperties ollamaEmbeddingProperties;
    private final OllamaConnectionProperties ollamaConnectionProperties;

    /** Имя chat-модели из опций самого {@link ChatModel} (провайдер-агностично). */
    public String chatModel() {
        return chatModel.getOptions().getModel();
    }

    /** Имя embedding-модели; публичного API в Spring AI 2.0.1 нет. */
    public String embeddingModel() {
        return ollamaEmbeddingProperties.getModel();
    }

    /** Базовый URL Ollama; публичного API в Spring AI 2.0.1 нет. */
    public String baseUrl() {
        return ollamaConnectionProperties.getBaseUrl();
    }
}
