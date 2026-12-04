import dev.bipinnatus.messaging.buildlogic.setupDevDetekt
import org.gradle.api.JavaVersion
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.tasks.KotlinJvmCompile

// Base convention for every Android library module in the repo (vendor modules
// today; :core:* modules from V2a/V2b onward). This is the ONLY place where
// compileSdk / minSdk / Java 17 / lint policy / Kotlin's JVM target / Robolectric
// testOptions may be declared (phase-0b V1: configuration duplication must be
// zero; 2026-10-06 review T2.4 folded the per-module kotlinOptions/testOptions
// copies back in here).
plugins {
    id("com.android.library")
}

android {
    // Bumped 36 -> 37.2 alongside the AGP 9.4.1 / Kotlin 2.4.20 toolchain
    // upgrade: the Compose BOM 2026.10.00 / core 1.19.0 / coil 3.6.3 /
    // navigation3 1.2.0 AARs all declare a minCompileSdk of 37 (Compose UI
    // 1.13.0-beta01 needs 37.1), so android-37.2 is required to even resolve
    // the dependency graph.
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

    // Robolectric unit-test defaults (X3 precedent, single-sourced by T2.4):
    // merged resources for R.* resolution, heap headroom while instrumenting
    // android-all, and (Windows only) JVM args keeping Robolectric's temp dir /
    // user.home / android-all cache off the (historically full) C: drive.
    // The Windows paths MUST NOT leak into Linux CI: a non-existent
    // robolectric.dependency.dir makes the run fail before the first assertion.
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all { test ->
                test.maxHeapSize = "2g"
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

// Pin the Kotlin JVM target to the repo-wide Java 17 policy. Without this,
// kotlin-android on Gradle's JDK 23 defaults jvmTarget=23 and fails the
// JVM-target consistency check against compile<Variant>JavaWithJavac (17).
// Lazily matches every Kotlin compile task the module gets — Compose modules
// (messaging.compose) and plain kotlin-android modules alike; :app's mirror of
// this lives in messaging.android.application.
tasks.withType<KotlinJvmCompile>().configureEach {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

// Static analysis (detekt + ktlint wrapper + Compose rules): single implementation
// source in DevDetektSetup; config/baseline under config/detekt/. Vendored modules
// opt out in their own build file (see :core:chiptextfield).
setupDevDetekt()
