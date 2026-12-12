// :feature:search (U7): message search screen — compound search (keyword × SIM card)
// over the app-owned Room store (SearchRepository bound in :core:data DataModule).
// Shape copied from :feature:conversationlist (the U1 skeleton every later :feature:*
// module follows):
//   * messaging.android.library  — compileSdk/minSdk/Java 17/lint (single-sourced)
//   * messaging.compose          — Kotlin + Compose compiler + BOM baseline deps
//   * messaging.hilt             — Hilt + KSP + hilt-android pair (@HiltViewModel)
// Dependencies stay a DAG: feature -> :core:* only (domain / designsystem / chatui),
// NEVER -> :app and never -> another :feature:* module.
plugins {
    id("messaging.android.library")

    alias(libs.plugins.ksp)
    alias(libs.plugins.kotlin.serialization) // Nav3 返回栈经 kotlinx.serialization 持久化 NavKey
    id("messaging.compose")
    id("messaging.hilt")
}

android {
    namespace = "dev.bipinnatus.messaging.feature.search"
}

dependencies {
    // Domain contract only (SearchRepository / MessageSearchQuery / MessageSearchResult /
    // SelfSubscription / ConversationRepository). :core:data binds the interface in the
    // app-level Hilt graph; the feature never sees Room.
    implementation(project(":core:domain"))
    implementation(project(":core:designsystem"))
    // 列表行/头像原语(U7 结果行 = ChatListRow + ChatAvatar,同会话列表行消费面)。
    implementation(project(":core:chatui"))

    // 结果行分页(collectAsLazyPagingItems / itemKey)。
    implementation(libs.androidx.paging.compose)
    // Nav3 runtime (typed NavKey + entryProvider DSL;:app 持有 NavDisplay/backStack)。
    implementation(libs.androidx.navigation3.runtime)
    // hiltViewModel() for @HiltViewModel creation inside Nav3 entry content.
    implementation(libs.androidx.hilt.navigation.compose)
    // collectAsStateWithLifecycle() for StateFlow collection in entries.
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.kotlinx.coroutines)
    implementation(libs.kotlinx.serialization.core)
    // 顶部图标三枚(Search / Close / AutoMirrored.ArrowBack)在 core 桶(material3 不带 icons;
    // conversationlist 加 extended 是 Archive 等扩展集成员,本模块无需)。
    implementation(libs.androidx.compose.material.icons.core)
    // 方向 B 独立顶栏的屏级 BackHandler(替代 SearchBar PredictiveBackHandler 回归面)。
    implementation(libs.androidx.activity.compose)

    // @Preview 渲染器(同 conversationlist:debug 专用;注解 artifact 走 implementation)。
    debugImplementation(libs.androidx.compose.ui.tooling)
    implementation(libs.androidx.compose.ui.tooling.preview)

    // ---- Robolectric + Compose smoke-test stack (versions in the catalog) ----
    testImplementation(libs.junit4)
    testImplementation(libs.robolectric)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.androidx.compose.ui.test.manifest)
}
