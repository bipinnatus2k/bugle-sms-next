// :core:data (phase-2 X1): Room mapping of the legacy bugle_db schema.
// Android library via the messaging.android.library convention (compileSdk /
// minSdk / Java 17 / lint single-sourced there), Kotlin via kotlin-android,
// Room annotation processing via KSP.
// Y1: Hilt wired via the messaging.hilt convention — it only applies the Hilt +
// KSP Gradle plugins and adds the hilt-android / hilt-android-compiler pair, all
// of which are module-shape-agnostic (no application-only APIs), so the same
// convention serves libraries and :app alike (its own header says as much).
plugins {
    id("messaging.android.library")
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.ksp)
    id("messaging.hilt")
}

android {
    namespace = "dev.bipinnatus.messaging.core.data"

    // Match the Java 17 target declared by the convention; without this the
    // Kotlin plugin defaults to the running JDK (23) and breaks the JVM-target
    // consistency check (same explicit setting as :app, which hit this first).
    kotlinOptions {
        jvmTarget = JavaVersion.VERSION_17.toString()
    }

    // X3: Robolectric tests (DAO Flow queries + TelephonySmsGatewayImpl). Config
    // mirrors :app's testOptions (the only in-repo Robolectric precedent):
    // merged resources are not strictly needed here but keep the modules
    // symmetrical, and the JVM args keep Robolectric's temp dir / user.home /
    // android-all cache on D: (this machine's C: drive is full).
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

// Room schema export: the generated JSON under schemas/ is COMMITTED (ticket
// X1 decision) so schema evolution can be reviewed and future migrations can
// be tested against a frozen baseline.
ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    // Room entities map onto the W2 domain entities, and MessageState /
    // Protocol conversions are reused from core/domain (fromLegacyValue /
    // toLegacyValue), so domain is a first-class part of this module's API.
    api(project(":core:domain"))
    // S2/U3 选人:原始号码可能性判定(同 :app 的 legacy 用途,Maven 版 libphonenumber)。
    implementation(libs.libphonenumber)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.kotlinx.coroutines)
    ksp(libs.androidx.room.compiler)

    // ---- Y2: queue engine ----
    // WorkManager is only the poke trigger for the engine (ADR-0002 decision 2:
    // expedited one-shot tasks; SMS needs NO network constraint). androidx.core
    // backs NotificationChannel/NotificationCompat for QueueNotifierImpl and
    // ServiceCompat.startForeground for SendWindowService.
    implementation(libs.androidx.work.runtime)
    implementation(libs.androidx.core)

    // ---- Z2 (phase-4): MMS lanes on the engine ----
    // The engine's MMS send/download/receive channels consume the Z1 PDU facade
    // (PduFacade.composeSendReq / parseSendConf / parseRetrieveConf /
    // composeNotifyResp / persistToTelephony) directly. The dependency direction
    // stays a DAG (:core:data -> :core:mms-protocol -> :core:domain); the Hilt
    // singletons (facade / transport selector / config store) are shared with
    // MmsProtocolModule's bindings in the app-level graph.
    implementation(project(":core:mms-protocol"))

    // ---- X3: Robolectric test stack (versions single-sourced in the catalog) ----
    testImplementation(libs.junit4)
    testImplementation(libs.robolectric)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.turbine)
    // Y2: WorkManager test utilities (WorkManagerTestInitHelper). Catalog entry
    // appended by this ticket as pre-authorized (same 2.12.0 line as runtime).
    testImplementation(libs.androidx.work.testing)
}
