plugins {
    // Provider APK: Rust protocol stack + provisioning live here; the main app never
    // links any RCS native library or privileged telephony permission.
    id("messaging.android.application")
}

android {
    namespace = "dev.bipinnatus.messaging.rcs.provider"

    defaultConfig {
        applicationId = "dev.bipinnatus.messaging.rcs.provider"
        targetSdk = 37
        versionCode = 1
        versionName = "1.0.0"
    }

    buildTypes {
        release {
            // Ticket 15 flips R8 on and verifies the contract keep rules against the
            // minified APK; until then the release variant stays unminified on purpose.
            isMinifyEnabled = false
        }
    }
}

dependencies {
    implementation(project(":core:rcs-contract"))

    testImplementation(project(":core:domain"))
    testImplementation(project(":core:rcs"))
    testImplementation(libs.junit4)
    testImplementation(libs.robolectric)
    testImplementation(libs.kotlinx.coroutines.test)
}
