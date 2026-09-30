plugins {
    id("messaging.android.library")
}

android {
    namespace = "com.android.ex.photo"

    // Dual-source-set library, matching the legacy Android.mk for libphotoviewer:
    // base sources/res in src/main/, Activity integration layer in activity/.
    sourceSets {
        getByName("main") {
            java.srcDirs("src/main/java", "activity/src")
            res.srcDirs("src/main/res", "activity/res")
        }
    }
}

dependencies {
    implementation(libs.androidx.annotation)
    implementation(libs.androidx.collection)
    implementation(libs.androidx.core)
    implementation(libs.androidx.fragment)
    implementation(libs.androidx.loader)
    implementation(libs.androidx.viewpager)
}
