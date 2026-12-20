plugins {
    // Lets the Java 25 toolchain be downloaded when no local JDK 25 is found.
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

rootProject.name = "service-scheduler"
