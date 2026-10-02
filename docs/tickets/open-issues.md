# 存疑 issue 清单(开放中)

## ISSUE-001:失败通知的可观察守卫疑似仍被绕过(2026-10-02 开立)
**状态**:开放(已缓解,未根因)
**现象**:真机上"浏览两条会话后,进入任何其他 conversation 仍会弹出那条陈年失败通知"
——发生在 s4-fix3(列表停在最新标志接线)之后。

**已验证(静态对齐,无破绽)**:
- 触发链与 legacy 一致:进入会话 → markConversationRead → MarkAsReadAction.java:91
  `update(false, UPDATE_ALL)` → 收口 → updateErrors;
- 守卫 = `isNewMessageObservable(conv) = isConversationListScrolledToNewestConversation()
  || isFocusedConversation(conv)`(DataModel.java:144-147);
- flag 写入方全仓唯一:ConversationListData.java:205(legacy,已死)+ 我们 S4-fix3 的
  Compose 列表接线(LazyListState index 0 → onScrolledToNewestChanged → AppNavHost →
  DataModel flag + markAllMessagesAsSeen);
- 焦点时序:VM init 先 setConversationFocus 后 markConversationRead,进入"失败消息所在
  会话"理论上应被聚焦腿抑制。

**缓解(已上线)**:失败系统通知 3 天年龄上限(FAILURE_NOTIFY_MAX_AGE_MS)——陈年失败
不再弹;日常已不受打扰。

**实证诊断(已就位,等下次复现)**:D1 调试页:
- 环境区"列表停在最新: true/false"实时值;
- 通知面"手动触发失败通知检查"按钮。
**定位树**:flag=false → 列表回调断链(查 LazyListState 时序/生命周期,怀疑点:
document task 切换时 LaunchedEffect 重放 false 或派生状态初始 false 先发);
flag=true 仍弹 → 守卫代码路径问题(查 updateErrors 是否在 flag 置位前执行 /
DataModel 实例一致性)。

**关联**:docs/tickets/s4-notifications.md 真机反馈四/五两节;测试数据教训:通知器
测试必须用当前时间戳(1970 会被年龄过滤)。
