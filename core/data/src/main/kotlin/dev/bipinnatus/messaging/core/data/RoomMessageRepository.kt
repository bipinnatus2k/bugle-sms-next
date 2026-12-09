package dev.bipinnatus.messaging.core.data

import dev.bipinnatus.messaging.core.data.dao.ConversationDao
import dev.bipinnatus.messaging.core.data.sync.SyncConversationOrchestrator
import dev.bipinnatus.messaging.core.domain.MessagingNotifier
import dev.bipinnatus.messaging.core.domain.MessageRepository
import dev.bipinnatus.messaging.core.domain.OutgoingMessage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * [MessageRepository] 的 Room 实现(phase-5 U2 委托起步;S9/T3.2 生命周期族、T3.3
 * 发送+草稿族全部核心直写——五方法零 legacy 委托,ADR-0001 绞杀写路径收官面)。
 *
 * 发送(S9/T3.3):[SyncConversationOrchestrator.sendMessage] 全链(SMS broadcast/单发
 * 分流、MMS 占位、清草稿三态、telephony 行经 gateway)+ [queuePoke](默认短信应用门 +
 * QueueEngineAccess,旧 queueActions 同位)。收件人 = 参与者表的规范化目的地
 * ([ConversationDao.observeParticipantDestinations] 不再需要——会话参与者在编排器内
 * 直读,与旧 getRecipientsForConversation 同源)。
 *
 * 草稿(S9/T3.3):[SyncConversationOrchestrator.writeDraft](空文本 = 旧 CLEAR 语义,
 * 草稿 snippet/preview + current_self_id 刷新同体)。
 *
 * 生命周期(S9/T3.2):删除(本地事务删 + telephony 删)/重发/重下载;重下载的通知刷新
 * = messages + errors 两面重建(旧 BugleNotifications.update(false, UPDATE_ALL) 的
 * core 侧等价,成功失败都刷以清 heads-up)。
 */
class RoomMessageRepository(
    private val ops: SyncConversationOrchestrator,
    private val dao: ConversationDao,
    private val notifier: MessagingNotifier,
    private val queuePoke: (Int) -> Unit,
) : MessageRepository {

    override suspend fun sendMessage(message: OutgoingMessage) {
        withContext(Dispatchers.IO) {
            // S9/T3.3:发送链核心直写;IO 调度域保持(旧 ActionService 工作线程语义)。
            val conversationId = message.conversationId.toLongOrNull() ?: return@withContext
            val subId = ops.sendMessage(
                conversationId = conversationId,
                body = message.body,
                subject = message.subject,
                attachments = message.attachments,
                requestedSubId = message.subId,
                forceMms = message.forceMms,
            ) ?: return@withContext
            queuePoke(subId)
        }
    }

    override suspend fun sendMessageToRecipients(
        recipientsJoined: String,
        body: String,
        subject: String?,
        subId: Int,
    ) {
        withContext(Dispatchers.IO) {
            // S16/D2:与 sendMessage/resend/redownload 同型——poke 编排器实际返回的
            // subId(不是入参;编排器会解析 self,返回的是消息行真正所属的 lane)。
            val dispatchedSubId = ops.sendMessageToRecipients(recipientsJoined, body, subject, subId)
                ?: return@withContext
            queuePoke(dispatchedSubId)
        }
    }

    override suspend fun saveDraft(conversationId: String, text: String) {
        withContext(Dispatchers.IO) {
            val id = conversationId.toLongOrNull() ?: return@withContext
            ops.writeDraft(id, text)
        }
    }

    override suspend fun deleteMessage(messageId: String) {
        withContext(Dispatchers.IO) {
            // S9/T3.2:核心直写(本地事务删 + telephony 删);IO 调度域保持。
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

    /**
     * 会话页移植 13 票:消息行位点查(0 = 最新)。
     *
     * 先点查该消息的序键 `(received_timestamp, _id)`,再 COUNT 比它更新的行数——
     * 两条查询与分页流同谓词(非草稿 + 垃圾/分析排除)、同一条全序,替代
     * `readMessageStreamOrder` 的全量快照。
     */
    override suspend fun messageStreamIndex(
        conversationId: String,
        messageId: String,
    ): Int? {
        val conversationRowId = conversationId.toLongOrNull() ?: return null
        val messageRowId = messageId.toLongOrNull() ?: return null

        return withContext(Dispatchers.IO) {
            val position = dao.readMessageStreamOrderRow(conversationRowId, messageRowId)
                ?: return@withContext null
            dao.countNewerMessageRows(
                conversationId = conversationRowId,
                timestamp = position.receivedTimestamp ?: 0L,
                messageRowId = position.messageId,
            )
        }
    }
}
