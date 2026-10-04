package dev.bipinnatus.messaging.core.domain

/**
 * 会话列表操作的 **legacy bugle 侧操作缝**(phase-5 U1 引入;S7b L2.3b 完成直连翻转)。
 *
 * ## 演进(过渡态说明)
 *
 * 本缝最初"仓库持编排权、legacy 持事务语义":实现逐行调用旧 `datamodel/action` 的公开
 * 静态入口(正是旧 UI 当年的调用点)。S7b L2.3b 删除旧 Action 框架面,实现翻转为
 * **:core:data 直连**——方法体 = 原 Action 体(事务 + telephony 副作用 + 通知状态机)
 * 的逐行收编,零漂移锚定在原特征测试上:
 *
 *  1. **归档/取消归档**(原 `UpdateConversationArchiveStatusAction.executeAction`):
 *     开事务 → `BugleDatabaseOperations.updateConversationArchiveStatusInTransaction` →
 *     提交。原 action 尾部的 provider 列表/元数据播发腿已随 L2.2 删除——列表 Room Flow
 *     的失效由 `DatabaseWrapper.setWriteListener` 挂的失效桥驱动(BugleApplication 装配)。
 *  2. **删除**(原 `DeleteConversationAction.doBackgroundWork`):查 thread id → 本地删
 *     (`BugleDatabaseOperations.deleteConversation`)→ 静默通知刷新 → telephony 侧删线程
 *     (MmsUtils.deleteThread;thread id 无效走逐消息删兜底)→ 删会话通知渠道。
 *  3. **标记已读**(原 `MarkAsReadAction.executeAction`):telephony 已读回写
 *     (`MmsUtils.updateSmsReadStatus`)→ 本地 READ/SEEN 置 1 → `BugleNotifications.update`
 *     刷通知。
 *  4. **取/建会话**(原 `GetOrCreateConversationAction.executeAction`):sanitize →
 *     recipients → `MmsUtils.getOrCreateThreadId` → `BugleDatabaseOperations
 *     .getOrCreateConversation`(幂等)。
 *  5. **屏蔽/解屏蔽**(原 `UpdateDestinationBlockedAction.executeAction`):
 *     `updateDestination` 全行置位 → 会话联动归档/取消归档;toast 反馈主线程 post
 *     (原 ActionMonitor 主线程回调同形)。
 *
 * ## 线程约定
 *
 * 全部方法 `suspend`;涉及 DB/telephony 的方法内部 `withContext(Dispatchers.IO)`
 * (旧 Action 体在 ActionService 工作线程执行,与引擎 drain 同一调度域;legacy 库经
 * LegacyDatabaseBridge 的 Room SupportSQLiteDatabase 支持多线程访问)。
 */
interface LegacyConversationOperations {

    /** 归档一个会话(原 `UpdateConversationArchiveStatusAction.archiveConversation` 语义)。 */
    suspend fun archiveConversation(conversationId: String)

    /** 取消归档一个会话(同一翻转体的 isArchive=false 分支)。 */
    suspend fun unarchiveConversation(conversationId: String)

    /**
     * 删除一个会话(本地 + telephony + 通知副作用;原
     * `DeleteConversationAction.deleteConversation` 语义)。
     *
     * [cutoffTimestampMillis] 语义照旧:列表删除传**选中时刻的会话 sort_timestamp**
     * (BugleDatabaseOperations.deleteConversation 按它删 `received_timestamp <= ?` 的
     * 消息;全删才删会话行),**不得**自行改传 `Long.MAX_VALUE` 之外的值。
     */
    suspend fun deleteConversation(conversationId: String, cutoffTimestampMillis: Long)

    /**
     * 把一个会话的全部消息标记已读(原 `MarkAsReadAction.markAsRead` 语义:telephony
     * 已读回写 + 本地 READ/SEEN 置 1 + 通知刷新)。
     */
    suspend fun markConversationRead(conversationId: String)

    /**
     * 会话页聚焦(旧 ConversationFragment.setConversationFocus →
     * DataModel.setFocusedConversation)。聚焦会话抑制该会话的新消息通知。
     */
    suspend fun setConversationFocus(conversationId: String)

    /** 离开会话页解除聚焦(旧 onPause unsetFocus)。 */
    suspend fun unsetConversationFocus()

    /**
     * 按收件人取/建会话(S2/U3;原 `GetOrCreateConversationAction.executeAction` 语义:
     * sanitize/threadId/幂等取旧)。threadId 创建失败抛 [IllegalStateException](与旧
     * monitor 失败回调对齐)。
     */
    suspend fun getOrCreateConversation(recipients: List<String>): String

    /**
     * 屏蔽/解除屏蔽一个目的地(S7a P3/P4;原
     * `UpdateDestinationBlockedAction.updateDestinationBlocked` 语义)。[conversationId]
     * 可空(拉黑列表行不携带会话)——空时按目的地反查会话。
     */
    suspend fun setDestinationBlocked(destination: String, blocked: Boolean, conversationId: String?)
}
