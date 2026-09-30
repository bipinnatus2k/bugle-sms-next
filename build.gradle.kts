// Plugin versions are declared HERE ONLY (single source of truth, resolved
// through gradle/libs.versions.toml); modules apply them via alias(...) or the
// build-logic convention plugins (messaging.android.library / messaging.compose /
// messaging.hilt), which share the same catalog.
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.hilt) apply false
}
