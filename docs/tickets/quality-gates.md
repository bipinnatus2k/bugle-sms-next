# 质量门禁:覆盖率 + CI(quality-gates)

- 状态:**已实施(2026-12-04,`dev` 分支)**
- 范围:JaCoCo 覆盖率度量/门禁 + GitHub Actions PR 门禁。
- 非目标:UI 截图验证(不进 CI,用户裁定 2026-11-19)、instrumented 测试(拆
  [`docs/tickets/instrumented-tests.md`](instrumented-tests.md))、UI 功能对齐(用户裁定
  2026-12-04:两个项目 UI 设计不同,不做)。
- 正典测试 backlog:`docs/tickets/queue-orchestration-test-coverage.md`(Phase 2–5)。

## 1. 覆盖率约定(`messaging.coverage`)

- 实现:`build-logic/convention/src/main/kotlin/messaging.coverage.gradle.kts`。
  必须是 precompiled script plugin——AGP 9 lint 遇到 `apply(from = ...)` 会报
  `findFirCompiledSymbol only works on compiled declarations`(GrapheneOS 同款实测)。
- 应用模块:`:core:domain`、`:core:data`、`:core:mms-protocol`、`:core:analysis`、`:app`。
- 计数器:**INSTRUCTION + BRANCH**(`COVEREDRATIO`),不用 LINE。
- 任务:每模块 `jacocoUnitTestReport` / `jacocoUnitTestVerification`;根聚合
  `jacocoUnitTestVerification`(依赖五个模块)。
- 阈值:每模块根目录 `coverage-thresholds.properties`(`instruction` / `branch`,百分比);
  CLI `-PunitTestMinCoverage` / `-PunitTestMinBranchCoverage` 作为**全局下限**叠加(取 max),
  便于 CI 统一抬线。
- **CI-only**:`check` / `test` 不依赖 verification(用户裁定 2026-12-04)。
- 排除面:
  - `:feature:*`、`:core:chatui`、`:core:designsystem` 等 UI 模块不 gate;
  - `:core:mmslib` 不 gate(退役中);
  - `:app` 只测 `com.android.messaging.{datamodel,receiver,sms,util}/**`;
  - 生成物:R/BuildConfig/Hilt/KSP/Kotlin 合成类(`*$1`…)排除。

### 1.1 基线(2026-12-04 @ `e68dfead`)

| 模块 | INSTRUCTION | BRANCH | floor(instruction / branch) |
|---|---:|---:|---:|
| `:core:domain` | 35.74% | 78.65% | 33.7 / 76.6 |
| `:core:data` | 75.36% | 60.07% | 73.3 / 58.0 |
| `:core:analysis` | 94.80% | 90.74% | 92.7 / 88.7 |
| `:core:mms-protocol` | 66.07% | 51.92% | 64.0 / 49.9 |
| `:app`(非 UI 包) | 16.87% | 9.89% | 14.8 / 7.8 |

> 首次测量(rev.1)因 `fileTree {}` 内 `includes/excludes` 被解析成接收者空属性,把 UI/
> 生成类也算进来了;rev.2 修正白名单/排除后重测,上表为修正值(`:app` 只含
> datamodel/receiver/sms/util 包,`*_Factory`/`Hilt_*`/`R`/`BuildConfig` 已排除)。

- floor = 实测 − 2 个百分点后向下取整到 0.1(最多额外 0.1 余量)。覆盖率提升后**手动上调**;
  下调需显式决定并在此登记理由。
- `:app` 低基线是 legacy `datamodel` 面大、测试少的真实反映;Phase 2–5 会抬升。

## 2. CI(GitHub Actions)

- 文件:`.github/workflows/build.yml`;触发:**push → `dev`** 与 **PR → `dev`**(push 让分支本身
  提交后即可验证;PR 用 base 分支的 workflow 文件,故 dev 必须先带此文件)。并发组按
  `github.ref` 去重(PR number 在 push 事件为空)。`contents: read` + 并发取消。
- 三个 job(全部 JDK 21 运行 Gradle / 测试;编译目标仍 Java 17,约定单源):
  1. `build-debug-apk`:`./gradlew :app:assembleDebug`
  2. `detekt`:`./gradlew detekt`
  3. `unit-tests + coverage gate`:
     `./gradlew testDebugUnitTest jacocoUnitTestVerification -PciSkipScreenshotTracks=true`
- Windows 专用测试 JVM 参数(`java.io.tmpdir` / `user.home` /
  `robolectric.dependency.dir`)现仅在 `os.name` 含 `win` 时注入。**Linux CI 严禁携带**:
  不存在的 `robolectric.dependency.dir` 会在首个断言前失败。
- 截图轨不进 CI:Paparazzi / Roborazzi golden 在 Windows 录制;`-PciSkipScreenshotTracks`
  在 `:core:chatui` / `:feature:conversationlist` 过滤 `*PaparazziTest` / `*RoborazziTest`。
  官方 Preview Screenshot Testing 是独立任务族,不会随 `testDebugUnitTest` 运行。
- **依赖解析 429 重试**(2026-12-07):Maven Central 对 `app.cash.paparazzi` 等 POM 返回
  `429 Too Many Requests` 时,Gradle 会禁用整个仓库,连带所有模块报
  `Could not resolve all files`(表现为单测 job 79s 失败、无测试报告 artifact)。
  三个 Gradle 步骤统一经 `.github/scripts/gradle-retry.sh`——**只**对
  `429 Too Many Requests` / `Could not resolve all files` / `Could not GET` 重试
  (最多 3 次、30s 退避);真实构建/测试失败立即以原状态退出,不吞红。
  本地遇到同样 429:稍等重跑;持续命中需换镜像(未纳入仓库配置)。
- **CI-only Maven Central 镜像**(2026-12-07):GitHub runner 共享出口 IP,Central 的
  Cloudflare 层会按 IP/突发流量回 429。`settings.gradle.kts` 在 `CI=true` 时把 Google 官方
  Central 镜像(`https://maven-central.storage-download.googleapis.com/maven2/`)排在
  `mavenCentral()` 之前;本地/write 构建的仓库顺序不变。429 只与客户端 IP 有关,与具体
  依赖无关——日志里永远是 Paparazzi,是因为它是根 `plugins { apply false }` 的**第一个**
  外部请求,首个 429 会让 Gradle 禁用整个仓库,其余模块只是"repository disabled"连带失败。

## 3. 验证记录(2026-12-04)

- 门禁红/绿:`:core:data:jacocoUnitTestVerification -PunitTestMinCoverage=70` 红;
  `-PunitTestMinCoverage=60 -PunitTestMinBranchCoverage=50` 绿。
- 全量模拟 CI:`./gradlew testDebugUnitTest jacocoUnitTestVerification
  -PciSkipScreenshotTracks=true` → BUILD SUCCESSFUL(2m44s,Windows,本地缓存)。
- **已修 flake（2026-12-06）**：`:app` 的
  `ReceiveSmsMessageActionCharacterizationTest#deliverSmsMessagesRoutesClassZeroToActivityWithoutAnyDbWrite`
  曾报 `expected:<0> but was:<1>`（`activeNotifications`）。根因 = 正常接收测试的异步通知在
  **下一个测试方法期间**才落地（Robolectric 每方法一个新 NotificationManager）；修法 =
  `CharacterizationTestRule.tearDown` 先 `awaitNotificationQuiescence()` 等通知计数稳定
  （≤2s），再关库/复位静态。修复后 `:app:testDebugUnitTest --rerun` **5/5 绿**。不放宽断言。

## 4. 后续

- instrumented 最小集:[`docs/tickets/instrumented-tests.md`](instrumented-tests.md)。
- 测试内容本身:按 `queue-orchestration-test-coverage.md` 的 Phase 2 → 3 → 4 → 5 推进;
  每个 Phase 一个 PR → `dev`。
