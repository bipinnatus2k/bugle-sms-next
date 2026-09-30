plugins {
    id("messaging.android.library")
}

android {
    namespace = "com.android.ex.chips"
}

dependencies {
    implementation(libs.androidx.annotation)
    implementation(libs.androidx.collection)
    implementation(libs.androidx.core)
}
