// Vendored from AOSP frameworks/opt/vcard (via LineageOS cm-14.1, commit 7adc1b51).
// Package layout kept verbatim: com.android.vcard (+ .exception). Zero code changes.
plugins {
    id("messaging.android.library")
}

android {
    namespace = "com.android.vcard"
}

// Zero dependencies: only needs android.util.Log / android.text.TextUtils,
// both in android.jar. compileSdk/minSdk/Java 17/lint come from the
// messaging.android.library convention plugin.
