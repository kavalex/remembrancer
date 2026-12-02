package kavalex.remembrancer.properties;

import java.util.List;

/**
 * Фабрика {@link RemembrancerProperties} для тестов.
 *
 * <p>{@link RemembrancerProperties} — неизменяемая запись с дефолтами в компактном
 * конструкторе, поэтому тесты не создают её «пустой и с сеттерами», а берут готовый
 * снимок {@link #defaults()} и при необходимости подменяют отдельную секцию
 * {@code with*}-методом. Так тест не зависит от сигнатуры конструктора при добавлении
 * новых секций конфигурации.
 */
public final class TestProperties {

    private static final String TEST_WORKSPACE = "build/test-workspace";

    private TestProperties() {
    }

    /** Снимок конфигурации с дефолтами из {@link RemembrancerProperties}. */
    public static RemembrancerProperties defaults() {
        return new RemembrancerProperties(
                TEST_WORKSPACE,
                null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null);
    }

    /** Конфигурация с заданными детерминированными guardrails. */
    public static RemembrancerProperties withGuardrails(int maxLength, List<String> denylist) {
        RemembrancerProperties d = defaults();
        return new RemembrancerProperties(
                d.workspace(), d.locale(), d.llm(), d.session(), d.reflection(), d.knowledge(),
                new RemembrancerProperties.Guardrails(maxLength, denylist),
                d.judge(), d.confidence(), d.topics(), d.preflight(), d.pending(), d.background(),
                d.externalTools(), d.websearch(), d.images(), d.tasks(), d.db());
    }

    /** Конфигурация с включённым или выключенным LLM-судьёй во входном guardrail. */
    public static RemembrancerProperties withInputJudge(boolean enabled) {
        RemembrancerProperties d = defaults();
        var judge = d.judge();
        return new RemembrancerProperties(
                d.workspace(), d.locale(), d.llm(), d.session(), d.reflection(), d.knowledge(),
                d.guardrails(),
                new RemembrancerProperties.Judge(
                        judge.model(), judge.temperature(), enabled, judge.contextTokens(),
                        judge.answerContextTokens()),
                d.confidence(), d.topics(), d.preflight(), d.pending(), d.background(),
                d.externalTools(), d.websearch(), d.images(), d.tasks(), d.db());
    }

    /** Конфигурация с заданным порогом уверенности. */
    public static RemembrancerProperties withConfidenceThreshold(double threshold) {
        RemembrancerProperties d = defaults();
        return new RemembrancerProperties(
                d.workspace(), d.locale(), d.llm(), d.session(), d.reflection(), d.knowledge(),
                d.guardrails(), d.judge(),
                new RemembrancerProperties.Confidence(threshold),
                d.topics(), d.preflight(), d.pending(), d.background(),
                d.externalTools(), d.websearch(), d.images(), d.tasks(), d.db());
    }
}
