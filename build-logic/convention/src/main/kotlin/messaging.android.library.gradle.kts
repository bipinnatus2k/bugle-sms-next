import org.gradle.api.JavaVersion

// Base convention for every Android library module in the repo (vendor modules
// today; :core:* modules from V2a/V2b onward). This is the ONLY place where
// compileSdk / minSdk / Java 17 / lint policy may be declared (phase-0b V1:
// configuration duplication must be zero).
plugins {
    id("com.android.library")
}

android {
    compileSdk = 36

    defaultConfig {
        minSdk = 26
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint {
        // Legacy codebase: lint findings must not fail assembly (policy from Phase 0a).
        abortOnError = false
    }
}
