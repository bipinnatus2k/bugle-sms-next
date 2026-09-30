// :core:data (phase-2 X1): Room mapping of the legacy bugle_db schema.
// Android library via the messaging.android.library convention (compileSdk /
// minSdk / Java 17 / lint single-sourced there), Kotlin via kotlin-android,
// Room annotation processing via KSP.
plugins {
    id("messaging.android.library")
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.ksp)
}

android {
    namespace = "dev.bipinnatus.messaging.core.data"

    // Match the Java 17 target declared by the convention; without this the
    // Kotlin plugin defaults to the running JDK (23) and breaks the JVM-target
    // consistency check (same explicit setting as :app, which hit this first).
    kotlinOptions {
        jvmTarget = JavaVersion.VERSION_17.toString()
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

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    implementation(libs.kotlinx.coroutines)
    ksp(libs.androidx.room.compiler)

    testImplementation(libs.junit4)
    testImplementation(libs.kotlinx.coroutines.test)
}
