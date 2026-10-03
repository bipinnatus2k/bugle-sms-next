package dev.bipinnatus.messaging.core.domain

/**
 * 会话列表操作的 **legacy bugle 侧委托缝**(phase-5 U1;与 Y4 的
 * `:core:data` `LegacySmsReceiveOperations` 同款适配器模式——用例/仓库持编排权,事务与
 * 副作用原样留在旧栈,保证绞杀期零漂移)。
 *
 * ## 为什么需要这个缝(过渡态,Phase 7 收尾时撤除)
 *
 * `:core:domain` 是纯 JVM 模块,编译上不可见 :app 的 legacy 类(依赖方向恒为
 * `:app → :core:*`),而四个列表写操作的事务/通知语义**只存在于 legacy 代码里**:
 *
 *  1. **归档/取消归档**:`UpdateConversationArchiveStatusAction.executeAction` 是
 *     "开事务 → `BugleDatabaseOperations.updateConversationArchiveStatusInTransaction`
 *     (UpdateConversationArchiveStatusAction.java:63-64)→ 提交 →
 *     `notifyConversationListChanged` + `notifyConversationMetadataChanged`"(:70-71)
 *     ——列表 Room Flow 靠这个 provider 通知之外的旧链路以外的**表提交**即可感知(Room
 *     InvalidationTracker),但**元数据通知**与旧 UI 的一致性依赖原样保留;
 *  2. **删除**:`DeleteConversationAction.doBackgroundWork` 是"查 thread id → 本地删
 *     (`BugleDatabaseOperations.deleteConversation`,BugleDatabaseOperations.java:431-492)→
 *     静默通知/列表通知/小部件播发 → **telephony 侧删线程**(MmsUtils.deleteThread,
 *     DeleteConversationAction.java:107-121)→ 删通知渠道"——telephony 删除与通知/小部件
 *     副作用是行为等价的硬锚,不可丢;
 *  3. **标记已读**:`MarkAsReadAction.executeAction` 是"telephony 已读回写
 *     (`MmsUtils.updateSmsReadStatus`,MarkAsReadAction.java:64-67)→ 本地
 *     READ/SEEN 置 1 的 UPDATE(:70-88)→ `BugleNotifications.update` 刷通知"(:89-91)。
 *
 * 用 1:1 复刻(等价实现)上述语义 = 重写三套事务 + telephony 副作用 + 通知状态机,漂移面
 * 过大;故按票面选择**优先委托**:本接口的 :app 实现逐行调用旧 Action 的公开静态入口
 * (正是旧 UI 当年的调用点),仓库只持有编排权。**这是过渡态**——Phase 7 DB 写路径统一时,
 * 本接口连同 :app 适配器一起撤除,`ConversationRepository` 换 Room 直写实现。
 *
 * ## 线程约定
 *
 * 实现委托的是旧 Action 的**入队**入口(`Action.start()`,与旧 UI 同一调用形态:
 * AbstractConversationListActivity.java:135/153-155 都在主线程直接调),返回时动作已入
 * ActionService 队列、实际事务在工作线程执行——调用方线程安全,无需调度器翻转。重事务
 * 的 `Assert.isNotMainThread()` 纪律由被委托的 legacy 方法自身维持。
 */
interface LegacyConversationOperations {

    /**
     * 归档一个会话。委托旧 `UpdateConversationArchiveStatusAction.archiveConversation`
     * (UpdateConversationArchiveStatusAction.java:33-37):入队 isArchive=true 的 action,
     * 事务体内 `updateConversationArchiveStatusInTransaction`(:56-72)。
     */
    fun archiveConversation(conversationId: String)

    /**
     * 取消归档一个会话。委托旧 `UpdateConversationArchiveStatusAction.unarchiveConversation`
     * (UpdateConversationArchiveStatusAction.java:39-43):同一 action 的 isArchive=false 分支。
     */
    fun unarchiveConversation(conversationId: String)

    /**
     * 删除一个会话(本地 + telephony + 通知/小部件副作用)。
     *
     * 委托旧 `DeleteConversationAction.deleteConversation`(DeleteConversationAction.java:52-56)。
     * [cutoffTimestampMillis] 语义照旧:列表删除传**选中时刻的会话 sort_timestamp**
     * (AbstractConversationListActivity.java:134-137 传 `conversation.timestamp`;
     * BugleDatabaseOperations.deleteConversation 按它删 `received_timestamp <= ?` 的消息,
     * :439-462;全删才删会话行,:481-486),**不得**自行改传 `Long.MAX_VALUE` 之外的值。
     */
    fun deleteConversation(conversationId: String, cutoffTimestampMillis: Long)

    /**
     * 把一个会话的全部消息标记已读。委托旧 `MarkAsReadAction.markAsRead`
     * (MarkAsReadAction.java:47-50):telephony 已读回写 + 本地 READ/SEEN 置 1
     * (:57-88)+ 通知刷新(:89-91)。
     */
    fun markConversationRead(conversationId: String)

    /**
     * 会话页聚焦(旧 ConversationFragment.setConversationFocus:726-729 →
     * ConversationData.setFocus:474-476 → DataModel.setFocusedConversation)。
     * 聚焦会话抑制该会话的新消息通知(旧 BugleNotifications 聚焦检查)。
     */
    fun setConversationFocus(conversationId: String)

    /** 离开会话页解除聚焦(旧 onPause unsetFocus:973 → :481-483)。 */
    fun unsetConversationFocus()

    /**
     * 按收件人取/建会话(S2/U3):委托旧 `GetOrCreateConversationAction
     * .getOrCreateConversation(participants, null, listener)`(同名静态,
     * GetOrCreateConversationAction.java:57-66),挂起桥接监听器结果。
     * sanitize/threadId/幂等取旧全在 action 体内,零漂移。
     */
    suspend fun getOrCreateConversation(recipients: List<String>): String

    /**
     * 屏蔽/解除屏蔽一个目的地(S7a P3/P4)。委托旧
     * `UpdateDestinationBlockedAction.updateDestinationBlocked(destination, blocked,
     * conversationId, listener)`(UpdateDestinationBlockedAction.java:80-90):action 体 =
     * `BugleDatabaseOperations.updateDestination`( participants 全行 blocked 置位,
     * :112)→ 会话联动归档/取消归档(:117-121)→ participants 通知(:123)。
     * [conversationId] 可空(拉黑列表行不携带会话,旧 BlockedParticipants Fragment 的
     * unblock 即 null,ParticipantListItemData.java:90-94)——空时 action 体按目的地
     * 反查会话(:120-123);toast 反馈走旧 BugleActionToasts 监听器(与旧 UI 同形)。
     */
    fun setDestinationBlocked(destination: String, blocked: Boolean, conversationId: String?)
}
