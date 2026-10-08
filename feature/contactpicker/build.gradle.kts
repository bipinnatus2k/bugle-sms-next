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
    implementation(project(":core:components"))

    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.kotlinx.coroutines)
    // S10/T10.3: 联系人列表分页(compose 面)+ FastScroll 快滚条。
    implementation(libs.androidx.paging.compose)
    implementation(libs.fastscroller.core)
    implementation(libs.fastscroller.material3)
    // S10/T10.4: 收件人 chips 输入框(dokar3/chiptextfield 0.7.3 源码 vendor,见
    // :core:chiptextfield 模块注记——maven 构件的 Kotlin/material3 版本与本仓不兼容)。
    implementation(project(":core:chiptextfield"))

    testImplementation(libs.androidx.paging.testing)
    testImplementation(libs.junit4)
    testImplementation(libs.robolectric)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.turbine)
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.androidx.compose.ui.test.manifest)
}
