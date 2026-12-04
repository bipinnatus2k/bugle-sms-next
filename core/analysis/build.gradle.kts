// :core:analysis (u9): SMS 内容分析实现——规则包(垃圾关键词计分)+ 验证码提取
// (SmsCodeHelper Apache-2.0 移植)。Android library via the messaging.android.library
// convention(compileSdk / minSdk / Java 17 / lint 单源);DI via messaging.hilt
// (:core:data 的 DataModule 经图取得 SmsContentAnalyzer 契约,mms-protocol Y1 同款纪律)。
// 纯 Kotlin 逻辑,零 Compose / 零 Room —— ML 适配器(T6)落本模块时再评估资产依赖。
plugins {
    id("messaging.android.library")
    id("messaging.hilt")
    // 覆盖率度量与门禁(CI-only;见 build-logic/messaging.coverage)。
    id("messaging.coverage")
}

android {
    namespace = "dev.bipinnatus.messaging.core.analysis"
}

dependencies {
    // 分析契约(MessageAnalysis/SpamVerdict/SmsContentAnalyzer)在 :core:domain;
    // api 与 :core:data 对 domain 的用法一致(签名类型对消费方可见)。
    api(project(":core:domain"))
    // 超时门(withTimeout)+ impl 的 suspend 面。
    implementation(libs.kotlinx.coroutines)

    // 规则包表驱动单测(纯 JVM,零 Robolectric——无 Android API 面)。
    testImplementation(libs.junit4)
    testImplementation(libs.kotlinx.coroutines.test)
}
