package kavalex.remembrancer.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

/**
 * Настройки приложения из namespace {@code remembrancer.*} (шаг 00-06).
 *
 * <p>Регистрируется автоматически через {@code @ConfigurationPropertiesScan}
 * на {@code RemembrancerConfig}.
 */
@Getter
@Setter
@ConfigurationProperties(prefix = "remembrancer")
public class RemembrancerProperties {

    /** Корень рабочей директории (БД, промпты, архивы). */
    private String workspace = System.getProperty("user.home") + "/.remembrancer";

    /** Язык интерфейса (FR-I18N). По умолчанию — русский. */
    private String locale = "ru";

    private Llm llm = new Llm();
    private Session session = new Session();
    private Reflection reflection = new Reflection();
    private Knowledge knowledge = new Knowledge();
    private Decision decision = new Decision();
    private Preflight preflight = new Preflight();
    private Pending pending = new Pending();
    private ExternalTools externalTools = new ExternalTools();
    private Websearch websearch = new Websearch();
    private Images images = new Images();

    @Getter
    @Setter
    public static class Llm {
        /** Провайдер LLM: {@code ollama} (локально), {@code openai}, {@code hybrid}. */
        private String provider = "ollama";
    }

    @Getter
    @Setter
    public static class Session {
        private int timeoutMinutes = 60;
    }

    @Getter
    @Setter
    public static class Reflection {
        private boolean enabled = true;
        private String schedule = "0 0 2 * * *";
    }

    @Getter
    @Setter
    public static class Knowledge {
        /** Интервал ревью по умолчанию, например {@code 3m} (3 месяца). */
        private String defaultReviewInterval = "3m";
    }

    @Getter
    @Setter
    public static class Decision {
        private GreetingRouter greetingRouter = new GreetingRouter();

        @Getter
        @Setter
        public static class GreetingRouter {
            private double thresholdAuto = 0.7;
            private double thresholdList = 0.4;
        }
    }

    @Getter
    @Setter
    public static class Preflight {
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
        private int maxAttempts = 4;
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
        private int rateLimitPerMinute = 5;
    }

    @Getter
    @Setter
    public static class Images {
        private int maxSizeMb = 10;
        private List<String> allowedExtensions = List.of("png", "jpg", "jpeg", "gif", "webp", "svg");
    }
}
