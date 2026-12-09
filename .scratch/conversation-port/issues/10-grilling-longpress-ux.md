# 10 — 长按交互与浮层去留(烤问)

Type: grilling
Status: resolved
Blocked by: 01

## Question

两边签名交互不同:

- **参照**:长按消息 = **进入选择模式**(无浮层菜单);动作(复制/删除/详情/下载/转发/
  重发/保存附件/分享)在选择态顶栏图标 + 无障碍自定义动作里;选择态有独立的
  `ConversationSelectionTopAppBar` 与计数。
- **本仓**:u8 票建立的 `ChatBubbleActionOverlay` 浮层(长按弹出,含 6 动作:选择/复制/
  转发/详情/标垃圾/删除)是既有签名交互,`docs/spec/03` 与 u8/u10 都对它立过契约与测试。

整页移植意味着 `ConversationScreen` 不再调用该浮层,`ChatBubbleActionOverlay` 在会话页退役
(可能仍留 :core:chatui 作他用)。请裁定:

- **A(推荐,忠于参照)** 会话页改用**长按进入选择模式**;浮层从会话页退役。
  `MessageActions`/u8 的行为契约(可复制/可转发/可重发/可下载判定)迁移到选择模式的动作
  可用性判定里,不丢功能。
- **B(保留本仓签名)** 移植参照页面但保留浮层:长按弹浮层,浮层里「选择」进入选择模式
  (即把本仓浮层挂到参照消息行上)。
- **C** 双轨:普通长按进选择模式,附件/特殊行保留浮层(参照无此形态)。

同时裁定:标垃圾/标为垃圾(u10)入口在参照形态下放哪(选择态顶栏溢出? 消息详情?)。

## Answer

**用户裁定(2026-12-09):按上游设计** → 选 **A**。

- 会话页长按 = **进入选择模式**,与上游 `conversationMessageInteractionModifier` +
  `ConversationSelectionTopAppBar` + 无障碍自定义动作(`availableMessageActions()`)一致。
- `ChatBubbleActionOverlay`(u8 六动作浮层)从会话页**退役**;保留在 `:core:chatui`
  (不删,其他场景可用,其既有测试/金标准不动)。
- u8 的行为契约不丢,迁到上游形态:
  `canForwardMessage`/`canCopyToClipboard`/`showResend`/`showDownload` 的判定逻辑
  迁进上游 `availableMessageActions()` 的实现(参照已有同类谓词,照搬即可)。
- u10「标为垃圾」入口:上游 `availableMessageActions` 里加一条(仅入向),
  走选择态顶栏/无障碍动作;上游无此动作,需在移植时**补一条**(这是唯一的功能增补,
  不属于"重造轮子")。
- 附件子节点长按:按上游 `ConversationAttachmentActionDispatcher` 的形态处理,
  不再用本仓「子节点转发父级 onLongClick」的补丁(上游已解决该问题)。
