package dev.bipinnatus.messaging.buildlogic

import dev.detekt.gradle.extensions.DetektExtension
import org.gradle.api.Project
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.kotlin.dsl.getByType

// detekt 全仓接线的单一实现源(ticket static-analysis-detekt-ktlint,2026-11-19)。
//
// 消费方只有两处:
//   * messaging.android.library / messaging.android.application 约定末尾各调用一次
//     —— 全部 Android 模块自动获得;
//   * messaging.detekt 薄壳(供 :core:domain 这类非 Android 模块按 id 应用)。
//
// 版本/坐标收口在 gradle/libs.versions.toml:
//   * detektPlugin = 2.0.0-alpha.6 —— Kotlin 2.4.20 下 detekt 1.x 全线报废(detekt#8865,
//     内嵌编译器元数据上限 2.1,closed not planned),2.0 alpha 线是唯一可用线;本条目
//     是 catalog "alpha/beta/rc/dev rejected" 政策的显式豁免。
//   * composeDetektRules = 0.6.8 —— mrmans0n/compose-rules,Compose 专用规则集;
//     POM 直接依赖 dev.detekt:detekt-core:2.0.0-alpha.6,必须与 detektPlugin 同代对齐。
//   * ktlint 层经 detekt 官方 detekt-rules-ktlint-wrapper 接入(独立 ktlint Gradle 插件
//     生态 jlleitschuh/Spotless 均锁死 ktlint 1.x,在 Kotlin 2.4.20 必崩,ktlint#3403/#3289)。
//
// 配置文件:config/detekt/detekt.yml(2.0 严格 YAML;detektGenerateConfig 全量默认 +
// 本仓调参,均为显式钉住)。存量告警按模块入 config/detekt/baselines/<模块名>.xml,
// 由 detektBaseline* 任务生成。
fun Project.setupDevDetekt() {
    pluginManager.apply("dev.detekt")

    // 类型安全访问器在 precompiled script 里不可用,沿用 messaging.compose 的程序化查目。
    val libs = extensions.getByType(VersionCatalogsExtension::class.java).named("libs")

    // 规则集构件不是插件,经 detektPlugins 注入:ktlint 层(官方 wrapper)+ Compose 专用规则。
    dependencies.add("detektPlugins", libs.findLibrary("detekt-ktlintWrapper").get().get())
    dependencies.add("detektPlugins", libs.findLibrary("detekt-compose").get().get())

    extensions.configure(DetektExtension::class.java) {
        // detektGenerateConfig 的默认落点即 $rootDir/config/detekt/detekt.yml;显式钉住,
        // 不依赖插件默认值。
        config.setFrom(
            rootProject.layout.projectDirectory.dir("config/detekt").file("detekt.yml")
        )
        // 存量告警按模块一份(probe 实测:baseline 生成任务按"最后写者胜"落文件,共享
        // 单文件会在 main/test 之间互相覆盖)。文件由 detektBaseline* 任务生成 ——
        // bootstrap 顺序:先生成、再首跑分析任务。
        baseline.set(
            rootProject.layout.projectDirectory.dir("config/detekt/baselines")
                .file("${project.name}.xml")
        )
    }
}
