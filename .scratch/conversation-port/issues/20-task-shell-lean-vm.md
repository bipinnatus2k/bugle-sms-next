# 20 — P4 壳 + lean VM + public 入口(任务)

Type: task
Status: resolved
Blocked by: —

## Question

把上游壳层与本仓底栏缝接起来:一个可被 `:app` 调用的会话页(Scaffold + 上游
Content/顶栏 + 本仓 composer slot),数据面复用已接回的三处委托,不移植
composer/mediapicker/audio/SIM 委托。

## Answer(2026-12-10)

### 落地

- `PortConversationScreenModel`:三处委托读态(scaffold/messages/metadata/selection)+
  简化的底栏状态(text/attachments/sims/selectedSubId/sendAllowed)+ 动作面;
  `PortComposerSlot` 参数**只用公开基础类型**(uri/contentType、subId/label),
  内部模型不跨模块外泄。
- `PortConversationViewModel`(`@HiltViewModel(assistedFactory)`):
  - 三处委托 `bind(viewModelScope, conversationIdFlow)`;`focusMessageId` →
    `startAtMessage`。
  - 底栏全部走本仓域:`observeDraft`(userEdited 守卫)/`sendMessage`/`saveDraft`/
    `markConversationRead`/`observeActiveSelfSubscriptions`/`DefaultSmsAppGate`。
  - `scaffoldUiState` = metadata/messages/selection/delete-confirm/composer 五流组合;
    can* 可见性从 metadata 推导(group/call/add-contact/archive/delete/blocked)。
  - 上/后台:刷新 sendAllowed + 标已读;退后台存草稿(空文本 = 清草稿)。
- `PortConversationScreen`:Scaffold(topBar=上游 `ConversationTopAppBar`/
  `ConversationSelectionTopAppBar`,bottomBar=slot,content=上游
  `ConversationScreenContent`)+ 文本选择宿主 + BackHandler(选择态)+ 删除确认对话框;
  effect 处理(URL/dial/share/附件预览/保存结果 snackbar);mediapicker/SIM/read-only 不移植。
- `PortConversationScreenEntry`:**public 入口**(仅 String/lambda/公开 slot 类型),
  组合内 `hiltViewModel` 携 assisted 参数解析 VM。
- 依赖:feature 模块加 `hilt-navigation-compose`(组合内 hiltViewModel)。

### 验证

`:feature:conversation:compileDebugKotlin` **BUILD SUCCESSFUL**。

### 下一步(`:app` 接线)

1. `ConversationScreenBindings` 改调 `PortConversationScreenEntry`,实现 `PortComposerSlot`
   (本仓 `ChatComposerBar` + `MediaPickerPanelSlot` + `ComposerPanelExpansion`;
   旧屏的 composer 装配搬到 slot)。
2. `BugleApplication` 调 `PortAppContext.initialize(this)`。
3. `:app:compileDebugKotlin` / `assembleDebug` 门禁。
4. P7:删旧屏/旧 VM/旧测试 + detekt baseline + ADR(来源/许可)。
