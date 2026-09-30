# Phase 0a 票务图 — 独立 Gradle 构建绿

Spec: `C:\Users\Admin\AppData\Local\Temp\handoff-messaging-cleanarch-2026-09-30.md` + [ADR-0001](../adr/0001-strangler-fig-migration.md)。
原则:旧代码 `src/**` 零改动(唯一例外:移除 manifest 的 `package=` 属性,AGP 8 强制)。
构建环境(Git Bash 导出):`JAVA_HOME=D:/Android/jdks/temurin-23.0.2`、`ANDROID_HOME=D:/Android/Sdk`、`GRADLE_USER_HOME=D:/Android/gradle-home`(Gradle 8.13 发行版已缓存)。

## 任务图(依赖关系)

```
T0 分支+设计工件 ─┬─ T1 Gradle引导 ─────────────┐
                  └─ T2 vendor源定位/引用审计 ──┬─ T3 vendor纯JVM库 ─┐
                                              └─ T4 vendor安卓库 ──┴─ T5 集成构建绿 ─ T6 模拟器验证
```

| 票 | 内容 | 验收 |
|---|---|---|
| T1 | wrapper 8.13;根/settings Gradle 脚本;`:app` 模块(namespace `com.android.messaging`,applicationId `dev.bipinnatus.messaging`,minSdk 26/compileSdk 36/targetSdk 36,srcDirs 指向现有 `src`/`res`/`assets`/`AndroidManifest.xml`);移除 manifest `package=`;Maven 化 AndroidX/material/guava 依赖;.gitignore | `gradlew :app:dependencies --configuration debugCompileClasspath` 退出码 0(符号缺失留给 T5) |
| T2 | 探索:五个 vendor 库的 LineageOS GitHub 源定位(浅克隆到 `D:\Project\kotlin\migration-notes\vendor-src\`,repo 外)+ 遗留源码对 guava/framesequence/vendor 库的实际引用面审计 | `migration-notes/phase0a/vendor-discovery.md` 完成,含每库依赖面与克隆路径 |
| T3 | vendor 纯 JVM 模块 `:vendor:vcard`、`:vendor:libphonenumber`(包名 `com.android.i18n.phonenumbers` 原样) | 模块 `jar`/compileJava 绿 |
| T4 | vendor Android 模块 `:vendor:colorpicker`、`:vendor:chips`、`:vendor:photoviewer`(support→androidx 修正);framesequence 按 T2 结论取舍 | 模块 assembleDebug 绿 |
| T5 | T3/T4 模块接入 `:app` settings+deps;补齐遗留符号缺口 | `gradlew :app:assembleDebug` 退出码 0 |
| T6 | 模拟器安装/启动/列表截图 | adb install 成功,应用可进入会话列表 |

分支模型:票分支 `ticket/<id>-<slug>`(基于最新 `modern/phase-0a-gradle`),完成后由合并代理并回。
