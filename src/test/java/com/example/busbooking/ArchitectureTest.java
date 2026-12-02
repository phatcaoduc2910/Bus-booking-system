package com.example.busbooking;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

class ArchitectureTest {
    private static final JavaClasses CLASSES = new ClassFileImporter()
            .withImportOption(new ImportOption.DoNotIncludeTests())
            .importPackages("com.example.busbooking");

    @Test
    void businessAndDomainMustNotDependOnFrameworks() {
        noClasses()
                .that().resideInAnyPackage(
                        "com.example.busbooking.business..",
                        "com.example.busbooking.domain..")
                .should().dependOnClassesThat()
                .resideInAnyPackage(
                        "org.springframework..",
                        "jakarta.persistence..",
                        "jakarta.servlet..",
                        "org.hibernate..")
                .check(CLASSES);
    }

    @Test
    void businessMustNotDependOnOuterLayers() {
        noClasses()
                .that().resideInAPackage("com.example.busbooking.business..")
                .should().dependOnClassesThat()
                .resideInAnyPackage(
                        "com.example.busbooking.api..",
                        "com.example.busbooking.config..",
                        "com.example.busbooking.data..",
                        "com.example.busbooking.exception..",
                        "com.example.busbooking.notification..",
                        "com.example.busbooking.security..")
                .check(CLASSES);
    }

    @Test
    void domainMustNotDependOnOtherApplicationLayers() {
        noClasses()
                .that().resideInAPackage("com.example.busbooking.domain..")
                .should().dependOnClassesThat()
                .resideInAnyPackage(
                        "com.example.busbooking.business..",
                        "com.example.busbooking.api..",
                        "com.example.busbooking.config..",
                        "com.example.busbooking.data..",
                        "com.example.busbooking.exception..",
                        "com.example.busbooking.notification..",
                        "com.example.busbooking.security..")
                .check(CLASSES);
    }
}
