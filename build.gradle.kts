// Stack: Java 25 (LTS) + Spring Boot 4. Versions are pinned to the latest stable releases
// on Maven Central / the Gradle Plugin Portal at bootstrap time (2026-12-20). Versions not
// written here (Flyway, PostgreSQL driver, Testcontainers, JUnit) come from the Boot BOM.
import net.ltgt.gradle.errorprone.CheckSeverity
import net.ltgt.gradle.errorprone.errorprone

plugins {
    java
    jacoco
    pmd
    id("org.springframework.boot") version "4.2.1"
    id("io.spring.dependency-management") version "1.1.7"
    id("com.diffplug.spotless") version "8.12.0"
    id("net.ltgt.errorprone") version "5.2.0"
}

group = "com.example"
version = "0.1.0"

java {
    toolchain { languageVersion = JavaLanguageVersion.of(25) }
}

repositories { mavenCentral() }

dependencies {
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-validation")
    implementation("org.springframework.boot:spring-boot-starter-data-jpa")
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    // Boot 4: tracing auto-config is its own module; the bridge alone configures nothing.
    implementation("org.springframework.boot:spring-boot-micrometer-tracing-opentelemetry")
    implementation("io.micrometer:micrometer-tracing-bridge-otel")
    runtimeOnly("io.opentelemetry:opentelemetry-exporter-otlp")     // used only when an OTLP endpoint is set
    runtimeOnly("io.micrometer:micrometer-registry-prometheus")   // /actuator/prometheus
    implementation("org.springdoc:springdoc-openapi-starter-webmvc-ui:3.3.0")
    implementation("org.springframework.boot:spring-boot-starter-flyway") // Boot 4: Flyway auto-config is its own module
    implementation("org.flywaydb:flyway-database-postgresql")
    implementation("org.jspecify:jspecify:1.0.1") // @Nullable for the NullAway-checked domain
    runtimeOnly("org.postgresql:postgresql")      // code reads SQLState via java.sql / Hibernate, not the driver

    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("org.springframework.boot:spring-boot-testcontainers")
    testImplementation("org.testcontainers:testcontainers-junit-jupiter") // Testcontainers 2 names
    testImplementation("org.testcontainers:testcontainers-postgresql")
    testImplementation("com.tngtech.archunit:archunit-junit5:1.5.1")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")

    // Must be releases that run on JDK 25.
    errorprone("com.google.errorprone:error_prone_core:2.54.0")
    errorprone("com.uber.nullaway:nullaway:0.14.4")
}

// Formatting: one style, applied by `spotlessApply`, verified by `check`.
spotless {
    java {
        googleJavaFormat()
        removeUnusedImports()
        trimTrailingWhitespace()
        endWithNewline()
    }
}

// Clean-code rules for production code; what they cover is described in the rule set.
// Any violation fails `check`; test code is left to the compiler checks and the reviewers.
pmd {
    toolVersion = "7.30.0"
    ruleSetFiles = files("config/pmd/ruleset.xml")
    ruleSets = listOf()
    isConsoleOutput = true
    isIgnoreFailures = false
}

tasks.named("pmdTest") { enabled = false }

tasks.withType<JavaCompile>().configureEach {
    // -processing: Spring's annotation processors warn about unclaimed annotations, which is noise.
    // -serial: exceptions and records are never Java-serialized in this service.
    // -Werror: warnings fail the build in production and test code alike; a warning that is
    // wrong for this project is switched off here with a reason, never ignored.
    options.compilerArgs.addAll(listOf("-parameters", "-Xlint:all,-processing,-serial", "-Werror"))
    options.errorprone {
        disableWarningsInGeneratedCode = true
        // Null checking only where the booking rules live; elsewhere it costs more than it finds.
        check("NullAway", CheckSeverity.ERROR)
        option("NullAway:AnnotatedPackages", "com.example.scheduler.appointment.domain")
    }
}

tasks.named<JavaCompile>("compileTestJava") {
    options.errorprone { check("NullAway", CheckSeverity.OFF) }
}

tasks.test {
    useJUnitPlatform()
    // `-Dopenapi.write=true` lets OpenApiContractIT rewrite docs/openapi.yaml after an intended API change.
    systemProperty("openapi.write", System.getProperty("openapi.write") ?: "false")
    // The JDBC driver sends the JVM zone to PostgreSQL, which rejects some host zone names
    // (e.g. Asia/Saigon on postgres:16). The service works in UTC anyway (spec BR-10).
    systemProperty("user.timezone", "UTC")
    finalizedBy(tasks.jacocoTestReport)
}

tasks.bootRun {
    systemProperty("user.timezone", "UTC") // same reason as in `test`
}

// Coverage is reported, not enforced: a threshold rewards low-value tests.
tasks.jacocoTestReport {
    reports { html.required = true; xml.required = true }
}
