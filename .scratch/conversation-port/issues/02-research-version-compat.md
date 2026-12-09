# 02 — 版本/API 兼容性审计(研究)

Type: research
Status: resolved
Blocked by: —

## Question

参照仓的构建面比本仓新:Kotlin 2.5.0(本仓 2.4.20)、Compose BOM 2026.12.00(本仓 2026.09.00)、
nav3 1.2.2(1.2.0)、Hilt 2.61(2.60.1)、KSP 2.3.15(2.3.12)、**minSdk 36(本仓 26)**、
compileSdk 37.1(本仓 37.0)。页面主体里哪些构造/API 在**本仓钉住的版本**下不可用或行为不同?
逐条给出 BLOCKER / LIKELY / UNKNOWN 分级、`file:line` 证据和降级方案(改写 / 版本 bump 申请 /
能力门控),以及是否需要新增依赖(如 photo-picker `1.0.0-alpha02`、material3-adaptive)。

范围:`screen/`、`messages/`、`metadata/`、`links/`、`attachment/` 以及它们用到的
`ui/common/components` 子集。不要审计 `composer/`、`audio/`、`mediapicker/`(排除面)。

## Answer

(部分静态审计 + P1 编译尖峰;两路子代理因上游模型不可用中断,以下结论由主会话直接核实)

### 已核实(证据)

- **平台 API 面低危**:页面主体 import 的 `android.*` 全部 ≤ API 26
  (`ClipboardManager`、`MediaPlayer`、`TextClassifier`、`DateUtils`、`Linkify`、`Patterns`、
  `AccessibilityManager` 等)。唯一 `@RequiresExtension(UPSIDE_DOWN_CAKE, 15)` 在
  `screen/ConversationScreenRoute.kt:396`,是 mediapicker 全屏浮层宿主(排除面/可门控)。
  **minSdk 36 → 26 未发现直接阻塞。**
- **Compose 嫌疑 API 全部在本仓 BOM 内**:`HapticFeedbackType.LongPress/ContextClick`
  (`messages/ui/text/ConversationTextLinkGesture.kt:57`、
  `messages/ui/message/ConversationMessageClickable.kt:86`)、
  `LocalInputModeManager`(`ConversationMessageClickable.kt:163`)、
  `LinkAnnotation.Clickable/Url`(`ConversationSimLinkAnnotatedString.kt:72`、
  `messages/ui/text/ConversationTextAnnotations.kt:24`)、
  `pluralStringResource`(`screen/ConversationScreenDialogs.kt:241`、
  `metadata/ui/ConversationTopAppBar.kt:585`)—— 均为 2026.09 BOM 已存在。
- **Kotlin 2.5-only 语法未发现**:页面主体无 context parameters / explicit backing fields /
  `@SinceKotlin` 依赖。
- **新增依赖 1 个**:`kotlinx.collections.immutable`(ImmutableList/ImmutableSet,
  `messages/mapper/ConversationMessageAudioDurations.kt`、
  `messages/delegate/ConversationMessageSelectionDelegate.kt`);本仓 catalog **没有**,
  建议按参照 `0.5.2` 加入 `libs.versions.toml`(低风险,不走冻结表)。
- nav3 1.2.2 → 1.2.0:页面主体的 nav 依赖只在 `navigation/` 与 route 元数据(外围;
  本仓保持 Activity 桥),页面 body 本身不直接用 1.2.2-only 符号 → 低危。
- material3-adaptive 本仓已有(non-nav3 变体),不新增。

### 未决残余

BOM 2026.12.00 vs 2026.09.00 的差异无法靠静态 grep 证明为零。**不预先申请版本 bump**;
P1 用**编译尖峰**验证(先搬 10–15 个代表文件:`ConversationMessages.kt`、
`ConversationMessageRows.kt`、`ConversationMessage.kt`、`ConversationTopAppBar.kt`、
`ConversationScreenContent.kt` + 其 model/mapper),命中 BLOCKER 再按 AGENTS.md
走用户版本裁定;届时记录具体符号与最小 bump。

### 完整审计补录(子代理复核,2026-12-09)

**依赖更正**:`kotlinx-collections-immutable 0.5.2` 确为新增依赖(参照 catalog 有、本仓无;
子代理"无新依赖"的结论有误 —— `messages/mapper/ConversationMessageAudioDurations.kt` 与
`messages/delegate/ConversationMessageSelectionDelegate.kt` 直接 import)。

**最大未知 = 文本选择链**(`messages/ui/text/ConversationTextSelectionContainer.kt`):
`androidx.compose.foundation.text.contextmenu.*`(builder/data/provider/append/filter)、
`foundation.text.selection.SelectionState` / `rememberSelectionState` / `SelectionState.Saver`、
`ui.platform.Clipboard` / `LocalClipboard` / `ClipEntry`。这些是新选择模型 API。

**本仓已有的直接证据**:`.zcode/probe-parking/ScratchInlineContextMenuProbeTest.kt` /
`ScratchNativeSelectionProbeTest.kt` 等一次性探针**已经在本工具链下编译并运行过同一套
`contextmenu` API**(`TextContextMenuDataProvider`/`TextContextMenuProvider`/`data.*`),
并记录了 `ComposeFoundationFlags.isNewContextMenuEnabled=true` 才启用新菜单、
Robolectric 长按 SelectionContainer 需 `@GraphicsMode(NATIVE)` 才不炸 magnifier。
→ contextmenu 包存在性基本坐实;新菜单路径需在本仓同样翻 flag。
仍需尖峰确认:`SelectionState`/`LocalClipboard`/`ClipEntry`/`LocalInputModeManager`
(可能 `@ExperimentalComposeUiApi`)/`HapticFeedbackType.ContextClick`。

**其余嫌疑点分级**:`LocalInputModeManager`、`HapticFeedbackType.ContextClick` = LIKELY(opt-in 或
fallback LongPress 即可,不 bump);`LinkAnnotation.Clickable/Url`、`pluralStringResource`、
`Modifier.animateItem()`、`TopAppBarDefaults.TopAppBarExpandedHeight` = 低危/已存在;
`@RequiresExtension(UPSIDE_DOWN_CAKE,15)` 只出现在被排除的 mediapicker 宿主;
页面 body **零 navigation3 import**;无 Kotlin 2.5-only 构造。

### jar 级复核(2026-12-09,主会话;Gradle 缓存实 jar,非编译)

本仓 BOM 2026.09.00 实际映射(读 BOM POM):foundation **1.12.1** / ui **1.12.1** /
ui-text **1.12.1** / material3 **1.4.0**。逐符号核验:

| 符号 | 所在 jar | 结果 |
|---|---|---|
| `foundation.text.contextmenu.**`(81 个类) | foundation 1.12.1 | ✅ 存在 |
| `ComposeFoundationFlags.isNewContextMenuEnabled` | foundation 1.12.1 | ✅ 存在(新菜单需翻 true) |
| `SelectionState` / `rememberSelectionState` | foundation 1.12.1 | ✅ 存在(`SelectionStateKt.rememberSelectionState`) |
| `Clipboard` / `ClipEntry` / `LocalClipboard` | ui 1.12.1 | ✅ 存在(`Clipboard`/`ClipEntry` 类 + `CompositionLocalsKt.getLocalClipboard()`) |
| `HapticFeedbackType.ContextClick` | ui 1.12.1 | ✅ 存在(companion `getContextClick`) |
| `LinkAnnotation.Clickable` / `Url` | ui-text 1.12.1 | ✅ 存在 |
| `TopAppBarDefaults.TopAppBarExpandedHeight` | material3 1.4.0 | ✅ 存在(`getTopAppBarExpandedHeight`) |
| **`LocalInputModeManager`** | ui 1.12.1 | ❌ **不存在**;ui 1.13.1 才有(`CompositionLocalsKt.getLocalInputModeManager`) |

→ 参照 `messages/ui/message/ConversationMessageClickable.kt:163` 是唯一硬缺口。
**替代**:同语义用 Android View 的 `LocalView.current.isInTouchMode`(全 API 可用),
不必 bump BOM;若坚持用新 API 则需 BOM 2026.12(用户版本裁定,不推荐)。

### 判定

**无需 bump 版本。** 唯一确定的依赖变更 = 新增 `kotlinx-collections-immutable 0.5.2`;
唯一 API 缺口 = `LocalInputModeManager`,用 `LocalView.current.isInTouchMode` 替代。
P0 尖峰优先级降为:先试编译 `ConversationTextSelectionContainer.kt`(contextmenu 已确认存在),
再处理 `ConversationMessageClickable.kt`(输入模式替代)。
