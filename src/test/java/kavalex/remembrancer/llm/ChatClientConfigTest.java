package kavalex.remembrancer.llm;

import kavalex.remembrancer.properties.RemembrancerProperties;
import kavalex.remembrancer.properties.TestProperties;
import org.junit.jupiter.api.Test;
import org.springframework.ai.ollama.api.OllamaChatOptions;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Тесты опций задач Ollama (05-audit-43, 05-audit-48).
 *
 * <p>Проверяется контракт, который не виден в коде вызова: {@code num_ctx} приходит от
 * задачи (входной фильтр, оценка уверенности, суммаризация), а модель и температура —
 * из секции задачи. Ровно эта граница нарушалась дважды: когда судья и суммаризатор
 * наследовали общий {@code num-ctx} 16384, и когда контекст оценки уверенности был
 * равен контексту входного фильтра.
 */
class ChatClientConfigTest {

    private static final RemembrancerProperties PROPERTIES = TestProperties.defaults();

    private static String judgeModel() {
        return PROPERTIES.judge().model();
    }

    private static double judgeTemperature() {
        return PROPERTIES.judge().temperature();
    }

    @Test
    void options_keepModelAndTemperatureOfTask() {
        OllamaChatOptions options = ChatClientConfig
                .options(judgeModel(), judgeTemperature(), 4096)
                .build();

        assertThat(options.getModel()).isEqualTo(judgeModel());
        assertThat(options.getTemperature()).isEqualTo(judgeTemperature());
    }

    @Test
    void options_takeContextFromTask() {
        assertThat(ChatClientConfig.options(judgeModel(), judgeTemperature(), 4096)
                .build().getNumCtx()).isEqualTo(4096);
        assertThat(ChatClientConfig.options(judgeModel(), judgeTemperature(), 8192)
                .build().getNumCtx()).isEqualTo(8192);
    }

    /**
     * Дефолты секции {@code judge}: входной фильтр получает короткий запрос, оценка
     * уверенности — весь ответ ассистента, поэтому её контекст обязан быть больше.
     */
    @Test
    void defaults_giveAnswerTaskMoreContextThanInputFilter() {
        assertThat(PROPERTIES.judge().answerContextTokens())
                .isGreaterThan(PROPERTIES.judge().contextTokens());
    }

    /**
     * У суммаризатора свой резерв контекста (05-audit-23): он не должен случайно
     * совпасть с контекстом судьи при правке дефолтов.
     */
    @Test
    void summarizeHasOwnContextBudget() {
        assertThat(PROPERTIES.tasks().summarize().contextTokens())
                .isPositive()
                .isEqualTo(8192);
    }
}
