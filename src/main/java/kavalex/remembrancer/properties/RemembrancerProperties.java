package kavalex.remembrancer.properties;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Positive;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.util.List;

/**
 * Настройки приложения из namespace {@code remembrancer.*} (шаг 00-06).
 *
 * <p>Регистрируется через {@code @ConfigurationPropertiesScan} на
 * {@code RemembrancerConfig}. Значения валидируются при старте ({@code @Validated},
 * JSR-303): некорректная конфигурация прерывает запуск (ENGINEERING §3.3).
 */
@Getter
@Setter
@Validated
@ConfigurationProperties(prefix = "remembrancer")
public class RemembrancerProperties {

    /**
     * Корень рабочей директории (БД, промпты, архивы). Дефолт задаётся один раз —
     * {@code application.yml}.
     */
    @NotBlank
    private String workspace;

    /**
     * Язык интерфейса (FR-I18N). По умолчанию — русский.
     */
    @NotBlank
    private String locale = "ru";

    @Valid
    private Llm llm = new Llm();

    @Valid
    private Session session = new Session();

    @Valid
    private Reflection reflection = new Reflection();

    @Valid
    private Knowledge knowledge = new Knowledge();

    @Valid
    private Decision decision = new Decision();

    @Valid
    private Confidence confidence = new Confidence();

    @Valid
    private Topics topics = new Topics();

    @Valid
    private Preflight preflight = new Preflight();

    @Valid
    private Pending pending = new Pending();

    @Valid
    private ExternalTools externalTools = new ExternalTools();

    @Valid
    private Websearch websearch = new Websearch();

    @Valid
    private Images images = new Images();

    @Valid
    private Tasks tasks = new Tasks();

    @Getter
    @Setter
    public static class Llm {
        /**
         * Провайдер LLM: {@code ollama} (локально), {@code openai}, {@code hybrid}.
         */
        @NotBlank
        private String provider = "ollama";
    }

    @Getter
    @Setter
    public static class Session {
        @Positive
        private int timeoutMinutes = 60;
    }

    @Getter
    @Setter
    public static class Reflection {
        private boolean enabled = true;

        @NotBlank
        private String schedule = "0 0 2 * * *";
    }

    @Getter
    @Setter
    public static class Knowledge {
        /**
         * Интервал ревью по умолчанию, например {@code 3m} (3 месяца).
         */
        @NotBlank
        private String defaultReviewInterval = "3m";
    }

    @Getter
    @Setter
    public static class Decision {
        @Valid
        private GreetingRouter greetingRouter = new GreetingRouter();

        /**
         * Путь к файлу модели GLiNER2.5-Decide (ONNX, шаг 03-01). Абсолютный путь
         * используется как есть, относительный — от корня workspace
         * ({@link WorkspaceInitializer#getWorkspaceRoot()}). Дефолт задан один раз здесь,
         * в {@code application.yml} не дублируется (ENGINEERING §3.3, §8).
         *
         * <p><b>Имя файла — fp16-вариант.</b> Выгрузка {@code onnx-community/GLiNER2.5-Decide-ONNX}
         * хранит веса во внешнем файле: граф {@code model_fp16.onnx} (~289 КБ) ссылается на
         * {@code model_fp16.onnx_data} (872044544 Б, это и есть «≈832 МБ» из spike 00/08).
         * <b>Оба файла обязательны и не переименовываются</b> — ссылка на внешние данные хранится
         * внутри графа, и переименование любого из них ломает загрузку (D-GLINER-FP16-EXTERNAL-DATA).
         * {@code model.onnx} из того же репозитория — fp32-граф с весами на 1,62 ГБ, он здесь
         * не используется.
         */
        @NotBlank
        private String modelPath = "models/decision/model_fp16.onnx";

        /**
         * Путь к {@code tokenizer.json} DeBERTa-v3 токенизатора (шаг 03-02). Поставляется вместе
         * с моделью (та же выгрузка onnx-community/GLiNER2.5-Decide-ONNX), поэтому размещается в
         * {@code <workspace>/models/decision/} (согласованность с {@link #modelPath}, 03-01).
         * Дефолт задан один раз здесь, в {@code application.yml} не дублируется (ENGINEERING §3.3, §8).
         */
        @NotBlank
        private String tokenizerPath = "models/decision/tokenizer.json";

        /**
         * Число intra-op потоков CPU для ONNX Runtime (spike 00/08: 1 поток).
         */
        @Positive
        private int threads = 1;

        @Getter
        @Setter
        public static class GreetingRouter {
            private double thresholdAuto = 0.7;
            private double thresholdList = 0.4;
        }
    }

    /**
     * Confidence gating (шаг 03-06, WF-21 точка №10, FR-JEV-07).
     *
     * <p>Порог — единственная настройка: {@code DecisionService.score} возвращает
     * {@code P(confident)} в {@code [0, 1]}, вызывающий код сравнивает его с порогом.
     * Дефолт {@code 0.6} задан один раз здесь и <b>не дублируется</b> в
     * {@code application.yml} (ENGINEERING §8, «дубль дефолта»); значение — стартовое,
     * калибровка порога — Phase 7.
     */
    @Getter
    @Setter
    public static class Confidence {

        /**
         * Порог уверенности: при {@code score < threshold} в UI добавляется пометка
         * «Низкая уверенность, проверьте», ответ при этом не блокируется (WF-21 §23).
         */
        @DecimalMin("0.0")
        @DecimalMax("1.0")
        private double threshold = 0.6;
    }

    /**
     * Настройки тем (шаг 03-04, FR-G-06).
     *
     * <p><b>Дефолтного списка тем в классе нет намеренно</b> (ENGINEERING §8, «Дубль дефолта»):
     * единственный источник значений — {@code application.yml}, секция
     * {@code remembrancer.topics.defaults}. Пустой список в конфигурации прерывает запуск
     * ({@code @NotEmpty}) — приложению без тем нельзя работать: greeting-router (03-05)
     * и дерево тем (03-07) строятся на них.
     */
    @Getter
    @Setter
    public static class Topics {

        /** Темы, которые добавляются при первом запуске в пустую таблицу {@code topics}. */
        @Valid
        @NotEmpty
        private List<DefaultTopic> defaults = List.of();

        /**
         * Одна дефолтная тема из конфигурации.
         *
         * @param topicId     идентификатор (kebab-case, как даёт {@code TopicIds.kebab})
         * @param displayName отображаемое имя (метка классификатора GLiNER, 03-05)
         * @param description описание темы (необязательно)
         */
        @Getter
        @Setter
        public static class DefaultTopic {

            @NotBlank
            private String topicId;

            @NotBlank
            private String displayName;

            private String description;
        }
    }

    @Getter
    @Setter
    public static class Preflight {
        @Valid
        private Checks checks = new Checks();

        @Getter
        @Setter
        public static class Checks {
            private boolean llm = true;
            private boolean models = true;
        }
    }

    @Getter
    @Setter
    public static class Pending {
        @Positive
        private int maxAttempts = 4;

        @NotEmpty
        private List<Integer> backoffMinutes = List.of(1, 5, 15, 60);
    }

    @Getter
    @Setter
    public static class ExternalTools {
        private List<String> allowed = List.of();
        private List<String> envWhitelist = List.of("PATH", "HOME", "LANG");
        private int stdoutLimitMb = 1;
    }

    @Getter
    @Setter
    public static class Websearch {
        @Positive
        private int rateLimitPerMinute = 5;
    }

    @Getter
    @Setter
    public static class Images {
        @Positive
        private int maxSizeMb = 10;

        @NotEmpty
        private List<String> allowedExtensions = List.of("png", "jpg", "jpeg", "gif", "webp", "svg");
    }

    @Getter
    @Setter
    public static class Tasks {
        @Valid
        private Summarize summarize = new Summarize();

        @Getter
        @Setter
        public static class Summarize {
            @NotBlank
            private String model = "qwen2.5:7b-instruct";

            private double temperature = 0.1;

            /** Бюджет символов транскрипта для LLM (запас ниже num-ctx 16384; Step 02-01). */
            @Positive
            private int transcriptMaxChars = 12_000;
        }
    }
}
