import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// The purest module of the build (phase-0b V2a): kotlin("jvm") only, ZERO
// Android, ZERO coroutines — kotlin-stdlib is the sole main-classpath entry.
// Deliberately does NOT use the build-logic android conventions. Java 17
// language level matches the repo-wide JavaVersion.VERSION_17 policy (explicit
// style, same as build-logic/convention; a literal jvmToolchain(17) cannot
// resolve on this machine — only temurin-23 is installed and no
// toolchain-download resolver is configured).
plugins {
    alias(libs.plugins.kotlin.jvm)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_17
    }
}

dependencies {
    // Test-only (W2): exhaustive pure-JUnit4 mapping tests. Main source set
    // still depends on nothing (phase 1 ticket W2).
    testImplementation(libs.junit4)
}
