package it.lap.roomflow.notification;

import static com.tngtech.archunit.core.domain.JavaClass.Predicates.assignableTo;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noFields;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Mechanical architecture rules from CLAUDE.md and docs/guidelines.md, checked on every build.
 * Classes are matched by name so the rules work whether or not a library is on this service's classpath.
 */
@AnalyzeClasses(packages = "it.lap.roomflow.notification", importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTest {

    private static final String KAFKA_LISTENER = "org.springframework.kafka.annotation.KafkaListener";

    private static final DescribedPredicate<JavaClass> KAFKA_LISTENERS =
            DescribedPredicate.describe("are Kafka listeners", javaClass ->
                    javaClass.isAnnotatedWith(KAFKA_LISTENER)
                            || javaClass.getMethods().stream().anyMatch(method -> method.isAnnotatedWith(KAFKA_LISTENER)));

    /** Services talk only through Kafka; the gateway is the only synchronous entry point. */
    @ArchTest
    static final ArchRule noHttpClients = noClasses()
            .should().dependOnClassesThat().haveNameMatching(
                    "org\\.springframework\\.web\\.client\\.(RestClient|RestTemplate)(\\$.*)?"
                            + "|org\\.springframework\\.web\\.reactive\\.function\\.client\\.WebClient(\\$.*)?"
                            + "|java\\.net\\.http\\.HttpClient(\\$.*)?")
            .because("services talk only through Kafka (CLAUDE.md#architecture-invariants)");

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

    /** Listeners hand the event to a service, which owns the transaction and the processed_event check. */
    @ArchTest
    static final ArchRule listenersCallServices = noClasses()
            .that(KAFKA_LISTENERS)
            .should().dependOnClassesThat(
                    assignableTo("org.springframework.data.repository.Repository")
                            .or(assignableTo("org.springframework.jdbc.core.simple.JdbcClient"))
                            .or(assignableTo("org.springframework.jdbc.core.JdbcOperations"))
                            .or(assignableTo("org.springframework.jdbc.core.namedparam.NamedParameterJdbcOperations"))
                            .or(assignableTo("jakarta.persistence.EntityManager")))
            .because("Kafka listeners call a service and contain no data access (docs/guidelines.md#java-and-spring)")
            .allowEmptyShould(true);
}
