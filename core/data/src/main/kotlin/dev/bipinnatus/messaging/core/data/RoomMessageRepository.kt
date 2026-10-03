package dev.bipinnatus.messaging.core.data

import dev.bipinnatus.messaging.core.data.dao.ConversationDao
import dev.bipinnatus.messaging.core.domain.LegacyMessagingOperations
import dev.bipinnatus.messaging.core.domain.MessageRepository
import dev.bipinnatus.messaging.core.domain.OutgoingMessage
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/**
 * [MessageRepository] 的 Room+委托实现(phase-5 U2)。
 *
 * 发送 = **零漂移委托**:[LegacyMessagingOperations.sendMessage] → 旧
 * `InsertNewMessageAction.insertNewMessage(subId, recipients, text, subject)`
 * (InsertNewMessageAction.java:69-75;Action 体做 SMS/MMS 分流、双库事务、
 * 队列扳机——W1b §6.1 锁定)。收件人 = 参与者表的规范化目的地
 * ([ConversationDao.observeParticipantDestinations],与旧
 * getOrCreateConversation/Insert 的 recipients 串同源),逗号连接与旧 UI 相同。
 *
 * 草稿 = WriteDraftMessageAction(WaitingForWrite? 不——旧 UI 退出会话页即写,
 * ConversationFragment.java onExit;本类在 VM 生命周期边缘触发)。空文本按旧 CLEAR
 * 语义清除草稿(适配层组装空 MessageData,落库侧清除)。
 */
class RoomMessageRepository(
    private val dao: ConversationDao,
    private val legacy: LegacyMessagingOperations,
) : MessageRepository {

    override suspend fun sendMessage(message: OutgoingMessage) {
        val destinations = dao.observeParticipantDestinations(message.conversationId).first()
        val recipients = destinations.joinToString(separator = ",")
        legacy.sendMessage(message, recipients)
    }

    override suspend fun saveDraft(conversationId: String, text: String) {
        legacy.saveDraft(conversationId, text)
    }

    override suspend fun deleteMessage(messageId: String) {
        legacy.deleteMessage(messageId)
    }

    override suspend fun resendMessage(messageId: String) {
        legacy.resendMessage(messageId)
    }

    override suspend fun redownloadMms(messageId: String) {
        legacy.redownloadMms(messageId)
    }
}
