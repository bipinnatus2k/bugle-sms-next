# 19 — P3 screen 组件接回(任务)

Type: task
Status: resolved
Blocked by: —

## Question

把上游 `screen/` 里不依赖 composer/mediapicker/navigation 的组件接回编译面,
为壳层(Scaffold + 本仓底栏 slot + VM)做最后一步准备。

## Answer(2026-12-10)

### 已接回(编译绿)

- `ConversationScreenContent.kt` + `ConversationScreenContentPreviewSupport.kt`
  (消息列表主体 + 加载/空态/背景;预览支撑)。
- `ConversationSelectionTopAppBar.kt`(选择态顶栏)。
- `ConversationBlockedBanner.kt`(阻塞横幅)。
- `ConversationTargetMessageEffects.kt`(跳转锚/高亮结束)。
- `ConversationAutoScrollPolicy.kt`(自动滚底策略)。
- `ConversationAttachmentEffects.kt`(附件预览 effect;新增
  `openAttachmentPreview` 兼容实现:ACTION_VIEW + GRANT_READ,保留
  `isMessageAttachmentUri` 守卫,替代 legacy `UIIntents`)。
- `PickContactsContract.kt`、`ConversationDetailPlaceholder.kt`、`AudioRecordingStartMode.kt`。

### 仍 park(等 seam 一并接)

- `ConversationScreen.kt`(Scaffold 壳,要换底栏 slot、去 mediapicker/SIM/read-only)。
- `ConversationScreenEffects.kt`(26 处错误:UIIntents/showContactCard/launchAddContact/
  MediaUtil/BuglePrefs/ConversationScreenModel —— 依赖壳的 VM 回调面)。
- `ConversationScreenDialogs.kt`(依赖 `ConversationScreenModel` 与列表删除对话框)。
- `ConversationScreenRoute.kt`(Nav3/mediapicker/lifecycle;由本仓 Activity 桥替代)。
- `ConversationViewModel.kt`(881 行,composer/mediapicker/audio/SIM 委托要裁)。
- `ConversationSimSheetState.kt`(SIM 排除面)。

### 验证

`:feature:conversation:compileDebugKotlin` **BUILD SUCCESSFUL**。

### 下一步

1. 写 lean VM(消息/元数据/选择态委托 + 本仓 composer 状态:draft/attachments/SIM/
   sendAllowed/send)。
2. 写壳 `PortConversationScreen`:Scaffold(topBar=上游顶栏, bottomBar=本仓
   `ChatComposerBar` slot, content=`ConversationScreenContent`),裁掉 mediapicker/SIM。
3. 适配 Effects/Dialogs 到壳的回调面。
4. `:app` `ConversationScreenBindings` 换新 VM/屏幕 + `PortAppContext.initialize`。
