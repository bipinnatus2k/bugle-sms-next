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
