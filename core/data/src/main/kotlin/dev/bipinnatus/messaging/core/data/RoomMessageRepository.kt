package dev.bipinnatus.messaging.core.data

import dev.bipinnatus.messaging.core.data.dao.ConversationDao
import dev.bipinnatus.messaging.core.data.sync.SyncConversationOrchestrator
import dev.bipinnatus.messaging.core.domain.LegacyMessagingOperations
import dev.bipinnatus.messaging.core.domain.MessagingNotifier
import dev.bipinnatus.messaging.core.domain.MessageRepository
import dev.bipinnatus.messaging.core.domain.OutgoingMessage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/**
 * [MessageRepository] 的 Room+委托实现(phase-5 U2;S9/T3.2 起生命周期族核心直写)。
 *
 * 发送 = **零漂移委托**:[LegacyMessagingOperations.sendMessage] → 旧
 * `InsertNewMessageAction.insertNewMessage(subId, recipients, text, subject)`
 * (InsertNewMessageAction.java:69-75;Action 体做 SMS/MMS 分流、双库事务、
 * 队列扳机——W1b §6.1 锁定;T3.3 翻转)。收件人 = 参与者表的规范化目的地
 * ([ConversationDao.observeParticipantDestinations],与旧
 * getOrCreateConversation/Insert 的 recipients 串同源),逗号连接与旧 UI 相同。
 *
 * 草稿 = WriteDraftMessageAction(旧 UI 退出会话页即写,ConversationFragment.java
 * onExit;本类在 VM 生命周期边缘触发)。空文本按旧 CLEAR 语义清除草稿;T3.3 翻转。
 *
 * **生命周期族(S9/T3.2 起核心直写)**:删除(本地事务删 + telephony 删)/重发/
 * 重下载([SyncConversationOrchestrator],元数据与空会话机械同体);队列扳机经
 * [queuePoke](默认短信应用门 + QueueEngineAccess,与旧 queueActions 同位);
 * 重下载的通知刷新 = messages + errors 两面重建(旧 BugleNotifications.update
 * (false, UPDATE_ALL) 的 core 侧等价,成功失败都刷以清 heads-up)。
 */
class RoomMessageRepository(
    private val dao: ConversationDao,
    private val legacy: LegacyMessagingOperations,
    private val ops: SyncConversationOrchestrator,
    private val notifier: MessagingNotifier,
    private val queuePoke: (Int) -> Unit,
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
        withContext(Dispatchers.IO) {
            // S9/T3.2:核心直写(本地事务删 + telephony 删);IO 调度域保持(旧
            // ActionService 工作线程语义)。
            ops.deleteMessage(messageId.toLongOrNull() ?: return@withContext)
        }
    }

    override suspend fun resendMessage(messageId: String) {
        withContext(Dispatchers.IO) {
            val id = messageId.toLongOrNull() ?: return@withContext
            val subId = ops.resendMessage(id) ?: return@withContext
            queuePoke(subId)
        }
    }

    override suspend fun redownloadMms(messageId: String) {
        withContext(Dispatchers.IO) {
            val subId = messageId.toLongOrNull()?.let { ops.redownloadMms(it) }
            if (subId != null) {
                queuePoke(subId)
            }
            // 成功失败/行缺失都刷(旧 :535-538:清 heads-up 通知,无条件)。
            notifier.updateMessages(silent = false)
            notifier.updateErrors(silent = false)
        }
    }
}
