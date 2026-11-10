package kavalex.remembrancer;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaMethodCall;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;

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

    @Test
    void uiDoesNotDependOnStorage() {
        rule(noClasses()
                        .that().resideInAPackage(BASE + ".ui..")
                        .should().dependOnClassesThat().resideInAPackage(BASE + ".storage.."),
                "ui must not depend on storage");
    }

    @Test
    void servicesDoesNotDependOnUi() {
        rule(noClasses()
                        .that().resideInAPackage(BASE + ".services..")
                        .should().dependOnClassesThat().resideInAPackage(BASE + ".ui.."),
                "services must not depend on ui");
    }

    @Test
    void llmDoesNotDependOnCore() {
        // Шаг 02-06: направление core → llm (маркер DialogToolProvider и реализации).
        rule(noClasses()
                        .that().resideInAPackage(BASE + ".llm..")
                        .should().dependOnClassesThat().resideInAPackage(BASE + ".core.."),
                "llm must not depend on core (only the opposite; ChatClientConfig consumes the marker via List<DialogToolProvider>)");
    }

    /**
     * FX-04: нарушение, из-за которого {@code TopicRouter} переехал в {@code services}.
     */
    @Test
    void coreDoesNotDependOnStorage() {
        rule(noClasses()
                        .that().resideInAPackage(BASE + ".core..")
                        .should().dependOnClassesThat().resideInAPackage(BASE + ".storage.."),
                "core must not depend on storage (ENGINEERING §1)");
    }

    /**
     * FX-04: инвариант, который вынудил перенос {@code TopicRouter} — {@code services} не видит {@code core}.
     */
    @Test
    void servicesDoesNotDependOnCore() {
        rule(noClasses()
                        .that().resideInAPackage(BASE + ".services..")
                        .should().dependOnClassesThat().resideInAPackage(BASE + ".core.."),
                "services must not depend on core (ENGINEERING §1)");
    }

    /**
     * Слой {@code storage} зависит только от JDBC-драйверов, {@code config} и внешних библиотек.
     */
    @Test
    void storageDependsOnlyOnConfigAndJdbc() {
        rule(noClasses()
                        .that().resideInAPackage(BASE + ".storage..")
                        .should().dependOnClassesThat().resideInAnyPackage(
                                BASE + ".ui..", BASE + ".services..", BASE + ".core..",
                                BASE + ".llm..", BASE + ".nli..",
                                BASE + ".tasks..", BASE + ".media..", BASE + ".voice..",
                                BASE + ".web..", BASE + ".external.."),
                "storage must not depend on upper layers (ENGINEERING §1)");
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

    @Test
    void noCyclesBetweenPackages() {
        rule(slices()
                        .matching("kavalex.remembrancer.(*)..")
                        .should().beFreeOfCycles(),
                "packages must be free of cycles");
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
