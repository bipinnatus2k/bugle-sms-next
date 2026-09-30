// Included build providing the repo's convention plugins (precompiled script
// plugins under convention/src/main/kotlin). Wired from the root settings'
// pluginManagement via includeBuild("build-logic").
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
    // Share the repo version catalog so plugin classpath versions stay
    // single-sourced with gradle/libs.versions.toml (phase-0b V1 rule:
    // every version declared exactly once).
    versionCatalogs {
        create("libs") {
            from(files("../gradle/libs.versions.toml"))
        }
    }
}

rootProject.name = "build-logic"
include(":convention")
