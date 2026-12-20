package com.example.scheduler.architecture;

import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAPackage;
import static com.tngtech.archunit.core.domain.properties.CanBeAnnotated.Predicates.annotatedWith;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noMethods;
import static com.tngtech.archunit.library.Architectures.layeredArchitecture;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

/**
 * Executable form of the boundaries in AGENTS.md and docs/engineering-guidelines.md §2. Agents may
 * not edit this file; a rule that blocks legitimate work is changed by a human.
 */
@AnalyzeClasses(
    packages = "com.example.scheduler",
    importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTest {

  private static final String ROOT = "com.example.scheduler";
  private static final String SPRING_TX =
      "org.springframework.transaction.annotation.Transactional";
  private static final String JAKARTA_TX = "jakarta.transaction.Transactional";
  private static final String ENTITY = "jakarta.persistence.Entity";

  /** No class outside {@code feature} may touch one of its JPA entities. */
  private static ArchRule entitiesStayIn(String feature) {
    String pkg = ROOT + "." + feature + "..";
    return noClasses()
        .that()
        .resideOutsideOfPackage(pkg)
        .should()
        .dependOnClassesThat(resideInAPackage(pkg).and(annotatedWith(ENTITY)))
        .because("features share read models, not entities")
        .allowEmptyShould(true);
  }

  // --- Booking layers -------------------------------------------------------------------

  @ArchTest
  static final ArchRule appointment_layers =
      layeredArchitecture()
          .consideringOnlyDependenciesInLayers()
          .layer("api")
          .definedBy(ROOT + ".appointment.api..")
          .layer("application")
          .definedBy(ROOT + ".appointment.application..")
          .layer("domain")
          .definedBy(ROOT + ".appointment.domain..")
          .layer("infrastructure")
          .definedBy(ROOT + ".appointment.infrastructure..")
          .whereLayer("api")
          .mayNotBeAccessedByAnyLayer()
          .whereLayer("application")
          .mayOnlyBeAccessedByLayers("api")
          .whereLayer("infrastructure")
          .mayNotBeAccessedByAnyLayer()
          .whereLayer("domain")
          .mayOnlyBeAccessedByLayers("api", "application", "infrastructure")
          .withOptionalLayers(true);

  @ArchTest
  static final ArchRule domain_is_framework_free =
      noClasses()
          .that()
          .resideInAPackage("..domain..")
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage("org.springframework..", "jakarta.persistence..", "org.hibernate..")
          .because("domain rules must be testable without Spring or a database")
          .allowEmptyShould(true);

  // --- Features ---------------------------------------------------------------------------

  @ArchTest
  static final ArchRule features_have_no_cycles =
      slices().matching(ROOT + ".(*)..").should().beFreeOfCycles().allowEmptyShould(true);

  @ArchTest
  static final ArchRule shared_depends_on_no_feature =
      noClasses()
          .that()
          .resideInAPackage(ROOT + ".shared..")
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage(
              ROOT + ".appointment..",
              ROOT + ".resource..",
              ROOT + ".catalog..",
              ROOT + ".customer..")
          .because("features build on shared, never the reverse")
          .allowEmptyShould(true);

  /**
   * Only these directions exist: appointment -> customer, resource, catalog; resource -> catalog.
   */
  private static ArchRule featureMayNotUse(String feature, String... others) {
    String[] pkgs =
        java.util.Arrays.stream(others).map(o -> ROOT + "." + o + "..").toArray(String[]::new);
    return noClasses()
        .that()
        .resideInAPackage(ROOT + "." + feature + "..")
        .should()
        .dependOnClassesThat()
        .resideInAnyPackage(pkgs)
        .because("feature dependencies follow system-design.md, Figure 2")
        .allowEmptyShould(true);
  }

  @ArchTest
  static final ArchRule resource_uses_only_catalog =
      featureMayNotUse("resource", "appointment", "customer");

  @ArchTest
  static final ArchRule catalog_uses_no_feature =
      featureMayNotUse("catalog", "appointment", "resource", "customer");

  @ArchTest
  static final ArchRule customer_uses_no_feature =
      featureMayNotUse("customer", "appointment", "resource", "catalog");

  @ArchTest
  static final ArchRule infrastructure_stays_inside_its_feature =
      noClasses()
          .that()
          .resideOutsideOfPackage(ROOT + ".appointment..")
          .should()
          .dependOnClassesThat()
          .resideInAPackage(ROOT + ".appointment.infrastructure..")
          .allowEmptyShould(true);

  @ArchTest
  static final ArchRule entities_do_not_reach_the_api =
      noClasses()
          .that()
          .resideInAPackage("..api..")
          .should()
          .dependOnClassesThat()
          .areAnnotatedWith("jakarta.persistence.Entity")
          .because("controllers return DTOs; JPA entities stay in infrastructure")
          .allowEmptyShould(true);

  @ArchTest static final ArchRule appointment_entities_stay_home = entitiesStayIn("appointment");
  @ArchTest static final ArchRule resource_entities_stay_home = entitiesStayIn("resource");
  @ArchTest static final ArchRule catalog_entities_stay_home = entitiesStayIn("catalog");
  @ArchTest static final ArchRule customer_entities_stay_home = entitiesStayIn("customer");

  @ArchTest
  static final ArchRule booking_entities_live_in_infrastructure =
      classes()
          .that()
          .resideInAPackage(ROOT + ".appointment..")
          .and()
          .areAnnotatedWith("jakarta.persistence.Entity")
          .should()
          .resideInAPackage(ROOT + ".appointment.infrastructure..")
          .allowEmptyShould(true);

  // --- Transactions and database errors ---------------------------------------------------

  @ArchTest
  static final ArchRule no_transactions_in_controllers =
      noClasses()
          .that()
          .resideInAPackage("..api..")
          .should()
          .beAnnotatedWith(SPRING_TX)
          .orShould()
          .beAnnotatedWith(JAKARTA_TX)
          .allowEmptyShould(true);

  @ArchTest
  static final ArchRule no_transactional_methods_in_controllers =
      noMethods()
          .that()
          .areDeclaredInClassesThat()
          .resideInAPackage("..api..")
          .should()
          .beAnnotatedWith(SPRING_TX)
          .orShould()
          .beAnnotatedWith(JAKARTA_TX)
          .allowEmptyShould(true);

  @ArchTest
  static final ArchRule booking_transactions_only_in_application =
      noClasses()
          .that()
          .resideInAPackage(ROOT + ".appointment..")
          .and()
          .resideOutsideOfPackage(ROOT + ".appointment.application..")
          .should()
          .beAnnotatedWith(SPRING_TX)
          .orShould()
          .beAnnotatedWith(JAKARTA_TX)
          .allowEmptyShould(true);

  @ArchTest
  static final ArchRule booking_transactional_methods_only_in_application =
      noMethods()
          .that()
          .areDeclaredInClassesThat()
          .resideInAPackage(ROOT + ".appointment..")
          .and()
          .areDeclaredInClassesThat()
          .resideOutsideOfPackage(ROOT + ".appointment.application..")
          .should()
          .beAnnotatedWith(SPRING_TX)
          .orShould()
          .beAnnotatedWith(JAKARTA_TX)
          .allowEmptyShould(true);

  @ArchTest
  static final ArchRule only_infrastructure_reads_sql_errors =
      noClasses()
          .that()
          .resideOutsideOfPackage("..infrastructure..")
          .should()
          .dependOnClassesThat()
          .haveFullyQualifiedName("org.springframework.dao.DataIntegrityViolationException")
          .orShould()
          .dependOnClassesThat()
          .haveFullyQualifiedName("org.hibernate.exception.ConstraintViolationException")
          .orShould()
          .dependOnClassesThat()
          .haveFullyQualifiedName("java.sql.SQLException")
          .orShould()
          .dependOnClassesThat()
          .haveFullyQualifiedName("org.postgresql.util.PSQLException")
          .orShould()
          .dependOnClassesThat()
          .haveFullyQualifiedName("org.springframework.dao.PessimisticLockingFailureException")
          .orShould()
          .dependOnClassesThat()
          .haveFullyQualifiedName("org.springframework.dao.CannotAcquireLockException")
          .because("SQLState and constraint names are translated in one place")
          .allowEmptyShould(true);

  // --- Web --------------------------------------------------------------------------------

  @ArchTest
  static final ArchRule controllers_live_in_api =
      classes()
          .that()
          .areAnnotatedWith("org.springframework.web.bind.annotation.RestController")
          .should()
          .resideInAPackage("..api..")
          .allowEmptyShould(true);
}
