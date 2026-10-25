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
}

android {
    namespace = "dev.bipinnatus.messaging.core.chatui"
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
}
