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

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

class ArchitectureTest {

    private static final String BASE = "kavalex.remembrancer";

    private final JavaClasses classes = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages(BASE);

    @Test
    void uiDoesNotDependOnStorage() {
        rule(noClasses()
                        .that().resideInAPackage("..ui..")
                        .should().dependOnClassesThat().resideInAPackage("..storage.."),
                "ui must not depend on storage");
    }

    @Test
    void servicesDoesNotDependOnUi() {
        rule(noClasses()
                        .that().resideInAPackage("..services..")
                        .should().dependOnClassesThat().resideInAPackage("..ui.."),
                "services must not depend on ui");
    }

    @Test
    void llmDoesNotDependOnCore() {
        // Шаг 02-06: направление core → llm (маркер DialogToolProvider и реализации).
        rule(noClasses()
                        .that().resideInAPackage("..llm..")
                        .should().dependOnClassesThat().resideInAPackage("..core.."),
                "llm must not depend on core (only the opposite; ChatClientConfig consumes the marker via List<DialogToolProvider>)");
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
        ArchRule r = noClasses().should(new ArchCondition<JavaClass>("call Executors factory") {
            @Override
            public void check(JavaClass javaClass, ConditionEvents events) {
                for (JavaMethodCall call : javaClass.getMethodCallsFromSelf()) {
                    if (call.getTarget().getOwner().getName().equals("java.util.concurrent.Executors")
                            && call.getTarget().getName().startsWith("new")) {
                        events.add(SimpleConditionEvent.violated(call,
                                javaClass.getName() + " calls Executors." + call.getTarget().getName()));
                    }
                }
            }
        });
        rule(r, "no new Executors");
    }

    @Test
    void noSystemOutOrErr() {
        ArchRule r = noClasses().should(new ArchCondition<JavaClass>("use System.out/err") {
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
        });
        rule(r, "no System.out/err");
    }

    private void rule(ArchRule r, String description) {
        List<String> violations = r.evaluate(classes).getFailureReport().getDetails();
        org.junit.jupiter.api.Assertions.assertTrue(violations.isEmpty(),
                description + " violations: " + violations);
    }
}
