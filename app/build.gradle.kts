plugins {
    id("messaging.android.application")
    id("messaging.compose")
}

android {
    namespace = "dev.bipinnatus.messaging.arch"

    defaultConfig {
        applicationId = "dev.bipinnatus.messaging.arch"
        targetSdk = 37
        versionCode = 1
        versionName = "0.1"
    }

    buildFeatures {
        compose = true
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }
}

dependencies {
    implementation(project(":core:model"))
    implementation(project(":core:data"))
    implementation(libs.kotlinx.coroutines)

    testImplementation(libs.junit4)
    testImplementation(libs.robolectric)
    testImplementation(libs.kotlinx.coroutines.test)
}
