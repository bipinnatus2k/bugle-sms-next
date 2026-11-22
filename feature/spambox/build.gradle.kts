// :feature:spambox (u9 T4):垃圾箱屏——被拦截消息的隔离区(按条消息,blocked 是
// 会话黑名单,语义分野见 :core:domain SpamboxRepository KDoc)。形态照抄 :feature:search
// (U1 骨架的后续追加):messaging.android.library + messaging.compose + messaging.hilt;
// 依赖保持 DAG(feature → :core:* only,NEVER → :app / 另一 feature)。
plugins {
    id("messaging.android.library")

    alias(libs.plugins.ksp)
    alias(libs.plugins.kotlin.serialization) // Nav3 返回栈经 kotlinx.serialization 持久化 NavKey
    id("messaging.compose")
    id("messaging.hilt")
}

android {
    namespace = "dev.bipinnatus.messaging.feature.spambox"
}

dependencies {
    // Domain contract only(SpamboxRepository / SpamMessage)。:core:data 的 DataModule
    // 绑定接口进应用级 Hilt 图;feature 不见 Room。
    implementation(project(":core:domain"))
    implementation(project(":core:designsystem"))

    // Nav3 runtime (typed NavKey + entryProvider DSL;:app 持有 NavDisplay/backStack)。
    implementation(libs.androidx.navigation3.runtime)
    // hiltViewModel() for @HiltViewModel creation inside Nav3 entry content.
    implementation(libs.androidx.hilt.navigation.compose)
    // collectAsStateWithLifecycle() for StateFlow collection in entries.
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.kotlinx.coroutines)
    implementation(libs.kotlinx.serialization.core)
    // 顶栏返回图标(AutoMirrored.ArrowBack)。
    implementation(libs.androidx.compose.material.icons.core)

    // @Preview 渲染器(同 conversationlist/search:debug 专用)。
    debugImplementation(libs.androidx.compose.ui.tooling)
    implementation(libs.androidx.compose.ui.tooling.preview)

    // ---- Robolectric + Compose smoke-test stack (versions in the catalog) ----
    testImplementation(libs.junit4)
    testImplementation(libs.robolectric)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.androidx.compose.ui.test.manifest)
}
