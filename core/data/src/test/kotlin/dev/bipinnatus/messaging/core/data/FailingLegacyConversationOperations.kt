package dev.bipinnatus.messaging.core.data

import dev.bipinnatus.messaging.core.domain.LegacyConversationOperations

/** 读路径测试的严格哨兵:任何委托写入都说明读测试误触了写路径,直接炸出来。 */
class FailingLegacyConversationOperations : LegacyConversationOperations {
    override suspend fun getOrCreateConversation(recipients: List<String>): String =
        error("unexpected getOrCreateConversation($recipients) in read-path test")

    override suspend fun archiveConversation(conversationId: String) =
        error("unexpected archiveConversation($conversationId) in read-path test")

    override suspend fun unarchiveConversation(conversationId: String) =
        error("unexpected unarchiveConversation($conversationId) in read-path test")

    override suspend fun deleteConversation(conversationId: String, cutoffTimestampMillis: Long) =
        error("unexpected deleteConversation($conversationId, $cutoffTimestampMillis)")

    override suspend fun setConversationFocus(conversationId: String) =
        error("unexpected setConversationFocus($conversationId) in read-path test")

    override suspend fun unsetConversationFocus() =
        error("unexpected unsetConversationFocus() in read-path test")

    override suspend fun markConversationRead(conversationId: String) =
        error("unexpected markConversationRead($conversationId) in read-path test")

    // S7a P3/P4:拉黑委托缝补接口新成员(哨兵语义同上)。
    override suspend fun setDestinationBlocked(
        destination: String,
        blocked: Boolean,
        conversationId: String?,
    ) = error("unexpected setDestinationBlocked($destination, $blocked) in read-path test")
}
