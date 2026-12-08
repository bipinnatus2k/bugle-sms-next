plugins {
    id("messaging.android.library")
    alias(libs.plugins.kotlin.parcelize)
}

android {
    namespace = "dev.bipinnatus.messaging.core.rcs.contract"

    buildFeatures {
        aidl = true
    }

    defaultConfig {
        // The layout handshake reflects TRANSACTION_* fields; both APKs need the keep
        // rules whenever a consuming app runs R8 (verified by RcsContractBoundaryTest).
        consumerProguardFiles("proguard-rules.pro")
    }
}

dependencies {
    api(libs.androidx.annotation)

    testImplementation(libs.junit4)
    testImplementation(libs.robolectric)
}
