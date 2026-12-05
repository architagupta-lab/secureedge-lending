package in.secureedge.lending;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.fields;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.methods;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noFields;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import java.time.LocalDate;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;
import org.springframework.modulith.core.ApplicationModules;
import org.springframework.modulith.docs.Documenter;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.RestController;

/**
 * Architecture gate (Blueprint 6.1, 7.4, 14.1). CI fails if any rule breaks.
 * Run {@code mvn test -Dtest=ModularityTest} after adding a module.
 */
class ModularityTest {

    private static final ApplicationModules MODULES = ApplicationModules.of(LendingApplication.class);
    private static final JavaClasses MAIN = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("in.secureedge.lending");

    @Test
    void modulesOnlyUseEachOthersPublicApi() {
        MODULES.verify();
    }

    @Test
    void writeModuleDocumentation() {
        // Generates target/spring-modulith-docs (C4 / PlantUML diagrams + module canvases).
        new Documenter(MODULES).writeDocumentation();
    }

    @Test
    void businessCodeUsesBusinessDateNotSystemDate() {
        noClasses().should().callMethod(LocalDate.class, "now")
                .orShould().callMethod(LocalDateTime.class, "now")
                .because("use BusinessDateService.today() (Blueprint 5.4)")
                .check(MAIN);
    }

    @Test
    void noFloatingPointMoney() {
        // Instance fields only: amounts live on entities/DTOs. Static constants such as similarity
        // thresholds (NameMatcher) are not money and may be double.
        noFields().that().areNotStatic()
                .should().haveRawType(double.class).orShould().haveRawType(Double.class)
                .orShould().haveRawType(float.class).orShould().haveRawType(Float.class)
                .because("money is BigDecimal / Money (Blueprint 7.4 rule 1)")
                .check(MAIN);
    }

    @Test
    void controllersAreNotTransactional() {
        methods().that().areDeclaredInClassesThat().areAnnotatedWith(RestController.class)
                .should().notBeAnnotatedWith(Transactional.class)
                .because("@Transactional lives on application services only (Blueprint 7.4 rule 3)")
                .check(MAIN);
    }

    @Test
    void controllersDoNotTouchRepositories() {
        noClasses().that().resideInAPackage("..controller..")
                .should().dependOnClassesThat().haveSimpleNameEndingWith("Repository")
                .check(MAIN);
    }

    @Test
    void entitiesHaveNoPublicSetters() {
        methods().that().areDeclaredInClassesThat().areAnnotatedWith(jakarta.persistence.Entity.class)
                .and().haveNameStartingWith("set").and().arePublic()
                .should().haveNameMatching("setEmployment") // explicit, validated domain method
                .because("entities change through domain methods, not setters")
                .allowEmptyShould(true)
                .check(MAIN);
    }

    @Test
    void noFieldInjection() {
        fields().should().notBeAnnotatedWith(org.springframework.beans.factory.annotation.Autowired.class)
                .check(MAIN);
    }

    /** A read-only transaction cannot draw sequence values (PostgreSQL), so it must not write audit records. */
    @Test
    void readOnlyTransactionsDoNotWriteAudit() {
        java.util.List<String> violations = new java.util.ArrayList<>();
        for (com.tngtech.archunit.core.domain.JavaClass c : MAIN) {
            for (com.tngtech.archunit.core.domain.JavaMethod m : c.getMethods()) {
                if (m.isAnnotatedWith(Transactional.class) && m.getAnnotationOfType(Transactional.class).readOnly()
                        && m.getMethodCallsFromSelf().stream().anyMatch(call -> call.getTargetOwner()
                                .isAssignableTo(in.secureedge.lending.platform.audit.api.AuditApi.class))) {
                    violations.add(c.getSimpleName() + "." + m.getName());
                }
            }
        }
        org.assertj.core.api.Assertions.assertThat(violations)
                .as("read-only transactions calling AuditApi (PostgreSQL refuses nextval() in read-only transactions)")
                .isEmpty();
    }
}
