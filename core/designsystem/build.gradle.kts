// :core:designsystem — Compose M3 theme baseline (ticket phase-0b V2b).
//
// All Android configuration (compileSdk 37 / minSdk 26 / Java 17 / lint policy)
// comes from the `messaging.android.library` convention — the single declaration
// point enforced since V1; do not repeat it here. All Compose dependencies
// (BOM platform + ui / foundation / material3 / activity-compose, versions
// resolved through gradle/libs.versions.toml) come from the `messaging.compose`
// convention. This module must not depend on :app or any vendor module.
plugins {
    id("messaging.android.library")
    id("messaging.compose")
}

android {
    namespace = "dev.bipinnatus.messaging.core.designsystem"
}

dependencies {
    implementation(libs.androidx.compose.material.icons.extended)
}
