pluginManagement {
    // Convention plugins (precompiled script plugins) from the included build.
    includeBuild("build-logic")
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "messaging"
include(":app")
include(":vendor:vcard")
include(":vendor:chips")
include(":vendor:photoviewer")
include(":core:designsystem")
