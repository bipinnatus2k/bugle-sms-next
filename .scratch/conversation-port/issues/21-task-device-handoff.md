# 21 — 真机测试交接:移植会话页(任务)

Type: task
Status: resolved
Blocked by: —

## Question

移植会话页已接线进 `:app`(`PortConversationScreenEntry` + 本仓底栏 slot),构建与
静态门禁通过;交接真机验证清单与已知缺口。

## Answer(2026-12-10)

### 构建

- 分支:`ticket/conversation-port`(base `dev` a77cc3b9)。
- APK:`app/build/outputs/apk/debug/app-debug.apk`(`:app:assembleDebug`)。
- 门禁:`:feature:conversation:test` + `:core:data:test` 绿;detekt 仓储 gate 为 **plain
  `detekt`**(见 app/build.gradle 注释,baseline 只对普通任务生效):
  `:feature:conversation:detekt` / `:app:detekt` 绿(baseline 已按约定重生成);
  `detektDebug` 是未接 baseline 的变体任务,不作为 gate。`:app:compileDebugKotlin` 绿。
- 回退面:旧 `ConversationScreen.kt`/`ConversationViewModel.kt`/旧测试仍保留(未删除),
  `ConversationScreenBindings` 已切到新入口;需回退时改回旧 `ConversationScreen` 调用即可。

### 接线面

- `ConversationActivity` → `bindConversationScreen` → `PortConversationScreenEntry`。
- VM:`PortConversationViewModel`(messages/metadata/selection 三委托 + 本仓 composer)。
- 数据:`ConversationsRepositoryAdapter` → `:core:domain`(窗口读 `observeMessagesWindow`
  + 元数据四流 + 动作直传)。
- 底栏:`PortComposerSlot`(`:app` 实现:`ChatComposerBar` + `MediaPickerPanelSlot`)。
- 上下文:`BugleApplication.onCreate` → `initializeConversationPort(this)`。

### 真机测试清单

1. 打开既有会话:消息列表(气泡/分组/日期分隔/发送 SIM 注记)渲染、自动滚底。
2. 向上滚动加载更早消息;从搜索跳转锚定消息(高亮)。
3. 长按消息 → 选择模式;选择态顶栏:复制/删除/转发/详情/下载/重发/保存附件。
4. 底栏:输入/发送 SMS;纯附件发送(图/视频/文件);草稿退出保存与重进恢复。
5. 附件面板:相册选择/取消;相机(本仓 mediapicker);音频录制(本仓)。
6. 双卡:SIM 选择器(自动/各卡);发送走所选卡。
7. 顶栏:返回、标题点击(People&Options)、通话、加人(见缺口)、归档/撤销、删除会话。
8. 附件渲染:图片点击(photoviewer)、音频行播放、vCard 行、文件行、MMS 手动下载/重发。
9. 阻塞会话:横幅 + 解除阻塞。
10. 新建会话:选人屏 → 就地切换会话页;转发到新会话(文本部分)。
11. 旋转/进程重建:窗口状态恢复;返回行为(选择态先退选择)。

### 已知缺口(非阻断,后续票)

- **转发/消息详情导航**:选择态「转发」「详情」动作发 nav event,但壳当前忽略
  (上游是独立目的地;本仓需接 `ConversationIntents.startForward`/详情屏)。
- **加人屏**:顶栏加人入口 no-op(参照 `addparticipants` 未移植)。
- **联系人卡浮层/添加联系人**:消息头像点击、AddContact effect 未接。
- **链接确认**:URL 直接 ACTION_VIEW(上游 `LinkOpeningMode` 确认框未接)。
- **vCard 详情**:vCard 行渲染为占位卡,详情屏/数据面未移植。
- **附件草稿种子**:intent 携带的附件(转发/分享)目前只带文本,VM assisted 参数未扩。
- **置顶/未读/self 切换**:适配器显式降级(置顶 false、未读 no-op、self 切换 no-op)。
- **主题字段/音频录制条/卫星提示**:属上游 composer 面,随底栏排除。
- **窗口首载性能**:第二条读路径,需真机看首屏耗时(`ConvEntryPerf` 可复用)。

### 设备验证通过后(P7)

- 删除旧 `ConversationScreen.kt`/`ConversationViewModel.kt`/`ConversationRows.kt`/
  `MessageActions.kt`/旧测试与旧 `MediaPickerPanelSlot` 装配(保留本仓底栏 slot 实现)。
- 补移植 VM/壳的单测(Robolectric)与截图轨。
- 上游同步策略:以 `f245ba61` 为基线重放 diff。
