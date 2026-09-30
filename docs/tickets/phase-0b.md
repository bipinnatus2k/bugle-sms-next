# Phase 0b 票务图 — 多模块脚手架 + Hilt + Compose 基线

Spec:ADR-0001(模块图与依赖规则)+ 记忆 clean-arch-migration-project.md 的 0b 定义。
环境与硬约束同 Phase 0a(`docs/tickets/phase-0a.md` 底部"实施回写"仍有效):`JAVA_HOME=D:/Android/jdks/temurin-23.0.2`、`ANDROID_HOME=D:/Android/Sdk`、`GRADLE_USER_HOME=D:/Android/gradle-home`;提交一律 `-c commit.gpgsign=false`;**src/** 冻结**——本阶段唯一豁免:`BugleApplication.java` 加一行 `@HiltAndroidApp`(在票面与本文件申报,Phase 5 随 Application 迁移最终处置)。
版本原则:三方库取最新稳定版(用 maven-metadata.xml 核实,不含 alpha/beta/rc);AGP/Gradle 维持 8.13.2/8.13 不动(用户约束);androidx.core 钉 1.18.0(compileSdk 36 约束)。

## 任务图

```
V1 catalog + convention plugins + :app Kotlin/Hilt ──┬─ V2a :core:common + :core:domain ─┐
                                                     └─ V2b :core:designsystem ──────────┴─ V3 集成绿 + 两轴评审 + 修复 ─ V4 收尾
```

| 票 | 内容 | 验收 |
|---|---|---|
| V1 | `gradle/libs.versions.toml`(全部现状+未来依赖一次性钉版:AGP/Kotlin/KSP/Hilt/Compose BOM/Room/WorkManager/DataStore/Paging/Coil3/Glance/OkHttp/Nav3 1.2.x/CameraX/coroutines/test 等);`build-logic/` included build + 约定插件 `messaging.android.library`、`messaging.compose`、`messaging.hilt`;app 与三个 vendor 模块全部改走 catalog/约定(消除 0a 评审指出的配置重复);:app 加 Kotlin(android) + Hilt(KSP)+ `BugleApplication` 一行 `@HiltAndroidApp` | `:app:assembleDebug` 绿;`:vendor:*` 三模块 assemble 绿;配置重复归零 |
| V2a | `:core:common`、`:core:domain` 纯 Kotlin JVM 模块(kotlin("jvm"),零 Android);common 放 `AppDispatchers`(coroutines-core);domain 只放编译证明占位(Phase 1 填实体);settings include 两行 | 两模块 `build` 绿;依赖检查无 android.jar |
| V2b | `:core:designsystem` Android library + `messaging.compose` 约定:`BugleTheme`(M3,dynamicColor≥S/dark/light)、基础 Typography/Color;不依赖 app | `:core:designsystem:assembleDebug` 绿 |
| V3 | 合并后全仓 `assembleDebug` 绿;两轴评审(Standards/Spec)并行;修复 | 全模块构建退出码 0;评审硬违规清零 |
| V4 | 清理 worktree/票分支;记忆与汇报 | — |

分支:`modern/phase-0b`(自 `modern/phase-0a-gradle` HEAD 65308db9 切出);票分支 `ticket/<id>-<slug>`。

## 实施回写(2026-09-30,票实一致化)

全部票已实施并合并,合并后全仓 `assembleDebug` 退出码 0;偏差与证据如下:

1. **三处版本降级(均实测依据)**:Kotlin 2.1.21 + KSP 2.1.21-2.0.2——Gradle 8.13 内嵌 kotlin-dsl 编译器(2.0.21)拒绝 classpath 上 metadata>2.1 的 KGP(2.3.12/2.4.20 实测炸);Hilt 2.58——2.59 起硬性要求 AGP≥9(2.60.1 实测炸);Compose BOM **2026.06.01**(ui 1.11.4)——2026.09 线 ui 1.12.x 的 aar-metadata 硬性要求 compileSdk≥37 + AGP≥9.1,整线越界,compileSdk 保持 36。
2. **V2b 修复 V1 约定插件潜伏 bug**:`messaging.compose` 首次被真实消费即炸——`configure<CommonExtension<*,…>>` 在 Gradle 8.13 上查不到 `LibraryExtension`,改 `findByName("android")` + 显式转换;并补钉 `jvmTarget=17`(约定内 Kotlin 原本随 JDK 23 取 23)。
3. **`@HiltAndroidApp` 豁免实际 +3 行**(import + 空行 + 注解),非票面"一行";Hilt 端到端已 javap 实证。
4. **欠账登记(评审确认)**:①`:app` 的 compileSdk/minSdk/Java17/lint 重复保留——application 模块无法套 library 约定,待引入 `messaging.android.application` 约定(后续票);②core 两 JVM 模块 14 行重复——待 Phase 1 加测试配置时提 `kotlin-jvm` 约定;③Phase 1 接入 `Dispatchers.Main` 消费方时需补 `kotlinx-coroutines-android`。
5. **评审发现被实测推翻一项**:Standards 轴曾判根 build.gradle.kts 的 android-library/kotlin-compose/ksp/hilt 四个 `apply false` 别名为死配置(Speculative Generality)并建议删除;删除后 `:app:hiltAggregateDepsDebug` 以 javapoet 链接错误崩溃——约定插件按 id 应用时主构建类路径仍需这些声明。四别名已恢复并加注释说明 load-bearing;该 smell 判定否决。
6. **V3 评审修复落地**:①`:app` 补 `kotlinOptions.jvmTarget=17`(防首个 .kt 落入时 JVM-target 一致性检查失败);②过期注释更新("revisit in Phase 0b" → 现行依据);③app 核心版本注释与 toml 单向引用去重。
