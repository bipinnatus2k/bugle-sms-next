pluginManagement {
    // Convention plugins (precompiled script plugins) from the included build.
    includeBuild("build-logic")
    repositories {
        google()
        // CI runners share egress IPs and Maven Central's Cloudflare layer answers 429;
        // prefer Google's official Central mirror in CI only (local builds keep the
        // original order — their caches already hold these artifacts).
        if (System.getenv("CI") == "true") {
            maven("https://maven-central.storage-download.googleapis.com/maven2/")
        }
        mavenCentral()
        gradlePluginPortal()
    }
}
plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "0.10.0"
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        if (System.getenv("CI") == "true") {
            maven("https://maven-central.storage-download.googleapis.com/maven2/")
        }
        mavenCentral()
    }
}

rootProject.name = "messaging"
include(":app")
// Pure-Kotlin JVM core module (phase-0b V2a; :core:common deleted 2026-10-06 —
// AppDispatchers had zero consumers, hygiene-boundaries T2.1).
include(":core:domain")
// Compose design system (phase-0b V2b).
include(":core:designsystem")
include(":core:chiptextfield")
// Room mapping of bugle_db (phase-2 X1).
include(":core:data")
// MMS protocol (phase-4 Z1): PDU facade + dual MmsTransport + carrier config.
include(":core:mms-protocol")
// Compose UI features (phase-5 U1): Nav3 destinations + flipped screens.
include(":feature:conversationlist")
include(":feature:conversation")
// Settings trio (S1/U5): hub / general / per-subscription, Compose content in legacy activities.
include(":feature:settings")
// Contact picker (S2/U3): new-conversation recipient chips + contact lists.
include(":feature:contactpicker")
// Full-screen photo viewer (S3a): Coil + pinch zoom, replaces vendor photoviewer surface.
include(":feature:photoviewer")
// Media picker (U4): Compose port of legacy ui/mediapicker (gallery/camera/audio/document tabs).
include(":feature:mediapicker")
// Message search (U7): compound search (keyword × SIM) over the app-owned message store.
include(":feature:search")
// Spambox (u9): intercepted-message quarantine (per-message; blocked = the
// conversation-level blacklist, a separate axis).
include(":feature:spambox")
// Glance widgets (S5): conversation-list + single-conversation app widgets.
include(":feature:widgets")

include(":core:mmslib")
// SMS content analysis (u9): receive-gate rules engine — spam keyword scoring +
// verification-code extraction (SmsCodeHelper Apache-2.0 port). Contract in :core:domain.
include(":core:analysis")
// Clean-room chat UI primitives (spec 01): avatar / bubble / list row / swipe / composer.
// Tokens live in :core:designsystem; this module holds the components that consume them.
include(":core:chatui")
// RCS provider separation (u12): versioned IPC contract + optional provider APK.
include(":core:rcs-contract")
include(":core:rcs")
include(":rcs-provider")
