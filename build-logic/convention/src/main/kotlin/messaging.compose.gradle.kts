import com.android.build.api.dsl.CommonExtension
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.kotlin.dsl.getByType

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
configure<CommonExtension<*, *, *, *, *, *>> {
    buildFeatures {
        compose = true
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
