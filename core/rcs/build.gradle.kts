plugins {
    id("messaging.android.library")

    alias(libs.plugins.ksp)
    id("messaging.hilt")
}

android {
    namespace = "dev.bipinnatus.messaging.core.rcs"
}

dependencies {
    // Consumers see the interface through :core:domain; the contract module stays an
    // implementation detail of this module (features must not link :core:rcs at all).
    api(project(":core:domain"))
    implementation(project(":core:rcs-contract"))

    implementation(libs.androidx.annotation)
    implementation(libs.kotlinx.coroutines)

    testImplementation(libs.junit4)
    testImplementation(libs.robolectric)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.turbine)
}
