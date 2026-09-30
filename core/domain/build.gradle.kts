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
    // X3: ConversationRepository 的接口面返回 kotlinx.coroutines.flow.Flow。coroutines-core
    // 是纯 JVM 依赖(零 Android),不破坏本模块"零 Android"红线;W2 时代"连 coroutines 也
    // 不进 main classpath"的纯度主张到此为止(决策记录在 x3-report)。必须 api:接口签名
    // 里的 Flow 类型对消费方(:core:data 及后续 Phase 3)可见。
    api(libs.kotlinx.coroutines)
    // Test-only (W2): exhaustive pure-JUnit4 mapping tests.
    testImplementation(libs.junit4)
}
