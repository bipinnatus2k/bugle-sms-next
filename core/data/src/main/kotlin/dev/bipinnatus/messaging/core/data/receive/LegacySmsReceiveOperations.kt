package dev.bipinnatus.messaging.core.data.receive

/**
 * SMS 接收链的 **:app 侧残余缝**(S6/C4 收窄后的形态)。C4 起接收落库事务
 * (thread 解析/blocked/会话 get-or-create/参与者/消息+parts/元数据刷新/auto-switch)
 * 已由 [ReceiveSmsUseCase] 经 [dev.bipinnatus.messaging.core.data.sync.
 * SyncConversationOrchestrator] + Room 事务自持,本接口只剩两件**无法迁出 :app 的
 * UI/通知面**(通知状态机按票面"刻意不做"归 legacy):
 *
 *  1. [notifyReceiveHandled] = 旧 ReceiveSmsMessageAction.java:174-178 的通知三连
 *     (`BugleNotifications.update(false, conversationId, UPDATE_ALL)` →
 *     `MessagingContentProvider.notifyMessagesChanged` → `notifyPartsChanged`;主/secondary
 *     user 都走,顺序照旧);
 *  2. [toastMessageReceived] = 旧 BugleActionToasts.onMessageReceived(
 *     ReceiveSmsMessageAction 事务尾 :158-159;仅无障碍触摸探索开启时出 toast,判定与
 *     文案组装留在 :app 实现)。
 *
 * 焦点/可观察读点与 self id 广播不在本接口——它们归
 * [dev.bipinnatus.messaging.core.data.di.ConversationUiReadAccess] 读缝与
 * [dev.bipinnatus.messaging.core.data.di.ConversationSelfIdNotifierAccess] 通告缝(S14/T14.5
 * 拆缝;SMS/MMS 两条接收链共用);isSecondaryUser 判定已下沉 :core:data(UserManager
 * .isSystemUser,C3 同款)。
 *
 * 线程约定:全部方法在调用方(legacy ActionService 工作线程 / 测试 worker)上同步执行。
 */
interface LegacySmsReceiveOperations {

    /**
     * 接收完成的通知面(旧 ReceiveSmsMessageAction.java:174-178,主/secondary user 都走):
     * 先通知后 provider 播发,顺序照旧。
     */
    fun notifyReceiveHandled(conversationId: String)

    /**
     * 接收 toast(旧 BugleActionToasts.onMessageReceived,BugleActionToasts.java:84-100):
     * 实现内判定 AccessibilityUtil.isTouchExplorationEnabled + DataModel.isFocusedConversation,
     * 命中才以 incoming_message_announcement 文案出 toast。发送方显示名/正文由用例按刷新后
     * 的参与者行与消息正文给出(等价旧 ParticipantData.getDisplayName(false) +
     * MessageData.getMessageText 的读点)。
     */
    fun toastMessageReceived(conversationId: String, senderDisplayName: String?, messageText: String)
}
