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
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.ksp)
    alias(libs.plugins.kotlin.serialization) // Nav3 返回栈经 kotlinx.serialization 持久化 NavKey
    id("messaging.compose")
    id("messaging.hilt")
}

android {
    namespace = "dev.bipinnatus.messaging.feature.conversationlist"

    // Match the Java 17 target declared by the convention; without this the
    // Kotlin plugin defaults to the running JDK (23) and breaks the JVM-target
    // consistency check (same explicit setting as :app and :core:data).
    kotlinOptions {
        jvmTarget = JavaVersion.VERSION_17.toString()
    }

    // Robolectric Compose smoke tests. Config mirrors :app / :core:data (the
    // in-repo Robolectric precedent): merged resources + the JVM args that keep
    // Robolectric's temp dir / user.home / android-all cache on D: (this
    // machine's C: drive is full).
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all { test ->
                test.maxHeapSize = "2g"
                test.jvmArgs(
                    "-Djava.io.tmpdir=D:/Android/gradle-home/tmp",
                    "-Duser.home=D:/Android/gradle-home/test-user-home",
                    "-Drobolectric.dependency.dir=D:/Android/gradle-home/robolectric-deps",
                )
            }
        }
    }
}

dependencies {
    // Domain contract only (ConversationRepository / ConversationListItem /
    // ArchiveMode / LegacyConversationOperations). :core:data is bound in the
    // app-level Hilt graph; the feature never sees Room.
    implementation(project(":core:domain"))
    // S2.1 联系人头像组件(ContactAvatar)。
    implementation(project(":core:designsystem"))

    // Nav3 runtime (typed NavKey + entryProvider DSL for the module's entries
    // aggregation; :app owns NavDisplay/backStack, so no navigation3-ui here).
    implementation(libs.androidx.navigation3.runtime)

    // hiltViewModel() for @HiltViewModel creation inside Nav3 entry content.
    implementation(libs.androidx.hilt.navigation.compose)
    // collectAsStateWithLifecycle() for StateFlow collection in entries.
    implementation(libs.androidx.lifecycle.runtime.compose)
    // Archive/Unarchive/ErrorOutline glyphs (extended set; core ships only ~50).
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.kotlinx.coroutines)
    implementation(libs.kotlinx.serialization.core)

    // ---- Robolectric + Compose smoke-test stack (versions in the catalog) ----
    testImplementation(libs.junit4)
    testImplementation(libs.robolectric)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.turbine)
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.androidx.compose.ui.test.manifest)
}
