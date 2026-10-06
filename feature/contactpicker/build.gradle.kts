// :feature:contactpicker (S2/U3): 新建会话选人屏(chips + 常联系人/全联系人/搜索)。
// 骨架照 :feature:settings(messaging.android.library + compose + hilt 约定;依赖只朝
// :core:domain / :core:designsystem;Robolectric 测试栈同款)。无 NavKey —— 选人屏由
// ConversationActivity 承载(ADR-0004),不走 Nav3 返回栈。
plugins {
    id("messaging.android.library")
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.ksp)
    id("messaging.compose")
    id("messaging.hilt")
}

android {
    namespace = "dev.bipinnatus.messaging.feature.contactpicker"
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
