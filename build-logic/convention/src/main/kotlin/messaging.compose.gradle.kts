import com.android.build.api.dsl.CommonExtension
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.kotlin.dsl.getByType
import org.gradle.kotlin.dsl.withType
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.tasks.KotlinJvmCompile

// Compose convention: Kotlin (Android) + Jetpack Compose compiler plugin +
// buildFeatures.compose + BOM-managed baseline dependencies. First consumer is
// :core:designsystem (ticket V2b); pair it with the messaging.android.library
// convention, which supplies the android plugin this one builds upon.
plugins {
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Precompiled scripts do not get the `android {}` accessor for a plugin they
// do not apply themselves; configure the extension supplied by the consuming
// module's android plugin (application or library) instead.
// NOTE (V2b, first consumer): `configure<CommonExtension<*, *, *, *, *, *>>{}`
// fails on Gradle 8.13 — its TypeOf lookup cannot match the registered
// LibraryExtension against the wildcard-parameterized type ("Extension of type
// 'CommonExtension<?, ...>' does not exist" even when it is present). Look the
// extension up by NAME and cast instead; that is order- and type-safe for both
// the application and library android plugins.
val androidExtension = extensions.findByName("android")
    ?: error(
        "messaging.compose requires an Android plugin (com.android.application or " +
            "com.android.library — e.g. the messaging.android.library convention) to be " +
            "applied before it."
    )

(androidExtension as CommonExtension<*, *, *, *, *, *>).buildFeatures {
    compose = true
}

// Pin the Kotlin JVM target to the repo-wide Java 17 policy (single-sourced for
// Java in the messaging.android.library convention; :app repeats it). Without
// this, kotlin-android on Gradle's JDK 23 defaults jvmTarget=23 and fails the
// JVM-target consistency check against compileDebugJavaWithJavac (17).
// V2b: this convention is the only place applying Kotlin, so it is the single
// declaration point for Kotlin's JVM target.
tasks.withType<KotlinJvmCompile>().configureEach {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

// Version catalog type-safe accessors are unavailable inside precompiled
// script plugins, so resolve the shared `libs` catalog programmatically.
val libs = extensions.getByType(VersionCatalogsExtension::class.java).named("libs")

dependencies {
    add("implementation", platform(libs.findLibrary("androidx-compose-bom").get().get()))
    add("implementation", libs.findLibrary("androidx-compose-ui").get().get())
    add("implementation", libs.findLibrary("androidx-compose-foundation").get().get())
    add("implementation", libs.findLibrary("androidx-compose-material3").get().get())
    add("implementation", libs.findLibrary("androidx-activity-compose").get().get())
}
