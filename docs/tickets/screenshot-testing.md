# 截图测试三引擎接入 — Roborazzi + Paparazzi + 官方 Preview Screenshot Testing(2026-11-19)

试点两模块(:core:chatui + :feature:conversationlist,用户裁定)首次接入截图测试,
三套引擎并行落地,同一批组件上建立可回归的视觉基线。**三轨 verify 均为独立任务,
不进 `check`**(用户裁定;仓库无 CI,门禁 = 本地 Gradle)。金标准图入 git。

历史上 Paparazzi 两次被搁置(catalog 残留 `#paparazzi = "1.3.5"` 注释;spec 01 明文
"留待后续按视觉验证需要再议")——本次探针实证 AGP 9 线 + Windows 已可用,正式接入。

## 版本裁定(2026-11-19 调研 + 探针实证)

| 工具 | 版本 | 依据 |
|------|------|------|
| Roborazzi | **1.79.0**(2026-11-12,Maven Central 实查最新) | 跑在 Robolectric NATIVE graphics 上(要求 ≥4.10,本仓 4.17,像素断言已实证);Gradle 9 实证可用;Windows 无碍;全链探针绿 |
| Paparazzi | **2.0.0-alpha05.1**(2026-09-28) | 首个支持 AGP 9 线的 2.x alpha(上游仅声明 AGP 9.0.0,本仓 9.4.1 探针实证通过);**catalog "alpha/beta/rc/dev rejected" 政策显式豁免**(用户计划批准,同 detektPlugin 先例);需 Java 21+(宿主 JDK 21);上游 "AGP 9.1 + layoutlib" 里程碑原定 2026-11-11 未落地,故锁 alpha05.1 |
| 官方引擎 | **0.0.1-alpha16**(test-suites 路径) | 文档推荐 AGP 9.5.0-alpha03+,**实测 AGP 9.4.1 即出全套任务族**(见下);独立旧插件 `com.android.compose.screenshot` 上游已弃用不维护,不采用。`screenshotEngine` 版本条目入 catalog 单一源 |

## 三引擎分工(探针实证的能力边界,不是偏好)

| 能力 | Roborazzi(Robolectric NATIVE) | 官方(layoutlib + test-suites) | Paparazzi(layoutlib) |
|------|------|------|------|
| 静态组件态 | ✅ 节点级捕获 | ✅ 预览驱动 | ✅ 全窗帧 |
| **交互后状态** | ✅ **独有**(compose 测试时钟,waitForIdle 泵收敛) | ❌ 首帧捕获 | ❌ 首帧捕获(自驱 choreographer 亦不泵) |
| paging 数据面 | ✅ waitForIdle 泵到装载完成 | ❌ 停在 Loading 中间态 | (未测,同族预期同) |
| 引擎保真 | RNG(与既有像素断言同引擎) | layoutlib(AS 预览引擎) | layoutlib |

**裁决 ①(交互态)**:受控 `revealed = EndToStart` 驱动的锚点动画在两个 layoutlib
引擎下都渲染**关闭位**(官方轨探针预览 + Paparazzi 探针测试,均删除记档)——
`LaunchedEffect/animateTo` 不被泵到收敛。交互态金标准图只有 Roborazzi 轨能锁。

**裁决 ②(分页)**:官方引擎下 `collectAsLazyPagingItems` 停在 "Loading conversations…"
中间态,整屏预览是错误意图的金标准图(锁到的是 loading 态而非行)——官方轨的
conversationlist 预览改为纯行集(无分页,`ConversationListScreenshotPreviews.kt`),
整屏(顶栏+行+FAB)归 Roborazzi 轨分工。

**发现 ③(AGP 兼容)**:test-suites 文档要求 AGP 9.5.0-alpha03+,但 AGP 9.4.1 实测
`android.experimental.testSuiteSupport=true` + `screenshotTests.create` DSL 即出全套
任务族(`updateScreenshotTestDefaultDebugTestSuite` 等)与独立源集 detekt 任务
(`detektScreenshotTestHostJarDebugSourceSet`)。文档的 9.5+ 是推荐线,不是硬门槛。

## 金标准图确定性三锁(不锁必漂/必假红)

1. **主题**:`BugleTheme(darkTheme = false, dynamicColor = false)`。默认 `dynamicColor
   = true` 在 API 34 走 `dynamicLightColorScheme` —— Robolectric 下是框架 stub 调色板
   (非仓库 `LightColors`),真机随壁纸漂。金标准图要测的是仓库设计色,三轨统一锁死。
2. **窗口**:`@Config(sdk = [34], qualifiers = RobolectricDeviceQualifiers.Pixel7)`
   (Roborazzi 轨)。窗口尺寸进 PNG,不锁则尺寸随 Robolectric 默认窗口漂,verify 假红。
3. **时间**:timestamp 固定常量(`1_700_000_000_000L` = 2023-11-15 本地)。时间标签对比
   "当下"求值,Robolectric 的 now 是真实墙钟(AGENTS.md gotcha),`System.currentTimeMillis()`
   金标准图隔天必假红。

另:Roborazzi 的 `captureRoboImage` 路径显式给 `src/test/snapshots/images/…`;Paparazzi
默认也落 `src/test/snapshots/images/`(FQCN_方法名.png,文件名模式不同不冲突);官方轨
落 `src/screenshotTestDefaultDebug/reference/<包路径>/`(文件名内嵌 preview name + hash,
**改名 @PreviewTest 函数会断关联**)。三引擎金标准图互不通用,各自独立比对。

## 接线面

- `gradle/libs.versions.toml`:`roborazzi` / `paparazzi` / `screenshotEngine` 版本 +
  `roborazzi`(core)/ `roborazzi-compose` 库 + 两插件别名;陈年 `#paparazzi = "1.3.5"`
  注释残骸两处删除;测试栈 verified 注记 2026-11-19。
- 根 `build.gradle.kts`:`roborazzi` / `paparazzi` 别名 `apply false`(classpath
  load-bearing,同 hilt 道理)。
- `gradle.properties`:`android.experimental.enableScreenshotTest=true` +
  `android.experimental.testSuiteSupport=true`(官方轨;AGP 仅警告 experimental,不拒)。
- 模块级(沿 ksp/serialization 逐模块别名先例):`:core:chatui`、
  `:feature:conversationlist` 各 `alias(libs.plugins.roborazzi)` + testImplementation
  两件套;两模块 `testOptions.screenshotTests.create("screenshotTest")`(engineVersion
  与验证 api 引用 catalog 的 `screenshotEngine`)。chatui 另 `alias(libs.plugins.paparazzi)`。
- 测试文件:Roborazzi 轨 4 类(`ChatAvatarRoborazziTest` 6 态、`ChatListRowRoborazziTest`
  2 态、`ChatSwipeToRevealRoborazziTest` 关闭+揭示、`ConversationListScreenRoborazziTest`
  整屏);官方轨 2 文件(chatui 5 静态预览 + conversationlist 行集);Paparazzi 轨 3 类
  (头像/行两态/侧滑关闭)。
- 揭示态捕获走受控 `revealed` 参数(组件内 LaunchedEffect 收敛,waitForIdle 泵到
  settle;⑦-r3 实测受控开合过 confirmValueChange 门),不走真实拖拽 —— 拖拽行为语义
  由既有 ChatSwipeToRevealTest 裁判,截图轨只锁视觉。

## 门禁工作流(独立任务,不进 check)

```bash
# Roborazzi:改 UI → recordRoborazziDebug 重录 → 目检 diff → 提交 → verifyRoborazziDebug
# 官方:改 UI → updateScreenshotTestDefaultDebugTestSuite → testScreenshotTestDefaultDebugTestSuite
# Paparazzi:改 UI → recordPaparazziDebug → verifyPaparazziDebug
```

**门禁有效性已实证**:故意改 `MessagingAvatarSize.list`(44→40dp),verifyRoborazziDebug
立刻红(截图比对 + ChatAvatarSizeTest/DesignTokenContractTest 既有契约同咬),回滚后复绿。

## 验证读数(2026-11-19 全绿)

- Roborazzi:chatui 6 图 + conversationlist 1 图,record/verify 闭环
- 官方:chatui 5 图 + conversationlist 1 图,update/test 闭环
- Paparazzi:chatui 4 图(头像/行×2/侧滑),record/verify 闭环
- detekt:两模块主 detekt + screenshotTest 源集 detekt 全绿(1 条 ImportOrdering 新发现,
  源头修复,零 baseline 重生成)
