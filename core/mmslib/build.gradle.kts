plugins {
    id("messaging.android.library")
}

android {
    namespace = "android.support.v7.mms"

    defaultConfig {
        minSdk = 21
    }
}

dependencies {

    implementation(libs.androidx.collection)

    testImplementation(libs.junit4)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
}