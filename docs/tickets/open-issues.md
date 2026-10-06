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

**缓解(2026-10-04 起手动禁用)**:失败系统通知 3 天年龄上限(FAILURE_NOTIFY_MAX_AGE_MS,
常量仍在 MessagingNotifierImpl.kt:359)——过滤逻辑由用户在 ISSUE-001 排障期手动注释
(e9164148 注释,处置记录 f2c06903:自用排障需看到任意年龄的失败通知,属刻意决定)。
**当前陈年失败通知会正常弹出,日常可能受打扰**;根因定位后恢复(指引:
MessagingNotifierImpl.kt:101-105,取消两行注释)。本条原措辞"已上线"与该禁用失同步,
以本段为准。

**实证诊断(已就位,等下次复现)**:D1 调试页:
- 环境区"列表停在最新: true/false"实时值;
- 通知面"手动触发失败通知检查"按钮。
**定位树**:flag=false → 列表回调断链(查 LazyListState 时序/生命周期,怀疑点:
document task 切换时 LaunchedEffect 重放 false 或派生状态初始 false 先发);
flag=true 仍弹 → 守卫代码路径问题(查 updateErrors 是否在 flag 置位前执行 /
DataModel 实例一致性)。

**关联**:docs/tickets/s4-notifications.md 真机反馈四/五两节;测试数据教训:通知器
测试必须用当前时间戳(1970 会被年龄过滤)。

## ISSUE-002:统一语言命名违规暂缓(2026-10-06 开立,用户裁决)
**状态**:暂缓(不排期;CONTEXT.md 纪律基准不动)
**事实**:2026-10-06 架构评审核实两处 CONTEXT.md _Avoid_ 违规:
- domain 心脏使用 "Attachment" 词根:MessageAttachment(core/domain Message.kt:54)、
  OutgoingAttachment(MessageRepository.kt:58);data 层 AttachmentPartRow
  (ConversationDao.kt:188)属"附件类部件"语义,视作合规;
- "simCountryForSub" 使用 SIM 词根(core/data + core/mms-protocol 共 6 文件 18 处)。
**裁决**:代码命名暂不改(改名亦有语义代价——CONTEXT.md 对 Part 的定义本身含
"或一个附件",附件作为类别词合法,争议仅在类型命名);待后续触碰相邻文件时顺手收敛。
PduFacade 内局部变量属 PDU 协议层词汇,豁免。
