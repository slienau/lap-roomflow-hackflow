package it.lap.roomflow.gateway;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noFields;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Mechanical architecture rules from CLAUDE.md and docs/guidelines.md, checked on every build.
 * The gateway is the synchronous entry point, so unlike the other services it may use HTTP clients.
 */
@AnalyzeClasses(packages = "it.lap.roomflow.gateway", importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTest {

    /** Configuration comes from application.yaml, not from the environment directly. */
    @ArchTest
    static final ArchRule noSystemGetenv = noClasses()
            .should().callMethod(System.class, "getenv")
            .orShould().callMethod(System.class, "getenv", String.class)
            .because("env vars are read only in application.yaml (docs/guidelines.md#configuration)");

    @ArchTest
    static final ArchRule noFieldInjection = noFields()
            .should().beAnnotatedWith(Autowired.class)
            .because("only constructor injection is used (docs/guidelines.md#java-and-spring)")
            .allowEmptyShould(true);
}
