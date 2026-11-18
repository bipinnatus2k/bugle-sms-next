// Plugin versions are declared HERE ONLY (single source of truth, resolved
// through gradle/libs.versions.toml); modules apply them via alias(...) or the
// build-logic convention plugins (messaging.android.library / messaging.compose /
// messaging.hilt), which share the same catalog.
plugins {
    // NOTE: all seven aliases are load-bearing. The convention plugins apply
    // their plugins by id, but the main build's classpath still needs these
    // declarations: removing them (hilt verified empirically, 2026-09-30)
    // breaks :app:hiltAggregateDepsDebug with a javapoet linkage error.
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.hilt) apply false
    // detekt 的约定插件按 id 应用这条 classpath(与上方 hilt 同理,load-bearing)。
    alias(libs.plugins.detekt) apply false
}
