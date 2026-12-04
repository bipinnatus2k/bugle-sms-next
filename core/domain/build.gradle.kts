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
    // 静态分析(detekt + ktlint wrapper + Compose 规则):非 Android 模块按 id 应用薄壳。
    id("messaging.detekt")
    // 覆盖率度量与门禁(CI-only;纯 JVM 路径,见 build-logic/messaging.coverage)。
    id("messaging.coverage")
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
    // S10/T10.1: 列表读面新增 paged 方法,接口签名出现 androidx.paging.PagingData。
    // paging-common 是纯 JVM 构件(与上方 coroutines-core 同一性质的放宽:签名所需、
    // 零 Android framework 面);必须 api,消费方(:core:data/feature)才能见到该类型。
    // 分页的 Android 面(PagingConfig/Room PagingSource/compose)归 :core:data 与
    // feature 模块,domain 只持有不可变的懒流描述。
    api(libs.androidx.paging.common)
    // Test-only (W2): exhaustive pure-JUnit4 mapping tests.
    testImplementation(libs.junit4)
}
