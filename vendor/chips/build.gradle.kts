plugins {
    id("com.android.library")
}

android {
    namespace = "com.android.ex.chips"
    compileSdk = 36

    defaultConfig {
        minSdk = 26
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
}
