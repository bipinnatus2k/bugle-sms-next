import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Pure-Kotlin JVM module (phase-0b V2a): shared primitives with ZERO Android
// dependencies. Deliberately does NOT use the build-logic android conventions —
// this module must stay buildable with nothing but a JDK and kotlin("jvm").
// Java 17 language level matches the repo-wide JavaVersion.VERSION_17 policy
// (same explicit style as build-logic/convention, which is the in-repo precedent
// for JVM modules; a literal jvmToolchain(17) cannot resolve here because the
// environment only ships temurin-23 and no toolchain-download resolver).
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
    // AppDispatchers' public surface only exposes kotlin.coroutines.CoroutineContext
    // (stdlib), so coroutines-core stays an implementation detail of this module.
    implementation(libs.kotlinx.coroutines)
}
