# 01 — 参照页依赖面清单(研究)

Type: research
Status: resolved
Blocked by: —

## Question

把 GrapheneOS/Messaging(f245ba61)的 conversation 页面移植进本仓,先要一份精确的
「页面由什么组成、依赖什么、哪些部分是可排除的」清单,作为后续范围/数据缝/令牌票的事实底座。

## Answer

### A. 页面规模(参照仓 `src/com/android/messaging/ui/conversation/`,192 files / 35,699 行)

| 子包 | files / lines | 角色 | 归入移植? |
|---|---|---|---|
| `messages/` | 51 / 10,801 | 列表、气泡行、附件(图/音频/vCard/文件)、文本选择、委托、mapper | **核心** |
| `screen/` | 23 / 4,635 | VM(881)、route、scaffold、content、dialogs、effects、target effects | **核心** |
| `metadata/` | 4 / 1,136 | 顶栏(772)+ 委托 + mapper + state | **核心** |
| `links/` | 3 / 255 | 链接确认对话框 + 委托 | **核心** |
| `attachment/` | 3 / 354 | vCard 卡片内容 + mapper | **核心** |
| `preview/` | 1 / 552 | Compose 预览 fixtures | 可选 |
| `composer/` | 29 / 5,852 | 底栏(输入/发送/SIM/主题/附件预览/录音条) | **排除** |
| `audio/` | 2 / 791 | 录音委托(由 composer 驱动) | 排除 |
| `mediapicker/` | 23 / 5,077 | 相机 + 照片/附件 review 全屏浮层 | 待 05 票(本仓有 `:feature:mediapicker`) |
| `entry/` | 12 / 1,447 | NewChat 屏 + VM + launch store | 外围 |
| `recipientpicker/` | 14 / 2,180 | 新会话收件人选择 | 外围(本仓 `:feature:contactpicker`) |
| `navigation/` | 10 / 672 | Nav3 key/entry/navigator/pane metadata | 外围(本仓会话是 Activity,不是 Nav3 目的地) |
| `addparticipants/` | 6 / 651 | 加人屏(Nav3 目的地) | 外围 |
| `messagedetails/` | 6 / 741 | 消息详情屏(Nav3 目的地) | 外围 |
| `focus/` | 1 / 113 | 通知取消 / 前台焦点 | 核心边缘 |
| `common/` | 1 / 14 | `ConversationScreenDelegate<T>` 委托契约 | **核心** |
| 根 | 2 / 246 | `ConversationActivity.kt` / `ConversationTestTags.kt` | 入口 |

### B. 入口与宿主

`ConversationActivity`(@AndroidEntryPoint,ComponentActivity)→ `enableEdgeToEdge()` →
`setContent { AppTheme { AppNavGraph(...) } }` → Nav3 `entry<ConversationNavKey>` →
`ConversationRoute` → `ConversationScreen(screenModel = hiltViewModel())`。
VM 无 assisted 参数:会话 id 由 `ConversationScreen` 参数传入,`LaunchedEffect` 调
`screenModel.onConversationIdChanged(id, targetMessageId)` 写入 `SavedStateHandle`。

### C. ViewModel / 状态结构(移植的最大件)

- `ConversationViewModel`(881)实现 `internal interface ConversationScreenModel`:
  `effects: Flow<ConversationScreenEffect>`、`navigationEvents`、`archivedConversations`、
  `mediaPickerOverlayUiState`、`scaffoldUiState: StateFlow<ConversationScreenScaffoldUiState>`;
  约 45 个 `on*` 回调;接口 extends `ConversationLinkActions` /
  `ConversationMediaPickerAttachmentActions` / `ConversationMessageSelectionActions`。
- 构造注入 10 个委托 + mapper + `ConversationSimSelectionRepository` + 5 个 domain use case
  (`CanAddMoreConversationParticipants`、`CanAddContact`、`CanPlacePhoneCall`、
  `CreateDefaultSmsRoleRequest`、`ResolveContactAction`)+ `@DefaultDispatcher` + `SavedStateHandle`。
- 状态不是单一 UiState:`composerUiState` 与 `scaffoldUiState` 由各委托 state 流 combine
  (`buildScaffoldUiState`),`scaffoldUiState` 聚合 metadata/messages/composer/selection/dialog。
- 委托契约 `ConversationScreenDelegate<T> { val state; fun bind(scope, conversationIdFlow) }`。
  关键委托:`ConversationMessagesDelegate`(724,窗口化加载 older/newer/newest/target/highlight)、
  `ConversationMessageSelectionDelegate`(614,选择/复制/删除/转发/保存/重发/下载)、
  `ConversationMetadataDelegate`(270,标题/头像/归档/拉黑/删除)、
  `ConversationDraftDelegate`(753,composer 侧)、`ConversationFocusDelegate`(113)、
  `ConversationLinkDelegate`(135)、`ConversationSubscriptionSelectionDelegate`(86)。
- effect:`RequestDefaultSmsRole`、`LaunchAddContactFlow`、`OpenAttachmentPreview`、
  `OpenExternalUri`、`PlacePhoneCall`、`SaveAttachmentsResult`、`ShareMessage`、`ShowMessage`、
  `ShowParticipantContactCard`、`AddParticipantContact`、`NavigateToVCardDetail` 等;
  nav event:`CloseConversation`、`CloseAfterArchive/Unarchive`、`NavigateToMessageDetails`、`ForwardMessage`。

### D. 屏幕组合

`Scaffold(topBar = selectionMode ? ConversationSelectionTopAppBar : ConversationTopAppBar,
bottomBar = ConversationScreenBottomBar, content = ConversationScreenContent)` +
`ConversationScreenOverlays`(dialogs + SIM sheet)。
- 顶栏 `metadata/ui/ConversationTopAppBar.kt`(772):返回、头像、标题/副标题、SIM 选择、
  通话、加人、溢出菜单;选择态顶栏 `ConversationSelectionTopAppBar.kt`(316)。
- 消息列表 `messages/ui/ConversationMessages.kt`:`LazyColumn(reverseLayout = true)`,
  **无 paging 库**,自定义 `ConversationMessagesWindow`;`itemsIndexed(key = messageId)`,
  `animateItem()`;日期分隔按 item 内联(`ColumnWithSeparator`);列表首项是
  `ConversationSendSimIndicator`(回复将走哪张卡);无滚动条;自动滚底 + "新消息" snackbar
  (`ConversationAutoScrollPolicy.kt`)。
- 消息项 `ConversationMessage`(747)+ `ConversationMessageRows`(886):分组(可聚类/连接边),
  群聊显示发送人头像与名字;状态用**文本**(`messageStatusTextResourceId`),不是图标;
  MMS 手动下载体;附件分区(画廊网格/单图/音频行/vCard 行/通用文件行);文本选择宿主;
  YouTube 预览。**长按进入选择模式**,动作走无障碍自定义动作 + 选择态顶栏图标,无浮层。

### E. 底栏缝(排除面)

`screen/ConversationScreen.kt:166-178` 的 `Scaffold(bottomBar = ConversationScreenBottomBar)`:
`isMediaPickerOpen` 或 `READ_ONLY_CONVERSATION` 时提前返回(`ConversationReadOnlyNotice`);
否则 `ConversationComposerSection`(satellite notice + 附件预览 + `ConversationComposeBar`)。
列表与底栏只通过 `Scaffold` 的 `contentPadding`(底 = bottomBar 高)相遇,
`ConversationScreenContent` 用 `VerticalContentPadding` 在 measure 期读取 ——
**替换底栏的接缝就是 `bottomBar` lambda**;替代底栏须自管 IME/safeDrawing inset
(参照底栏自己吃 `imeAwareBottomBarInsets()`)。

### F. 依赖面(页面主体要本仓重新提供的东西)

- 数据:`data.conversation.model.{ConversationId, MessageId, ParticipantId, ArchivedConversation}`、
  draft/metadata/message/attachment 模型族、`ConversationMessagesWindow` 等;
  仓储:`ConversationsRepository`、`ConversationDraftsRepository`、
  `ConversationAttachmentsRepository`、`SubscriptionsRepository`、
  `ConversationSimSelectionRepository`、`AppSettingsRepository`、
  `BlockedParticipantsRepository`、`ConversationVCardMetadataRepository`、
  `SatelliteConnectionsRepository`;`datamodel.data.{MessageData, ConversationMessageData, MessagePartData}`。
- 领域 use case:archive/unarchive、`CheckConversationActionRequirements`、
  `CreateDefaultSmsRoleRequest`、`SendConversationDraft`(+ 异常族)、
  `ResolveConversationDraftSendProtocol`、`ResolveDraftAttachmentsWithinLimit`、
  `CanAddContact/CanAddMoreConversationParticipants/IsConversationRecipientLimitExceeded/
  ResolveContactAction/ResolveConversationId`、`CanPlacePhoneCall`、
  `ResolveAudioDurationMillis`、`DeleteUnlistedConversationChannels`。
- UI 共享面:`ui.core.{AppTheme, CollectEvents, MessagingPreviewTheme}`、
  `ui.common.components.{contentSurfaceShape, safeDrawingContentPadding, imeAwareBottomBarInsets,
  bottomBarInsets, horizontalSafeDrawingInsets, ListDetailPane*, consumeOppositePaneInsets,
  attachment.*, mediapreview.*, participant.{ParticipantAvatar, participantAvatarLabel,
  participantColorSeed}, snackbar.*}`、`ui.subscription.mapper/component.*`、
  `ui.navigation.*`、`ui.photoviewer.model/navigation`、`ui.contact.model.AddContactRequest`。
- 平台:`datamodel.{DataModel, BugleNotifications, MediaScratchFileProvider, MessageTextStats,
  MessagingContentProvider}`、`util.{ContentType, Dates, BuglePrefs, MediaUtil, OsUtil,
  AccessibilityUtil, YouTubeUtil}`、`R`。
- 版本(参照):Kotlin 2.5.0 / AGP 9.5.3 / BOM 2026.12.00 / nav3 1.2.2 / Hilt 2.61 /
  KSP 2.3.15 / minSdk 36 / compileSdk 37.1;无 paging;coil 3.6.3;robolectric 4.18.1。
- 许可:**无 LICENSE 文件**(GitHub API `license=null`)。

### G. 测试形态(参照)

conversation 子树 251 个测试文件;screen 包 40 files / 6,952 行。
`app/src/sharedTest/kotlin/` 提供 `BaseConversationScreenTest`(AndroidComposeRule v2 + mockk
`ConversationScreenModel`)、`BaseConversationViewModelTest`(mockk 全部委托直接 new VM)、
生命周期/dispatcher 工具。无 fake 仓储模块,仓储/usecase 一律 mockk。
参照点:`ConversationScreenScrollBehaviorTest`(415)、`ConversationScreenRouteEffectsTest`(359)、
`ConversationScreenRenderingTest`(335)、`ConversationViewModelUiStateTest`(298)、
`ConversationScreenSelectionModeTest`(236)。
