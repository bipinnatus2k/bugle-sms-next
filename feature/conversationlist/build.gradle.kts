// :feature:conversationlist (phase-5 U1): the FIRST :feature:* module — the module
// skeleton every later UI ticket (U2-U6) copies. Shape:
//   * messaging.android.library  — compileSdk/minSdk/Java 17/lint (single-sourced)
//   * messaging.compose          — Kotlin + Compose compiler + BOM baseline deps
//   * messaging.hilt             — Hilt + KSP + hilt-android pair (@HiltViewModel)
// Dependencies stay a DAG: feature -> :core:domain (+ :core:designsystem if theming
// is needed); NEVER -> :app (the dependency direction is app -> feature). The
// repository interface comes from :core:domain; its Hilt binding is assembled in
// :core:data (DataModule) so the feature only programs against the domain contract.
plugins {
    id("messaging.android.library")

    alias(libs.plugins.ksp)
    alias(libs.plugins.kotlin.serialization) // Nav3 返回栈经 kotlinx.serialization 持久化 NavKey
    id("messaging.compose")
    id("messaging.hilt")
    // Roborazzi 截图测试(ticket screenshot-testing):只加 record/verify/compare
    // 任务,verify 不进 check(用户裁定 2026-11-19)。
    alias(libs.plugins.roborazzi)
}

android {
    namespace = "dev.bipinnatus.messaging.feature.conversationlist"
    // 官方 Compose Preview Screenshot Testing(test-suites 路径),与 :core:chatui
    // 同款(suite 名/引擎版本/依赖三要素一致);AGP 9.4.1 原生识别(chatui 实证)。
    testOptions {
        screenshotTests.create("screenshotTest") {
            engineVersion = libs.versions.screenshotEngine.get()
            targetVariants.add("debug")
            dependencies {
                implementation(libs.androidx.compose.ui.tooling)
                implementation("com.android.tools.screenshot:screenshot-validation-api:${libs.versions.screenshotEngine.get()}")
            }
        }
    }
}

// CI 的单元测试 job 传 -PciSkipScreenshotTracks:golden 在 Windows 录制,
// Linux runner 不验证 Roborazzi 轨(跨 OS 漂移 + 用户裁定的 "verify 不进 check")。
tasks.withType<Test>().configureEach {
    if (providers.gradleProperty("ciSkipScreenshotTracks").isPresent) {
        filter {
            excludeTestsMatching("*RoborazziTest")
        }
    }
}

dependencies {
    // Domain contract only (ConversationRepository / ConversationListItem /
    // ArchiveMode / LegacyConversationOperations). :core:data is bound in the
    // app-level Hilt graph; the feature never sees Room.
    implementation(project(":core:domain"))
    implementation(project(":core:designsystem"))
    // Chat UI 原语(规格 ② 头像 ChatAvatar、⑦ 行 ChatListRow + 侧滑 ChatSwipeToReveal)。
    implementation(project(":core:chatui"))

    // Nav3 runtime (typed NavKey + entryProvider DSL for the module's entries
    // aggregation; :app owns NavDisplay/backStack, so no navigation3-ui here).
    // S10/T10.1: 列表行分页(collectAsLazyPagingItems / itemKey)。
    implementation(libs.androidx.paging.compose)

    // Nav3 runtime (typed NavKey + entryProvider DSL for the module's entries
    // aggregation; :app owns NavDisplay/backStack, so no navigation3-ui here).
    implementation(libs.androidx.navigation3.runtime)

    // hiltViewModel() for @HiltViewModel creation inside Nav3 entry content.
    implementation(libs.androidx.hilt.navigation.compose)
    // collectAsStateWithLifecycle() for StateFlow collection in entries.
    implementation(libs.androidx.lifecycle.runtime.compose)
    // Archive/Unarchive/ErrorOutline glyphs (extended set; core ships only ~50).
    implementation(libs.kotlinx.coroutines)
    // S10/T10.5: 选择工具条的 PersonAdd/Block 图标(extended 集)。
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.kotlinx.serialization.core)

    // @Preview 渲染器(传递 ui-tooling-preview 的注解/artifact;debug 专用,
    // release 构建编不进去)——本模块预览宿主见 ConversationListScreen.kt 文件尾。
    debugImplementation(libs.androidx.compose.ui.tooling)
    // @Preview 注解本身出现在 main 源集文件尾,所有变体都要能解析
    // androidx.compose.ui.tooling.preview.Preview;ui-tooling 只存在于 debug 变体,
    // 故注解 artifact 必须走 implementation(release 否则 Unresolved reference)。
    implementation(libs.androidx.compose.ui.tooling.preview)

    // ---- Robolectric + Compose smoke-test stack (versions in the catalog) ----
    testImplementation(libs.junit4)
    testImplementation(libs.robolectric)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.turbine)
    // S10/T10.1: asSnapshot(分页内容断言)。
    testImplementation(libs.androidx.paging.testing)
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.androidx.compose.ui.test.manifest)

    // Roborazzi 截图测试(ticket screenshot-testing):captureRoboImage 扩展在
    // roborazzi-compose;引擎与 :core:chatui 同(Robolectric NATIVE graphics)。
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
}
