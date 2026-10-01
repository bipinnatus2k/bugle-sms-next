/*
 * Phase 6 收敛:引擎终态失败 → 失败通知的委托缝。
 * legacy 锚点:ProcessSentMessageAction.java:319(BugleNotifications.update(false, UPDATE_ERRORS));
 * 实现在 :app(LegacyFailureNotifier),Phase 6 通知移植后换新实现。
 */
package dev.bipinnatus.messaging.core.data.queue

fun interface SendFailureNotifier {
    /** 终态失败(FAILED / FAILED_EMERGENCY_NUMBER / 106 / 107)时回调。 */
    fun onSendFailed(messageId: Long, conversationId: String?, subId: Int)
}
