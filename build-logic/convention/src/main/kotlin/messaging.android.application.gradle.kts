import dev.bipinnatus.messaging.buildlogic.configureRobolectricUnitTestDefaults
import dev.bipinnatus.messaging.buildlogic.setupDevDetekt
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.tasks.KotlinJvmCompile

// Application-module counterpart of messaging.android.library (single consumer:
// :app). Same single-sourcing rules as the library convention — compileSdk /
// minSdk baseline / Java 17 / lint policy / Kotlin JVM target / Robolectric
// testOptions are declared here and nowhere else. Introduced by the 2026-10-06
// hygiene ticket (T2.4), closing the phase-0b "later ticket" note in :app.
plugins {
    id("com.android.application")
}

android {
    // 2026-12-11 user ruling: compileSdk 37.1 — see messaging.android.library
    // for the toolchain rationale (AGP 9.5.3 / Kotlin 2.5.0 / BOM 2026.12.00).
    compileSdk = 37
    compileSdkMinor = 1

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

    // Robolectric characterization tests (W1a) — same defaults as the library
    // convention; see there for rationale.
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all { test -> configureRobolectricUnitTestDefaults(test) }
        }
    }
}

// Kotlin JVM target pin — mirror of messaging.android.library (see there).
tasks.withType<KotlinJvmCompile>().configureEach {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

// Static analysis — mirror of messaging.android.library (see there for details).
setupDevDetekt()
