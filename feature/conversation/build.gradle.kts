// :feature:conversation (phase-5 U2): 会话页(消息流 + 发送栏)。骨架照 U1 的
// :feature:conversationlist(messaging.android.library + compose + hilt 三约定;
// 依赖只朝 :core:domain / :core:designsystem;Robolectric 测试栈同款)。
plugins {
    id("messaging.android.library")

    alias(libs.plugins.ksp)
    alias(libs.plugins.kotlin.serialization)
    id("messaging.compose")
    id("messaging.hilt")
}

android {
    namespace = "dev.bipinnatus.messaging.feature.conversation"
}

dependencies {
    implementation(project(":core:domain"))
    implementation(project(":core:designsystem"))
    // Chat UI 原语(规格 ② 头像 ChatAvatar)。
    implementation(project(":core:chatui"))
    // U4:附件选择器面板经 mediaPickerPanel 缝由 :app 注入(hygiene T2.2:feature 间
    // 零依赖;面板与 MediaPickerItem 类型不再进本模块编译面,映射活在 :app 聚合层)。

    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.kotlinx.coroutines)
    // conversation 页移植:上游模型/委托使用不可变集合 + @Serializable 值类。
    implementation(libs.kotlinx.collections.immutable)
    implementation(libs.kotlinx.serialization.core)
    // 上游组件大量使用 @PreviewLightDark(Preview 注解在 tooling-preview 里)。
    implementation(libs.androidx.compose.ui.tooling.preview)
    // 组合内 hiltViewModel(assisted factory creationCallback):移植页 public 入口用。
    implementation(libs.androidx.hilt.navigation.compose)
    // S3a:气泡内图片附件缩略图。
    implementation(libs.coil3)
    implementation(libs.coil3.compose)
    // S10/T10.2: 消息流分页(compose 面)+ LazyColumn 快滚条。
    implementation(libs.androidx.paging.compose)
    implementation(libs.fastscroller.core)
    implementation(libs.fastscroller.material3)

    testImplementation(libs.junit4)
    testImplementation(libs.robolectric)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.turbine)
    testImplementation(libs.androidx.paging.testing)
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.androidx.compose.ui.test.manifest)
}
