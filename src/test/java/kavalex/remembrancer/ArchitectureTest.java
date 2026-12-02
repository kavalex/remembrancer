package kavalex.remembrancer;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.domain.JavaMethodCall;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import javafx.application.Platform;
import org.junit.jupiter.api.Test;
import org.springframework.context.event.EventListener;

import java.util.List;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.stream.Collectors;
import java.util.concurrent.ScheduledExecutorService;

import kavalex.remembrancer.storage.SyntheticUpperLayerUser;
import kavalex.remembrancer.ui.SyntheticUiListener;

import static com.tngtech.archunit.library.Architectures.layeredArchitecture;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Статические правила архитектуры (ENGINEERING §1, §7.2, FX-04).
 *
 * <p>Пакеты слоёв заданы от {@code kavalex.remembrancer}, чтобы шаблон {@code ..core..} не
 * захватывал чужие пакеты вида {@code org.springframework.jdbc.core}.
 *
 * <p>Кастомные условия применяются через {@code classes().should(condition)}: форма
 * {@code noClasses().should(condition)} с условием, эмитящим событие только при совпадении,
 * в текущей версии ArchUnit не срабатывает (подтверждено прогоном — см. FX-04).
 */
class ArchitectureTest {

    private static final String BASE = "kavalex.remembrancer";

    private final JavaClasses classes = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages(BASE);

    /**
     * Матрица слоёв из {@code ENGINEERING §1} — как код, а не как проза (P53).
     *
     * <p><b>Почему одно правило вместо шести точечных.</b> Раньше здесь было шесть
     * отдельных {@code noClasses()} — по паре на каждое «нельзя». Из-за этого матрица
     * имела два источника истины: документация описывала восемь строк, тест проверял
     * пять пар, а фактические отклонения ({@code ui → llm}, {@code llm → storage},
     * {@code config → services}) не ловились вообще. Теперь разрешённое и запрещённое
     * описано в одном месте, и шестое отклонение уронит сборку с внятным сообщением.
     *
     * <p><b>Почему {@code consideringOnlyDependenciesInAnyPackage}.</b>
     * {@code consideringAllDependencies()} считает зависимостью и обращение к
     * {@code Object}, {@code String} и прочим типам JDK — правило падало бы на любой
     * строке. Нас интересуют только зависимости внутри {@code kavalex.remembrancer}.
     *
     * <p><b>Про {@code ensureAllClassesAreContainedInArchitectureIgnoring(BASE)}.</b>
     * Три класса композиционного корня ({@code Launcher}, {@code RemembrancerApplication},
     * {@code RemembrancerConfig}) лежат прямо в {@code kavalex.remembrancer} и не
     * принадлежат ни одному слою. Без исключения правило требовало бы определить для них
     * слой, хотя их роль — сборка приложения, а не слой.
     *
     * <p><b>Действующие отклонения от целевой матрицы</b> (зафиксированы здесь осознанно,
     * см. {@code D-LAYERS-AS-CODE} и {@code D-UI-USES-LLM-API}):
     * <ul>
     *   <li>{@code ui → llm} — {@code AssistantStreamer}/{@code AssistantStreamListener}
     *       и {@code LlmRuntimeInfo}. Порт в {@code services} невозможен: реализация в
     *       {@code llm} дала бы {@code llm → services}, а {@code services → llm} уже есть —
     *       пакетный цикл. Публичный API {@code llm} свободен от вендорных типов, что
     *       отдельно закреплено {@link #uiDoesNotDependOnSpringAiOrReactor()};</li>
     *   <li>{@code llm → storage} — {@code PromptLoader} читает промпты из workspace через
     *       {@code PromptInitializer}. Вынос загрузчика в {@code config} дал бы цикл
     *       {@code llm → config → services → llm};</li>
     *   <li>{@code config → services} — {@code ApplicationRunner}'ы композиционного корня
     *       ({@code StartupInitializer}, {@code EmbeddingBackfillRunner}).</li>
     * </ul>
     */
    @Test
    void layersFollowDependencyMatrix() {
        rule(layersRule(), "layers must follow the dependency matrix (ENGINEERING §1)");
    }

    /**
     * 05-audit-52: слой {@code ui} не работает с вендорами напрямую.
     *
     * <p>Пока {@code ChatStreamCoordinator} держал {@code ChatClient} и {@code Flux},
     * граница «Spring AI и Reactor не выходят за пределы {@code llm}» держалась только
     * на договорённости: {@code services → ui} и так запрещён, а вендорные типы
     * просачивались мимо портов. Теперь стрим идёт через
     * {@code llm.AssistantStreamer}/{@code AssistantStreamListener}.
     */
    @Test
    void uiDoesNotDependOnSpringAiOrReactor() {
        rule(noClasses()
                        .that().resideInAPackage(BASE + ".ui..")
                        .should().dependOnClassesThat().resideInAnyPackage(
                                "org.springframework.ai..", "reactor.."),
                "ui must not depend on Spring AI or Reactor (streaming goes through llm.AssistantStreamer)");
    }

    /** Матрица слоёв как правило — вынесена, чтобы канарейка проверяла ровно её. */
    private ArchRule layersRule() {
        return layeredArchitecture()
                        .consideringOnlyDependenciesInAnyPackage(BASE)
                        .layer("UI").definedBy(BASE + ".ui..")
                        .layer("Core").definedBy(BASE + ".core..")
                        .layer("Services").definedBy(BASE + ".services..")
                        .layer("Llm").definedBy(BASE + ".llm..")
                        .layer("Storage").definedBy(BASE + ".storage..")
                        .layer("Config").definedBy(BASE + ".config..")
                        .layer("Properties").definedBy(BASE + ".properties..")
                        .layer("I18n").definedBy(BASE + ".i18n..")
                        .whereLayer("UI").mayOnlyAccessLayers("Services", "I18n", "Llm")
                        .whereLayer("Core").mayOnlyAccessLayers("Services", "Llm")
                        .whereLayer("Services").mayOnlyAccessLayers("Storage", "Properties", "Llm")
                        .whereLayer("Llm").mayOnlyAccessLayers("Storage", "Properties")
                        .whereLayer("Storage").mayOnlyAccessLayers("Properties")
                        .whereLayer("Config").mayOnlyAccessLayers("Services", "Storage")
                        .whereLayer("Properties").mayNotAccessAnyLayer()
                        .whereLayer("I18n").mayNotAccessAnyLayer()
                        .ensureAllClassesAreContainedInArchitectureIgnoring(BASE);
    }


    /**
     * Канарейка P53: правило матрицы ловит синтетическое нарушение ({@code storage → ui}).
     *
     * <p>Без неё «зелёный» {@code layersFollowDependencyMatrix} означал бы только то, что
     * правило ничего не проверяет — ровно этот дефект был в FX-04 с {@code noClasses()}
     * и кастомным условием.
     */
    @Test
    void layersFollowDependencyMatrixDetectsSyntheticViolation() {
        JavaClasses synthetic = new ClassFileImporter()
                .importClasses(SyntheticUpperLayerUser.class);
        List<String> violations = layersRule()
                .evaluate(synthetic).getFailureReport().getDetails();
        assertFalse(violations.isEmpty(),
                "правило матрицы обязано ловить зависимость storage → ui");
    }

    @Test
    void noCyclesBetweenPackages() {
        rule(slices()
                        .matching("kavalex.remembrancer.(*)..")
                        .should().beFreeOfCycles(),
                "packages must be free of cycles");
    }

    /**
     * Аудит фазы 06: UI-слушатели событий, приходящих из сервисов, обязаны уходить
     * в FX-поток. Слушатели UI-событий ({@code MainWindowReadyEvent},
     * {@code ApplicationShutdownEvent}) уже вызываются на FX-потоке и не подпадают
     * под правило. Проверка транзитивна на один уровень —
     * {@code PendingCommandHandler.onMainWindowReady()} вызывает приватный
     * {@code submit()}, внутри которого и есть {@code Platform.runLater}.
     */
    @Test
    void uiEventListenersMarshalToFxThread() {
        ArchRule rule = classes().should(uiEventListenerMarshalsToFx());
        rule(rule, "UI @EventListener methods must marshal to the FX thread");

        // Канарейка: слушатель без runLater обязан ловиться правилом.
        JavaClasses synthetic = new ClassFileImporter().importClasses(SyntheticUiListener.class);
        List<String> violations = rule.evaluate(synthetic).getFailureReport().getDetails();
        assertFalse(violations.isEmpty(),
                "правило обязано ловить UI-слушатель без Platform.runLater");
    }

    private ArchCondition<JavaClass> uiEventListenerMarshalsToFx() {
        return new ArchCondition<JavaClass>("marshal Spring events to the JavaFX thread") {
            @Override
            public void check(JavaClass javaClass, ConditionEvents events) {
                if (!javaClass.getPackageName().startsWith(BASE + ".ui")) {
                    return;
                }
                for (JavaMethod listener : javaClass.getMethods()) {
                    if (listener.tryGetAnnotationOfType(EventListener.class.getName()).isEmpty()) {
                        continue;
                    }
                    String eventPackage = listener.getParameters().stream()
                            .findFirst()
                            .map(parameter -> parameter.getRawType().getPackageName())
                            .orElse("");
                    if (!eventPackage.startsWith(BASE + ".services")) {
                        continue;
                    }
                    Set<String> called = listener.getMethodCallsFromSelf().stream()
                            .map(call -> call.getTarget().getName())
                            .collect(Collectors.toSet());
                    boolean direct = callsRunLater(listener);
                    boolean viaHelper = javaClass.getMethods().stream()
                            .filter(method -> called.contains(method.getName()))
                            .anyMatch(ArchitectureTest::callsRunLater);
                    if (!direct && !viaHelper) {
                        events.add(SimpleConditionEvent.violated(listener,
                                javaClass.getName() + "." + listener.getName()
                                        + " is a UI event listener without Platform.runLater"));
                    }
                }
            }
        };
    }

    private static boolean callsRunLater(JavaMethod method) {
        return method.getMethodCallsFromSelf().stream()
                .anyMatch(call -> call.getTarget().getOwner().isEquivalentTo(Platform.class)
                        && "runLater".equals(call.getTarget().getName()));
    }

    @Test
    void noNewExecutors() {
        rule(noExecutorsFactory(), "no new Executors (ENGINEERING §3.5)");
    }

    @Test
    void noSystemOutOrErr() {
        rule(classes().should(noSystemOutOrErrCondition()), "no System.out/err (ENGINEERING §3.6)");
    }

    /**
     * Канарейка FX-04: доказывает, что правило {@code noNewExecutors} срабатывает на
     * синтетическом вызове {@code Executors.newSingleThreadScheduledExecutor}, а не слепо.
     */
    @Test
    void noNewExecutorsDetectsSyntheticUser() {
        JavaClasses synthetic = new ClassFileImporter()
                .importClasses(SyntheticExecutorsUser.class);
        List<String> violations = noExecutorsFactory()
                .evaluate(synthetic).getFailureReport().getDetails();
        assertFalse(violations.isEmpty(),
                "правило noNewExecutors обязано ловить Executors.newSingleThreadScheduledExecutor");
    }

    /**
     * Канарейка FX-04: правило {@code noSystemOutOrErr} ловит запись в {@code System.err}.
     */
    @Test
    void noSystemOutOrErrDetectsSyntheticUser() {
        JavaClasses synthetic = new ClassFileImporter()
                .importClasses(SyntheticSystemOutUser.class);
        List<String> violations = classes().should(noSystemOutOrErrCondition())
                .evaluate(synthetic).getFailureReport().getDetails();
        assertFalse(violations.isEmpty(),
                "правило noSystemOutOrErr обязано ловить System.err println");
    }

    private ArchRule noExecutorsFactory() {
        return classes().should(new ArchCondition<JavaClass>("call Executors factory") {
            @Override
            public void check(JavaClass javaClass, ConditionEvents events) {
                for (JavaMethodCall call : javaClass.getMethodCallsFromSelf()) {
                    if (call.getTarget().getOwner().isEquivalentTo(Executors.class)
                            && call.getTarget().getName().startsWith("new")) {
                        events.add(SimpleConditionEvent.violated(call,
                                javaClass.getName() + " calls Executors." + call.getTarget().getName()));
                    }
                }
            }
        });
    }

    private ArchCondition<JavaClass> noSystemOutOrErrCondition() {
        return new ArchCondition<>("use System.out/err") {
            @Override
            public void check(JavaClass javaClass, ConditionEvents events) {
                for (JavaMethodCall call : javaClass.getMethodCallsFromSelf()) {
                    String owner = call.getTarget().getOwner().getName();
                    String name = call.getTarget().getName();
                    boolean print = (name.equals("print") || name.equals("println"))
                            && owner.equals("java.io.PrintStream");
                    if (print) {
                        events.add(SimpleConditionEvent.violated(call,
                                javaClass.getName() + " uses System.out/err"));
                    }
                }
            }
        };
    }

    private void rule(ArchRule r, String description) {
        List<String> violations = r.evaluate(classes).getFailureReport().getDetails();
        assertTrue(violations.isEmpty(), description + " violations: " + violations);
    }

    @SuppressWarnings("unused")
    static final class SyntheticExecutorsUser {
        static ScheduledExecutorService create() {
            return Executors.newSingleThreadScheduledExecutor();
        }
    }

    @SuppressWarnings("unused")
    static final class SyntheticSystemOutUser {
        static void write() {
            System.err.println("canary");
        }
    }
}
