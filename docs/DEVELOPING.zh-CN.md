# 开发者文档

[English](DEVELOPING.md) | **简体中文**

构建与参与开发 BuglesNext 的技术说明。应用能做什么见 [README](../README.zh-CN.md)。

## 工具链

版本号固定在 [`gradle/libs.versions.toml`](../gradle/libs.versions.toml) 与约定插件里，
是一组验证过的搭配，不要随手升级。

| | |
|---|---|
| Kotlin / Compose | 2.4.20 / BOM 2026.09.00，Material 3 |
| 构建 | Gradle 9.7.1 · AGP 9.4.1 · JDK 17+（推荐 21，Paparazzi 需要 21） |
| SDK | `compileSdk` 37 · `minSdk` 26 · `targetSdk` 37 |
| 依赖注入 / 存储 / 导航 | Hilt 2.60.1 · Room 2.8.5 · Navigation 3 1.2.0 |
| 包名 | `dev.bipinnatus.messaging`（namespace `com.android.messaging`） |

用不提交到版本库的 `local.properties` 指向本机 SDK（或导出 `ANDROID_HOME`）：

```properties
sdk.dir=D:/Android/sdk
```

## 构建与运行

```bash
# Debug APK → app/build/outputs/apk/debug/app-debug.apk
./gradlew assembleDebug

# 构建并安装到已连接设备
./gradlew :app:installDebug
```

Debug 包使用标准 debug 签名，是真机测试的预期构建。Release 构建目前还没有签名配置
（`isMinifyEnabled = false`），不能直接安装。

## 模块结构

```
:app                 应用外壳：manifest、DI 聚合、旧 AOSP 源码树、
                     Activity/Service/Receiver 入口、槽位装配
:core:domain         纯 Kotlin 领域模型与仓库接口
:core:data           仓库的 Room 实现；数据库的唯一持有者
:core:designsystem   Compose 主题、字体、颜色与 dp/圆角令牌
:core:chatui         净室聊天原语：头像、气泡、列表行、侧滑、输入区
:core:chiptextfield  芯片式收件人输入框（vendored）
:core:mms-protocol   彩信 PDU 门面、传输层、运营商配置
:core:mmslib         旧彩信协议（Java，正在退役）
:core:analysis       本地短信分析规则引擎
:feature:conversationlist  会话列表页（Navigation 3 目的地）
:feature:conversation      会话页 + 附件面板槽位接口
:feature:settings          设置中心、通用设置、按订阅设置
:feature:contactpicker     新建会话的收件人选择
:feature:photoviewer       全屏图片查看器
:feature:mediapicker       附件面板：相册 / 相机 / 录音 / 文档
:feature:search            消息搜索（关键词 × 订阅）
:feature:spambox           被拦截消息的垃圾箱
:feature:widgets           Glance 桌面小组件
```

### 架构规则

- **feature 只依赖 `:core:*`。** 跨 feature 的界面通过槽位（slot）接口拼接：接口声明在
  消费方 feature 里，由 `:app` 聚合层实现注入。
- **数据库只有一个持有者。** Room 打开旧 `bugle_db`，把原始连接交给仍在服役的旧代码；
  系统 Telephony Provider 仍是互操作权威数据源。见
  [`adr/0003-dual-store-source-of-truth.md`](adr/0003-dual-store-source-of-truth.md)。
- **绞杀者式迁移。** 旧源码仍位于仓库根（`src/`、`res/`、`assets/`），参与 `:app`
  编译；对应的新实现交付后即删除一片。见
  [`adr/0001-strangler-fig-migration.md`](adr/0001-strangler-fig-migration.md)。

## 测试与质量门禁

```bash
./gradlew test          # 全部 Robolectric 单元测试
./gradlew :app:test     # 单模块（如 :feature:conversation:test）
./gradlew lint          # Android lint（对旧代码树不阻塞构建）
./gradlew detekt        # detekt + ktlint wrapper + Compose 规则
```

- 单元测试跑在 **Robolectric** + Compose `createComposeRule` 上；目前没有仪器化测试。
- **detekt** 已接入 `check`，按模块维护 baseline，只有**新**问题会让门禁变红。
  `./gradlew detekt --auto-correct` 会改写文件，提交前请审查 diff。
- **截图测试**在试点模块（`:core:chatui`、`:feature:conversationlist`）上三引擎并行，
  刻意**不**接入 `check`：

```bash
# Roborazzi（Robolectric 原生图形；唯一能测交互态的轨道）
./gradlew :core:chatui:recordRoborazziDebug
./gradlew :core:chatui:verifyRoborazziDebug

# 官方 Compose Preview Screenshot Testing（test-suites 路径）
./gradlew :core:chatui:updateScreenshotTestDefaultDebugTestSuite
./gradlew :core:chatui:testScreenshotTestDefaultDebugTestSuite

# Paparazzi（layoutlib）
./gradlew :core:chatui:recordPaparazziDebug
./gradlew :core:chatui:verifyPaparazziDebug
```

### 本机构建注意事项

- Robolectric 的 JVM 参数在两个约定插件里固定成了某台机器的目录布局
  （`build-logic/convention/src/main/kotlin/`）：`java.io.tmpdir`、`user.home`、
  `robolectric.dependency.dir` 都指向 `D:/Android/gradle-home/…`。换机器时请改成自己的
  路径（或先创建这些目录），否则测试会在第一条断言之前直接失败。
- Windows 上 Gradle 守护进程会占用文件锁：干净构建或跑全量测试前先
  `./gradlew --stop`。另外请保持仓库路径尽量短，Robolectric 的临时路径可能触到
  Windows 的 `MAX_PATH` 上限。

## 文档地图

| 路径 | 内容 |
|---|---|
| [`CONTEXT.md`](../CONTEXT.md) | 领域词汇表——命名的权威来源 |
| [`AGENTS.md`](../AGENTS.md) | 模块图、构建约定，以及大量踩坑记录——对人类同样有用 |
| [`docs/adr/`](adr/) | 架构决策记录 |
| [`docs/spec/README.md`](spec/README.md) | 聊天 UI 移植规格索引，以及实测的 Compose/Robolectric 事实 |
| [`docs/tickets/`](tickets/) | 各工作流的票据与 [`remaining-roadmap.md`](tickets/remaining-roadmap.md) |
| [`docs/tickets/u9-sms-analysis-pipeline.md`](tickets/u9-sms-analysis-pipeline.md)、[`u10-custom-rules.md`](tickets/u10-custom-rules.md)、[`u11-ml-feedback.md`](tickets/u11-ml-feedback.md) | 短信分析、自定义规则与反馈模型的实现说明 |

## 项目状态

迁移仍在进行中：九个 Compose feature 模块已就位，约有 120 个测试类覆盖；`src/` 下剩余
的旧 Kotlin 源码（以及 Java 彩信库）仍编入 `:app`，正按票逐片拆除。应用已在真机上验证
运行；R8 混淆与最终的 schema 清理都排在稳定性门槛之后。当前计划见
[`docs/tickets/remaining-roadmap.md`](tickets/remaining-roadmap.md)。
