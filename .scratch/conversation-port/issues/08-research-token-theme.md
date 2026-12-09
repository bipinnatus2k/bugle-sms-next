# 08 — 主题、配色与令牌映射(研究)

Type: research
Status: resolved
Blocked by: 05

## Question

参照页自带主题(`ui/core/AppTheme`、`ui/core/Theme.kt`)、`ui/common/components` 的共享组件
(attachment cells、`ParticipantAvatar`、`MessagingSnackbarHost`、insets helpers、
`contentSurfaceShape`)以及 261 处裸 `.dp`;本仓对应物是 `:core:designsystem`
(`BugleTheme`/`MessagingSpacing`/`MessagingBubble`/`MessagingShapes`…)+ `:core:chatui`,
且 feature 禁裸 dp(AGENTS.md gotcha 7 / ADR-0006)。

请产出:

1. 参照页用到的 `AppTheme` 面(colors/typography/shapes)与本仓 `BugleTheme` 的差异清单;
   哪些颜色/字体缺失、哪些语义不同(如气泡色、surface 色、时间戳色)。
2. 页面主体 + 其 `ui.common.components` 子集的全部 dp/sp 字面量清点(按文件/语义分组),
   给出候选新令牌族(建议 `MessagingConversation*` / `MessagingMessage*`)及数值不变映射。
3. 判定:`ui.common` 里哪些组件应下沉到 `:core:chatui`/`:core:designsystem`(可复用),
   哪些留在 feature 内部(页面私有)。
4. 结论:配色用本仓 `BugleTheme` 还是随参照 `AppTheme` 一并移植;若混合,列出视觉不一致点。
5. detekt/风格:裸 dp 规则、m3 用法(`Scaffold/TopAppBar/AlertDialog/DropdownMenu`)在移植包内
   如何处置(规则豁免 vs 改写)。

## Answer

### 1. 主题:参照没有自有配色/字体可搬

参照 `ui/core/Theme.kt` 只是动态配色壳(`dynamicLight/DarkColorScheme`),typography 用 M3 默认;
本仓 `BugleTheme` 是显式 `LightColors/DarkColors` + `Typography()` 默认。两边字体同源,**不存在
"他们的配色 vs 我们的配色"** —— 差异是**角色语义**:

| 角色 | 参照 | 本仓 |
|---|---|---|
| 入向气泡容器 | `surfaceContainerHigh` | `surfaceVariant`(真差异) |
| 入向选中 | `primary/onPrimary` | `secondaryContainer/onSecondaryContainer`(策略差异) |
| 状态失败文本 | `error` | 无 error 分支(功能缺口) |
| 链接色 | `primary`(`LocalConversationMessageLinkColor`) | 无令牌(功能缺口) |
| 日期分隔 pill | `surfaceContainerHighest/onSurface` | 无组件 |
| 阻塞横幅 | `surfaceContainerHigh/onSurface/errorContainer…` | 无组件 |
| 头像色相 | `participantColorSeed` HSL 调色板 | `ChatAvatar` 仅 MaterialTheme(功能缺口) |

**判定:保留本仓 `BugleTheme`,不搬配色**;上表 4 个功能缺口(失败色/链接色/分隔/头像调色板)
在移植时按角色补齐(仍走 `MaterialTheme`)。

### 2. 令牌清点

页面主体裸字面量 **107 个,全是 `.dp`(零 `.sp`)**;共享组件再加 ~40。约 8 个既有令牌直接覆盖;
**3 个既有令牌要改值**(均被 `DesignTokenContractTest` 的 `current-code` provenance 钉住):

- `MessagingCorner.bubble` 12 → **24**(参照 `ConversationMessage.kt:46`)
- `MessagingCorner.bubbleClustered` 4 → **6**(`ConversationMessage.kt:47,411`)
- `MessagingAvatarSize.bubble` 28 → **32**(`ConversationMessageAvatar.kt:22`)

新增(约 6 个令牌对象 + 若干字段):`MessagingBubble.{bodyPaddingV=16, maxWidth=320.dp,
clusterSpacing=6, galleryGap=6, attachmentCardWidth=220}`、`MessagingTopBar`(高/标题间距/
snooze 图标)、`MessagingMessageSelection`(22/16/16/2)、`MessagingAttachmentRow`、
`MessagingAttachmentCard`、`MessagingAttachmentPreview`、`MessagingBlockedBanner`、
`MessagingSnackbar`。页面私有常量 OK:`sendSimBottomPadding=6`、`0.dp` 测量零值。

### 3. 共享组件落位

- `:core:chatui`:`ContentSurfaceShape` + `ListDetailPaneLocals/Side`(36 行)、
  `WindowInsetsExtensions`(88)、自绘 snackbar host(~80)、`asLtrText`(20)、
  `LoadingIndicatorDelay`(27)、`MediaThumbnail`(307)、`ConversationMessageHighlight`。
- **`ParticipantAvatar` 不逐字移植**:扩展现有 `ChatAvatar`(加 hue-from-seed 调色板与
  fallback 分支,~60 行),避免与既有头像组件重复。
- `:feature:conversation` 内部:`SimAvatar/SimSelectorRow`(310)、vCard 卡片(117)、
  自绘顶栏(250–350)、日期分隔/选择指示(合计 ~150)。
- `:core:designsystem`:只加令牌,不加组件。

### 4. 规则冲突(ADR-0006 / gotcha 7)

参照页面主体引用了 `Scaffold`、`TopAppBar(Defaults/Colors)`、`AlertDialog`、`DropdownMenu(Item)`、
`SnackbarHostState/Visuals/Duration/Result`、`OutlinedTextField`、`TextButton`、`IconButton`、
`Linear/CircularProgressIndicator`、`ExperimentalMaterial3Api`。处理:

1. **Scaffold**:不搬参照骨架,沿用本仓骨架(ADR-0006 已把骨架替换列为"later ticket"),
   只取其 content 体(surface shape / blocked banner / 列表)。
2. **TopAppBar + DropdownMenu**:参照文件本身已高度自定义(772 行);按 ADR 改为自绘顶栏 +
   自绘 overflow 浮层(复用 `MessagingOverlay` 令牌),选择态顶栏同理。
3. **AlertDialog**:改自绘,复用 `MessagingOverlay.cardCorner/cardShadow/cardStroke`。
4. **Snackbar**:自绘 host 放 `:core:chatui`。
5. **IconButton/TextButton**:`clickable` + 48dp 命中区令牌。
6. **进度指示**:自绘条/环。
7. **裸 dp**:页面 107 + 共享 40 必须在落地前令牌化 —— **1:1 复制不可行**。

### 5. 工作量

- 机械令牌提取:~1.5 人日(6–8h 令牌 + 文档 provenance)。
- 判断项(改值令牌 + 视觉角色 + 新令牌对象):~3–4 人日,**含截图金标准重录**(3 个
  `current-code` 令牌改值会动已上线的 chatui 气泡,不是只动新页面)。
- 组件改写(顶栏/日期分隔/选择指示/snackbar/insets/头像扩展):~3 人日。
- **合计 ≈7–8 人日**,约 40% 花在重录金标准上。
- 主要风险:改值令牌必须连同既有调用点一起验证(gotcha 7),等于对**已上线气泡**做一次视觉改版。
