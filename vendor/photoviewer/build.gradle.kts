plugins {
    id("com.android.library")
}

android {
    namespace = "com.android.ex.photo"
    compileSdk = 36

    defaultConfig {
        minSdk = 26
    }

    // Dual-source-set library, matching the legacy Android.mk for libphotoviewer:
    // base sources/res in src/main/, Activity integration layer in activity/.
    sourceSets {
        getByName("main") {
            java.srcDirs("src/main/java", "activity/src")
            res.srcDirs("src/main/res", "activity/res")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint {
        abortOnError = false
    }
}

dependencies {
    implementation("androidx.annotation:annotation:1.11.0")
    implementation("androidx.collection:collection:1.6.0")
    implementation("androidx.core:core:1.18.0")
    implementation("androidx.fragment:fragment:1.9.1")
    implementation("androidx.loader:loader:1.2.0")
    implementation("androidx.viewpager:viewpager:1.1.0")
}
