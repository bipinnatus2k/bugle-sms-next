// :core:chatui — clean-room chat UI primitives (spec 01 skeleton).
//
// Android configuration (compileSdk 37 / minSdk 26 / Java 17 / lint / Robolectric)
// comes ONLY from the messaging.android.library convention; Compose baseline
// (BOM platform + ui / foundation / material3 / activity-compose) comes ONLY from
// messaging.compose. Do not repeat either here — see phase-0b V1 / T2.4.
//
// Dependency policy: add a project/external dependency only when its first real
// consumer lands in this module (spec 02 avatar, spec 03 bubble, spec 05 composer,
// spec 07 list row + swipe). No :feature:* dependency — feature modules are the
// consumers here.
plugins {
    id("messaging.android.library")
    id("messaging.compose")
    // 截图测试(ticket screenshot-testing):只加 record/verify/compare 任务,
    // verify 不进 check(用户裁定 2026-11-19)。
    alias(libs.plugins.roborazzi)
    // Paparazzi 探针(T0.4):layoutlib 渲染,仅声明支持 AGP 9.0.0;9.4.1 探针
    // 失败即撤(用户裁定"探针裁决")。
    alias(libs.plugins.paparazzi)
}

android {
    namespace = "dev.bipinnatus.messaging.core.chatui"
    // 官方 Compose Preview Screenshot Testing(test-suites 路径)探针(T0.3):
    // 文档要求 AGP 9.5.0-alpha03+ / engine 0.0.1-alpha16;实测 AGP 9.4.1 即识别
    // (updateScreenshotTestDefaultDebugTestSuite / testScreenshotTestDefaultDebugTestSuite)。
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
// Linux runner 不验证 Paparazzi/Roborazzi 轨(跨 OS 漂移 + 用户裁定的
// "verify 不进 check" —— 见 docs/tickets/quality-gates.md)。
tasks.withType<Test>().configureEach {
    if (providers.gradleProperty("ciSkipScreenshotTracks").isPresent) {
        filter {
            excludeTestsMatching("*PaparazziTest")
            excludeTestsMatching("*RoborazziTest")
        }
    }
}

dependencies {
    // Design tokens + theme (spec 01): every dp in this module resolves through
    // :core:designsystem's Messaging* token objects.
    api(project(":core:designsystem"))

    // Spec 02 — ChatAvatar's photo branch. `coil-compose` transitively supplies
    // `io.coil-kt.coil3:coil`, so a separate `libs.coil3` line would be dead weight.
    implementation(libs.coil3.compose)
    // Spec 02 — production glyphs (`Icons.Default.AccountCircle` and friends) stay in
    // the core set. The extended set backs test-source probes that need richer glyphs.
    implementation(libs.androidx.compose.material.icons.core)
    implementation(libs.androidx.compose.material.icons.extended)

    // 规格 ⑤ 的 @Preview(同 :feature:conversationlist 的先例):渲染器只在 debug 变体,
    // 注解本身出现在 main 源集的 ChatComposerPreviews.kt,所以注解 artifact 必须走
    // implementation(release 否则 Unresolved reference)。
    debugImplementation(libs.androidx.compose.ui.tooling)
    implementation(libs.androidx.compose.ui.tooling.preview)

    testImplementation(libs.junit4)

    // Robolectric + Compose measurement tests (spec 02 §9). junit4 already present.
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.androidx.compose.ui.test.manifest)

    // Roborazzi 截图测试(ticket screenshot-testing):与既有像素断言同引擎
    // (Robolectric NATIVE graphics);captureRoboImage 扩展在 roborazzi-compose。
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
}
