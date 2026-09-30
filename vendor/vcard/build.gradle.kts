// Vendored from AOSP frameworks/opt/vcard (via LineageOS cm-14.1, commit 7adc1b51).
// Package layout kept verbatim: com.android.vcard (+ .exception). Zero code changes.
plugins {
    id("com.android.library")
}

android {
    namespace = "com.android.vcard"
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

// Zero dependencies: only needs android.util.Log / android.text.TextUtils,
// both in android.jar.
