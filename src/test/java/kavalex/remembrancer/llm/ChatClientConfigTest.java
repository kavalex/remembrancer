package kavalex.remembrancer.llm;

import kavalex.remembrancer.properties.RemembrancerProperties;
import kavalex.remembrancer.properties.TestProperties;
import org.junit.jupiter.api.Test;
import org.springframework.ai.ollama.api.OllamaChatOptions;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Тесты опций модели-судьи (05-audit-43).
 *
 * <p>Проверяется контракт, который нельзя увидеть в коде вызова: {@code num_ctx}
 * приходит от задачи (входной фильтр или оценка уверенности), а модель и температура —
 * из общей секции {@code remembrancer.judge}. Ровно эта граница была нарушена, когда
 * судья и суммаризатор наследовали общий {@code num-ctx} 16384.
 */
class ChatClientConfigTest {

    private static final RemembrancerProperties PROPERTIES = TestProperties.defaults();

    @Test
    void judgeOptions_useJudgeModelAndTemperature() {
        OllamaChatOptions options = ChatClientConfig.judgeOptions(PROPERTIES, 4096);

        assertThat(options.getModel()).isEqualTo(PROPERTIES.judge().model());
        assertThat(options.getTemperature()).isEqualTo(PROPERTIES.judge().temperature());
    }

    @Test
    void judgeOptions_takeContextFromTask() {
        assertThat(ChatClientConfig.judgeOptions(PROPERTIES, 4096).getNumCtx()).isEqualTo(4096);
        assertThat(ChatClientConfig.judgeOptions(PROPERTIES, 8192).getNumCtx()).isEqualTo(8192);
    }

    /**
     * Дефолты секций: входной фильтр получает короткий запрос, оценка уверенности —
     * весь ответ ассистента, поэтому её контекст обязан быть больше.
     */
    @Test
    void defaults_giveAnswerTaskMoreContextThanInputFilter() {
        assertThat(PROPERTIES.confidence().contextTokens())
                .isGreaterThan(PROPERTIES.judge().contextTokens());
    }
}
