// :core:designsystem — Compose M3 theme baseline (ticket phase-0b V2b).
//
// All Android configuration (compileSdk 36 / minSdk 26 / Java 17 / lint policy)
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
    // S2.1 联系人头像:本地 content:// 缩略图(基础 coil 即可,无网络抓取器需求)。
    implementation(libs.coil3)
    implementation(libs.coil3.compose)
    implementation(libs.androidx.compose.material.icons.extended)
}
