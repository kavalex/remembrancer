package kavalex.remembrancer.properties;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;
import java.util.List;

/**
 * Настройки приложения из namespace {@code remembrancer.*} (шаг 00-06).
 *
 * <p>Регистрируется через {@code @ConfigurationPropertiesScan} на
 * {@code RemembrancerConfig}. Значения валидируются при старте ({@code @Validated},
 * JSR-303): некорректная конфигурация прерывает запуск (ENGINEERING §3.3).
 *
 * <p><b>Запись (record), а не изменяемый класс.</b> Конфигурация — неизменяемый снимок
 * на старте: constructor binding Spring Boot, отсутствие сеттеров и полей-мутаторов
 * (ENGINEERING §3.3, §4). Отсутствующие в {@code application.yml} секции подставляет
 * компактный конструктор — дефолт задан <b>один раз</b>, в этом файле, и не дублируется
 * в {@code application.yml} (ENGINEERING §8, «дубль дефолта»).
 */
@Validated
@ConfigurationProperties(prefix = "remembrancer")
public record RemembrancerProperties(
        /**
         * Корень рабочей директории (БД, промпты, архивы). Дефолта нет намеренно:
         * значение задаётся в {@code application.yml} (единственный источник).
         */
        @NotBlank String workspace,

        /**
         * Язык интерфейса (FR-I18N). По умолчанию — русский.
         */
        @NotBlank String locale,

        @Valid Llm llm,
        @Valid Session session,
        @Valid Reflection reflection,
        @Valid Knowledge knowledge,
        @Valid Guardrails guardrails,
        @Valid Judge judge,
        @Valid Confidence confidence,
        @Valid Topics topics,
        @Valid Preflight preflight,
        @Valid Pending pending,
        @Valid Background background,
        @Valid ExternalTools externalTools,
        @Valid Websearch websearch,
        @Valid Images images,
        @Valid Tasks tasks,
        @Valid Db db
) {

    /**
     * Подставляет дефолты для секций, отсутствующих в конфигурации. Boot передаёт
     * {@code null} для незаданных компонентов записи, поэтому вся логика дефолтов
     * собрана здесь.
     */
    public RemembrancerProperties {
        locale = locale == null ? "ru" : locale;
        llm = llm == null ? new Llm("ollama") : llm;
        session = session == null ? new Session(60) : session;
        reflection = reflection == null ? new Reflection(true, "0 0 2 * * *") : reflection;
        knowledge = knowledge == null ? new Knowledge("3m") : knowledge;
        guardrails = guardrails == null ? new Guardrails(4_000, List.of()) : guardrails;
        judge = judge == null ? new Judge("qwen2.5:7b", 0.0, true, 4096, 8192) : judge;
        confidence = confidence == null ? new Confidence(0.6) : confidence;
        topics = topics == null ? new Topics(List.of()) : topics;
        preflight = preflight == null ? new Preflight(new Preflight.Checks(true, true)) : preflight;
        pending = pending == null ? new Pending(4, List.of(1, 5, 15, 60)) : pending;
        background = background == null ? new Background(
                Duration.ofSeconds(60), Duration.ofSeconds(30), Duration.ofSeconds(30)) : background;
        externalTools = externalTools == null
                ? new ExternalTools(List.of(), List.of("PATH", "HOME", "LANG"), 1)
                : externalTools;
        websearch = websearch == null ? new Websearch(5) : websearch;
        images = images == null
                ? new Images(10, List.of("png", "jpg", "jpeg", "gif", "webp", "svg"))
                : images;
        tasks = tasks == null
                ? new Tasks(new Tasks.Summarize("qwen2.5:7b", 0.1, 12_000, 8192))
                : tasks;
        db = db == null ? new Db(new Db.Writer(1), new Db.Read(4)) : db;
    }

    public record Llm(
            /**
             * Провайдер LLM.
             *
             * <p><b>Сейчас поддерживается только {@code ollama}</b> (локально).
             * Облачные провайдеры из D-A6 ({@code openai}, {@code anthropic}) ещё не
             * реализованы: в коде нет их стартеров, {@code ChatModel} создаётся из
             * {@code spring.ai.ollama.*}. Значение проверяется в pre-flight
             * ({@code StartupChecker}), чтобы неверная настройка не приводила к молчаливой
             * работе на локальной модели.
             */
            @DefaultValue("ollama") @NotBlank String provider
    ) {
    }

    public record Session(
            @DefaultValue("60") @Positive int timeoutMinutes
    ) {
    }

    public record Reflection(
            @DefaultValue("true") boolean enabled,
            @DefaultValue("0 0 2 * * *") @NotBlank String schedule
    ) {
    }

    public record Knowledge(
            /**
             * Интервал ревью по умолчанию, например {@code 3m} (3 месяца).
             */
            @DefaultValue("3m") @NotBlank String defaultReviewInterval
    ) {
    }

    /**
     * Детерминированные input guardrails (WF-21 точка №9, FR-D-13).
     *
     * <p>Подключаются в цепочку {@code ChatClient} как {@code llm.RulesGuardAdvisor} и
     * выполняются <b>до</b> вызова модели — отклонённый запрос не расходует токены и не
     * порождает ответа (D-GUARDRAILS-IN-CHAIN).
     */
    public record Guardrails(
            /**
             * Максимальная длина пользовательской реплики в символах; длиннее — отказ
             * без обращения к модели.
             */
            @DefaultValue("4000") @Positive int maxLength,

            /**
             * Стоп-фразы (без учёта регистра): запрос, содержащий любую из них,
             * отклоняется правилом до вызова модели. Пустой список — правило выключено.
             */
            List<String> denylist
    ) {
        public Guardrails {
            denylist = denylist == null ? List.of() : List.copyOf(denylist);
        }
    }

    /**
     * LLM-судья (WF-21 точки №5, №9, №10).
     *
     * <p>Одна модель-судья обслуживает две задачи с разными системными промптами и
     * <b>разным объёмом входа</b>: входной guardrail (короткий запрос) и confidence
     * gating (весь ответ ассистента). Поэтому контекст задаётся отдельно —
     * {@link #contextTokens()} и {@link #answerContextTokens()}. Модель — отдельная
     * от диалоговой: судья работает на коротких текстах, поэтому меньше и дешевле
     * (qwen2.5:7b).
     */
    public record Judge(
            @DefaultValue("qwen2.5:7b") @NotBlank String model,

            /**
             * Температура 0 — судейские вердикты должны быть воспроизводимыми.
             */
            @DefaultValue("0.0") @DecimalMin("0.0") @DecimalMax("2.0") double temperature,

            /**
             * Включить LLM-судью в input guardrail. Выключение оставляет только
             * детерминированные правила ({@link Guardrails}).
             */
            @DefaultValue("true") boolean inputGuardEnabled,

            /**
             * Контекст входного guardrail (05-audit-23, 05-audit-43). Вход ограничен
             * {@code remembrancer.guardrails.max-length} (4000 символов ≈ 1300 токенов),
             * поэтому 4096 даёт трёхкратный запас; 16k из
             * {@code spring.ai.ollama.chat.num-ctx} — избыточный резерв памяти на каждый
             * вызов, а Ollama выделяет контекст под запрос целиком.
             */
            @DefaultValue("4096") @Positive int contextTokens,

            /**
             * Контекст оценки уверенности (05-audit-43, 05-audit-50). На вход идёт весь
             * ответ ассистента, а не короткий запрос: 8192 токена (≈25–30 тыс. символов)
             * заведомо больше любого ответа локальной модели, поэтому вердикт не
             * считается по молча обрезанному тексту.
             *
             * <p>Свойство живёт здесь, а не в {@code confidence}: это резерв контекста
             * <em>модели-судьи</em>, а секция {@code confidence} задаёт продуктовый порог
             * (когда показывать пометку), а не параметры модели.
             */
            @DefaultValue("8192") @Positive int answerContextTokens
    ) {
    }

    /**
     * Confidence gating (WF-21 точка №10, FR-JEV-07).
     *
     * <p>{@code ConfidenceService} возвращает оценку уверенности в {@code [0, 1]},
     * вызывающий код сравнивает её с порогом. Значение — стартовое, калибровка
     * порога — Phase 7.
     */
    public record Confidence(
            /**
             * Порог уверенности: при {@code score < threshold} в UI добавляется пометка
             * «Низкая уверенность, проверьте», ответ при этом не блокируется (WF-21 §23).
             */
            @DefaultValue("0.6") @DecimalMin("0.0") @DecimalMax("1.0") double threshold
    ) {
    }

    /**
     * Настройки тем (шаг 03-04, FR-G-06).
     *
     * <p><b>Дефолтного списка тем в коде нет намеренно</b> (ENGINEERING §8, «Дубль дефолта»):
     * единственный источник значений — {@code application.yml}, секция
     * {@code remembrancer.topics.defaults}. Пустой список в конфигурации прерывает запуск
     * ({@code @NotEmpty}) — приложению без тем нельзя работать: роутер первого сообщения (03-05)
     * и дерево тем (03-07) строятся на них.
     */
    public record Topics(
            /**
             * Темы, которые добавляются при первом запуске в пустую таблицу {@code topics}.
             */
            @Valid @NotEmpty List<DefaultTopic> defaults
    ) {
        public Topics {
            defaults = defaults == null ? List.of() : List.copyOf(defaults);
        }

        /**
         * Одна дефолтная тема из конфигурации.
         *
         * @param topicId     идентификатор (kebab-case, как даёт {@code TopicIds.kebab})
         * @param displayName отображаемое имя темы
         * @param description описание темы (необязательно)
         */
        public record DefaultTopic(
                @NotBlank String topicId,
                @NotBlank String displayName,
                String description
        ) {
        }
    }

    public record Preflight(
            @Valid Checks checks
    ) {
        public Preflight {
            checks = checks == null ? new Checks(true, true) : checks;
        }

        public record Checks(
                @DefaultValue("true") boolean llm,
                @DefaultValue("true") boolean models
        ) {
        }
    }

    public record Pending(
            @DefaultValue("4") @Positive int maxAttempts,
            @NotEmpty @Size(min = 1) List<@Positive Integer> backoffMinutes
    ) {
        public Pending {
            backoffMinutes = backoffMinutes == null ? List.of(1, 5, 15, 60) : List.copyOf(backoffMinutes);
        }

        /**
         * Каждая попытка должна иметь свою паузу: иначе сервис молча клампировал бы
         * индекс и расписание перестало бы соответствовать I-26. Ошибка конфигурации
         * обязана останавливать старт (ENGINEERING §3.3).
         */
        @AssertTrue(message = "backoff-minutes должен покрывать все попытки (размер >= max-attempts)")
        public boolean isBackoffCoversAttempts() {
            return backoffMinutes != null && backoffMinutes.size() >= maxAttempts;
        }
    }

    /**
     * Периоды фоновых задач. Запускаются после миграций Flyway из
     * {@code StartupInitializer} через {@code BackgroundJobsStarter}, а не в
     * {@code @PostConstruct} бинов (05-audit-58; аудит фазы 06).
     */
    public record Background(
            @DefaultValue("60s") Duration sessionTimeout,
            @DefaultValue("30s") Duration resourceCheck,
            @DefaultValue("30s") Duration retry
    ) {
    }

    public record ExternalTools(
            List<String> allowed,
            List<String> envWhitelist,
            @DefaultValue("1") int stdoutLimitMb
    ) {
        public ExternalTools {
            allowed = allowed == null ? List.of() : List.copyOf(allowed);
            envWhitelist = envWhitelist == null
                    ? List.of("PATH", "HOME", "LANG")
                    : List.copyOf(envWhitelist);
        }
    }

    public record Websearch(
            @DefaultValue("5") @Positive int rateLimitPerMinute
    ) {
    }

    public record Images(
            @DefaultValue("10") @Positive int maxSizeMb,
            @NotEmpty List<String> allowedExtensions
    ) {
        public Images {
            allowedExtensions = allowedExtensions == null
                    ? List.of("png", "jpg", "jpeg", "gif", "webp", "svg")
                    : List.copyOf(allowedExtensions);
        }
    }

    /**
     * Размеры пулов SQLite (05-audit-37): единственные технические параметры, которые
     * раньше жили в {@code @Value} с inline-дефолтами мимо этой записи — без валидации
     * и без единого места для значений.
     *
     * <p>Writer-пул равен единице по замыслу (D-CONCURRENCY): параллельные писатели
     * невозможны, сериализация — на уровне пула. Read-пул (4) обслуживает
     * самостоятельные чтения, чтобы поиск не вставал в очередь за записью.
     */
    public record Db(
            @Valid Writer writer,
            @Valid Read read
    ) {
        public Db {
            writer = writer == null ? new Writer(1) : writer;
            read = read == null ? new Read(4) : read;
        }

        public record Writer(
                @DefaultValue("1") @Positive int maxPoolSize
        ) {
        }

        public record Read(
                @DefaultValue("4") @Positive int maxPoolSize
        ) {
        }
    }

    public record Tasks(
            @Valid Summarize summarize
    ) {
        public Tasks {
            summarize = summarize == null
                    ? new Summarize("qwen2.5:7b", 0.1, 12_000, 8192)
                    : summarize;
        }

        public record Summarize(
                @DefaultValue("qwen2.5:7b") @NotBlank String model,
                @DefaultValue("0.1") double temperature,

                /**
                 * Бюджет символов транскрипта для LLM (Step 02-01).
                 */
                @DefaultValue("12000") @Positive int transcriptMaxChars,

                /**
                 * Размер контекстного окна суммаризатора (05-audit-23): транскрипт
                 * ограничен {@code transcriptMaxChars} (≈3–4k токенов), поэтому 8k
                 * достаточно и вдвое экономнее общего дефолта 16384.
                 */
                @DefaultValue("8192") @Positive int contextTokens
        ) {
        }
    }
}
