plugins {
    id("messaging.android.library")
    alias(libs.plugins.kotlin.parcelize)
}

android {
    namespace = "dev.bipinnatus.messaging.core.rcs.contract"

    buildFeatures {
        aidl = true
    }
}

dependencies {
    api(libs.androidx.annotation)

    testImplementation(libs.junit4)
    testImplementation(libs.robolectric)
}
