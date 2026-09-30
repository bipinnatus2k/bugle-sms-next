import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// The purest module of the build (phase-0b V2a): kotlin("jvm") only, ZERO
// Android, ZERO coroutines, ZERO third-party dependencies — kotlin-stdlib is
// the sole classpath entry. Deliberately does NOT use the build-logic android
// conventions. Java 17 language level matches the repo-wide
// JavaVersion.VERSION_17 policy (explicit style, same as build-logic/convention;
// a literal jvmToolchain(17) cannot resolve on this machine — only temurin-23
// is installed and no toolchain-download resolver is configured).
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

// Intentionally no dependencies block: domain depends on nothing.
