package dev.bipinnatus.messaging.core.data

import dev.bipinnatus.messaging.core.data.di.ConversationUiAccess
import dev.bipinnatus.messaging.core.domain.MessagingNotifier
import dev.bipinnatus.messaging.core.domain.TelephonySmsGateway

/**
 * 读路径测试的写面哨兵(原 FailingLegacyConversationOperations 的 S12 后继):读测试
 * 悄悄写库 = 测试 bug——telephony/通知/UI 缝任何调用即炸(FakeTelephonyGateway 的
 * 写即炸纪律同源)。
 */
internal class FailingWriteTelephonyGateway : TelephonySmsGateway by FakeTelephonyGateway()

internal class FailingMessagingNotifier : MessagingNotifier {
    override suspend fun updateMessages(silent: Boolean, conversationId: String?) =
        error("unexpected updateMessages")

    override suspend fun updateErrors(silent: Boolean) = error("unexpected updateErrors")

    override suspend fun refreshAfterMarkRead(conversationId: String) =
        error("unexpected refreshAfterMarkRead")

    override suspend fun refreshAfterMarkAllSeen() = error("unexpected refreshAfterMarkAllSeen")

    override suspend fun deleteConversationChannel(conversationId: String) =
        error("unexpected deleteConversationChannel")
}

internal class FailingUiReads : ConversationUiAccess.UiReads {
    override fun isFocusedConversation(conversationId: String): Boolean = false

    override fun isNewMessageObservable(conversationId: String): Boolean = false

    override fun broadcastConversationSelfIdChange(conversationId: String, selfId: String?) =
        error("unexpected broadcastConversationSelfIdChange")

    override fun setFocusedConversation(conversationId: String?) =
        error("unexpected setFocusedConversation")

    override fun showDestinationBlockedToast(blocked: Boolean) =
        error("unexpected showDestinationBlockedToast")
}
