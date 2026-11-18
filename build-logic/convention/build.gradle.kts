import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Convention plugin module: precompiled script plugins (*.gradle.kts) live in
// src/main/kotlin. The Gradle plugin artifacts below form the classpath those
// scripts may apply; their versions come from the shared repo catalog so the
// catalog remains the single source of truth.
plugins {
    `kotlin-dsl`
}

group = "dev.bipinnatus.messaging.buildlogic"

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
    implementation(libs.android.gradlePlugin)
    implementation(libs.kotlin.gradlePlugin)
    implementation(libs.compose.compiler.gradlePlugin)
    implementation(libs.ksp.gradlePlugin)
    implementation(libs.hilt.gradlePlugin)
    // dev.detekt gradle plugin:messaging.detekt 薄壳约定与 DevDetektSetup helper 的类路径。
    implementation(libs.detekt.gradlePlugin)
}
