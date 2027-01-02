package com.stockflow.notification.architecture;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;

import org.junit.jupiter.api.Test;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

class ArchitectureTest {

    private static final JavaClasses CLASSES =
            new ClassFileImporter()
                    .withImportOption(
                            new ImportOption.DoNotIncludeTests()
                    )
                    .importPackages("com.stockflow.notification");

    @Test
    void domainMustRemainIndependentOfInfrastructure() {

        noClasses()
                .that()
                .resideInAPackage("..domain..")
                .should()
                .dependOnClassesThat()
                .resideInAnyPackage(
                        "..application..",
                        "..adapter..",
                        "..configuration..",
                        "org.springframework..",
                        "io.grpc..",
                        "java.sql..",
                        "jakarta.persistence..",
                        "javax.persistence..",
                        "io.github.resilience4j..",
                        "io.micrometer..",
                        "org.springframework.amqp..",
                        "com.rabbitmq..",
                        "org.springframework.mail..",
                        "jakarta.mail..",
                        "com.stockflow.contracts.."
                )
                .because(
                        "Domain rules must remain independent "
                                + "of application and infrastructure concerns"
                )
                .check(CLASSES);
    }

    @Test
    void applicationMustNotDependOnInfrastructureAdapters() {

        noClasses()
                .that()
                .resideInAPackage("..application..")
                .should()
                .dependOnClassesThat()
                .resideInAnyPackage(
                        "..adapter..",
                        "..configuration..",
                        "io.grpc..",
                        "java.sql..",
                        "org.springframework.jdbc..",
                        "org.springframework.web..",
                        "org.springframework.security..",
                        "io.github.resilience4j..",
                        "io.micrometer..",
                        "org.springframework.amqp..",
                        "com.rabbitmq..",
                        "org.springframework.mail..",
                        "jakarta.mail..",
                        "com.stockflow.contracts.."
                )
                .because(
                        "Application use cases must communicate "
                                + "with infrastructure through ports"
                )
                .check(CLASSES);
    }
}
