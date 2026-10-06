// :feature:settings (S1/U5): 设置三屏(hub / 通用 / 每卡)。骨架照 :feature:conversation
// (messaging.android.library + compose + hilt 约定;依赖只朝 :core:domain /
// :core:designsystem;Robolectric 测试栈同款)。无 NavKey —— 设置页按 ADR-0004 保持
// Activity 入口(UIIntents),不走 Nav3 返回栈,故无需 serialization 插件。
plugins {
    id("messaging.android.library")
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.ksp)
    id("messaging.compose")
    id("messaging.hilt")
}

android {
    namespace = "dev.bipinnatus.messaging.feature.settings"
}

dependencies {
    implementation(project(":core:domain"))
    implementation(project(":core:designsystem"))

    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.kotlinx.coroutines)

    testImplementation(libs.junit4)
    testImplementation(libs.robolectric)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.turbine)
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.androidx.compose.ui.test.manifest)
}
