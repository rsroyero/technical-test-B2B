package com.b2b.orders.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

@AnalyzeClasses(packages = "com.b2b.orders", importOptions = ImportOption.DoNotIncludeTests.class)
class DomainIsolationTest {

    @ArchTest
    static final ArchRule domainDependsOnlyOnTheJdkAndItself = classes()
            .that().resideInAPackage("com.b2b.orders.domain..")
            .should().onlyDependOnClassesThat().resideInAnyPackage("java..", "com.b2b.orders.domain..")
            .because("the domain must not depend on Spring, Kafka, MongoDB, HTTP clients, Jackson or external DTOs");
}
