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

## ISSUE-003:锁屏前收到短信,解锁后通知只显示数字不显示内容(2026-10-07 开立)
**状态**:待取证(依赖 T11.4 环形日志;不盲修)
**现象**(用户真机批注,S10 后):开机解锁前收到短信,解锁后通知不显示该条的
MessagingStyle 内容,而是只显示未读数字(汇总形态)。
**候选根因**(未验证,按可能性排序):
- Direct Boot/设备锁定态下 `unlockdForRequiredCryptoClass` 前的 notify 被+
  系统降级为摘要(锁屏 publicVersion 语义);
- 解锁前接收链的同步导入时序:telephony 推送行 → modern sync 导入发生在解锁后,
  通知重建(runAtStartup/接收触发)与解锁竞态,重建时 unreadMessages 查询的
  read/seen 值尚未被接收链落定 → 只剩后续汇总路径触发;
- legacy BugleNotifications 与现代 rebuild 的双写时序(T11.5 后遗留面收窄,需复测)。
**取证路径**:T11.4 环形日志(NOTIFY tag 的 rebuild 行 + unread 计数)复现
"开机→锁屏收短信→解锁"三步,比对 rebuild 时刻的行集。
**缓解已上线**:T11.5 的启动按未读重建覆盖"进程死亡/重启后未读通知恢复"的主干
(解锁前场景仍待取证)。
