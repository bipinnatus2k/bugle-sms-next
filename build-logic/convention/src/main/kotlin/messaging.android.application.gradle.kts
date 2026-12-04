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
    // Bumped 36 -> 37.2 alongside the AGP 9.4.1 / Kotlin 2.4.20 toolchain
    // upgrade; see messaging.android.library for the full rationale.
    compileSdk = 37
    compileSdkMinor = 0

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
            all { test ->
                test.maxHeapSize = "2g"
                // Windows-only: see messaging.android.library for the CI rationale.
                if (System.getProperty("os.name").lowercase().contains("win")) {
                    test.jvmArgs(
                        "-Djava.io.tmpdir=D:/Android/gradle-home/tmp",
                        "-Duser.home=D:/Android/gradle-home/test-user-home",
                        "-Drobolectric.dependency.dir=D:/Android/gradle-home/robolectric-deps",
                    )
                }
            }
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
