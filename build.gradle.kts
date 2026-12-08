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
    alias(libs.plugins.kotlin.parcelize) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.hilt) apply false
    // detekt 的约定插件按 id 应用这条 classpath(与上方 hilt 同理,load-bearing)。
    alias(libs.plugins.detekt) apply false
    // 截图测试插件(模块逐个 alias 应用):只提供 record/verify/compare 任务,
    // 不进 check(用户裁定 2026-11-19);classpath 声明 load-bearing(同 hilt 道理)。
    alias(libs.plugins.roborazzi) apply false
    alias(libs.plugins.paparazzi) apply false
}

// Aggregate coverage gate. The dependency set is assembled by the
// messaging.coverage convention itself (every gated module registers its own
// verification task here), so adding a module is a one-line plugin application,
// never an edit to this file. CI invokes the task explicitly; `check` never
// depends on it (user ruling 2026-12-04) — the gate is CI-only so local Windows
// runs are not blocked by thresholds.
tasks.register("jacocoUnitTestVerification") {
    group = "Verification"
    description = "Run every gated module's JaCoCo verification."
}
