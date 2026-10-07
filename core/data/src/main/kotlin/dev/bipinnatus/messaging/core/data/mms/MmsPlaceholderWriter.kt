package dev.bipinnatus.messaging.core.data.mms

import android.content.Context
import androidx.room.withTransaction
import dev.bipinnatus.messaging.core.data.BugleDatabase
import dev.bipinnatus.messaging.core.data.dao.SyncDao
import dev.bipinnatus.messaging.core.data.di.ConversationUiAccess
import dev.bipinnatus.messaging.core.data.entity.MessageEntity
import dev.bipinnatus.messaging.core.data.entity.PartEntity
import dev.bipinnatus.messaging.core.data.sync.SyncConversationOrchestrator
import dev.bipinnatus.messaging.core.data.sync.SyncParticipant
import dev.bipinnatus.messaging.core.domain.MessageState
import dev.bipinnatus.messaging.core.domain.Protocol
import dev.bipinnatus.messaging.core.domain.TelephonySmsGateway

/**
 * MMS 接收侧的 bugle 落库写面(S12;旧 LegacyMmsOperationsImpl 的 DB 半边下沉,接口
 * KDoc 原承诺"DB 写路径统一时撤除"的兑现载体):
 *
 *  - [insertPlaceholder] = 旧 ReceiveMmsMessageAction.executeAction :82-148 的占位行事务
 *    (参与者两行 → createMmsMessage(104/101)→ insertNewMessageInTransaction → manual
 *    分支的会话元数据 + toast 载荷);
 *  - [settleDownloadFailure] = 旧 ProcessDownloadedMmsAction 失败收尾的 DB 腿(:356-360
 *    的 toast 读面 + :530-533 的会话元数据刷新)。
 *
 * 分工与 [MmsReceiveFinalizer] 同款:telephony/媒体/偏好面(载荷组装,经
 * [LegacyMmsOperations])与 UI 收尾(toast/通知,资源在 :app)留在 :app 适配器;本类只承接
 * bugle_db 事务。可见性语义与 finalize **有意不同**:占位的 mSeen = observable **并
 * blocked**(旧 :104-105),finalize 的 mSeen = observable(旧 :475-476)。
 */
class MmsPlaceholderWriter(
    private val context: Context,
    private val database: BugleDatabase,
    private val gateway: TelephonySmsGateway,
    private val orchestratorFactory: (TelephonySmsGateway) -> SyncConversationOrchestrator,
) {

    private val syncDao: SyncDao get() = database.syncDao()

    /**
     * self 参与者行保证 + 归一化号码读回(旧 :71 `BugleDatabaseOperations.getOrCreateSelf
     * (db, subId).getNormalizedDestination()`;**getOrCreateSelf 的建行副作用保留**——
     * 接收链的 self 参与者保证)。行缺失/列空 = null(旧 getNormalizedDestination 同)。
     */
    suspend fun selfNormalizedDestination(subId: Int): String? {
        val orchestrator = orchestratorFactory(gateway)
        val selfId = orchestrator.getOrCreateParticipant(SyncParticipant.selfParticipant(subId))
        return orchestrator.getParticipantRow(selfId)?.normalizedDestination
    }

    /**
     * 占位行事务(旧 :82-148 零漂移)。收件人走网关**原始**查询(旧 :83
     * `MmsUtils.getRecipientsByThread`,不带编排器 unknown-sender 兜底缓存形态);发件人
     * 1:1 短路 / addr 表(:84 `getMmsSender`)/ unknown 兜底(:85-88)→ blocked(:91-92)
     * → autoDownload = !blocked && [allowAutoRetrieve](:93)→ 会话 get-or-create,
     * archived = blocked(:94-96;建失败 → null,调用方按"跳过处理"处置)→ 焦点/可观察
     * 读点(:98-101)→ 事务:参与者两行(:110-113)→ 消息行 + 部件行(:115-119)→
     * manual 分支:会话元数据刷新(:122-124,+ BDO:549-555 的**无条件** self id 广播
     * quirk——编排器版本不广播,接收链显式补,同 ReceiveSmsUseCase)+ toast 载荷
     * (:125-127,过桥由调用方落 :app)。
     *
     * sync 脏标记不在此调:旧 :74-76 在 PDU 处理**之前**由用例直调 SyncAccess(先于本
     * 方法),事务内无第二次通告(BDO.insertNewMessageInTransaction 自身不调)。
     */
    suspend fun insertPlaceholder(
        record: FinalizedMmsRecord,
        subId: Int,
        allowAutoRetrieve: Boolean,
    ): MmsPlaceholderOutcome? {
        val orchestrator = orchestratorFactory(gateway)
        val ui = ConversationUiAccess.reads(context)

        val recipients = gateway.getRecipientsByThread(record.threadId) // 旧 :83
        val from = (if (recipients.size == 1) {
            recipients[0] // 旧 getMmsSender :1463-1465 的 1:1 短路
        } else {
            gateway.queryMmsSenderAddress(record.mmsId) // 群发 → addr 表(旧 :1467-1484)
        }) ?: SyncParticipant.UNKNOWN_SENDER_DESTINATION // 旧 :85-88
        val sender = orchestrator.newOtherParticipant(from, subId) // 旧 :89-90
        val blocked = orchestrator.isBlockedDestination(sender.normalizedDestination) // 旧 :91-92
        val autoDownload = !blocked && allowAutoRetrieve // 旧 :93

        val conversationId = orchestrator.getOrCreateConversation(
            threadId = record.threadId,
            refSubId = subId,
            archived = blocked,
        ) ?: return null // 旧 :94-96

        // 接收可见性(旧 :98-105;mRead = focused、mSeen = observable 并 blocked)。
        val messageInFocusedConversation = ui.isFocusedConversation(conversationId.toString())
        val messageInObservableConversation = ui.isNewMessageObservable(conversationId.toString())
        val seen = messageInObservableConversation || blocked
        val read = messageInFocusedConversation

        // 状态机组装(旧 :115-117 + createMmsMessage,MmsUtils.java:551-577):
        // rawStatus 取值照旧(:558-560 的 bugleStatus < FIRST_INCOMING → retrieveStatus);
        // retry_start 仅 RETRYING_AUTO_DOWNLOAD(104)写 = received(MessageData.java:361-366)。
        val bugleStatus =
            if (autoDownload) {
                MessageState.INCOMING_RETRYING_AUTO_DOWNLOAD.toLegacyValue()
            } else {
                MessageState.INCOMING_YET_TO_MANUAL_DOWNLOAD.toLegacyValue()
            }
        val rawStatus =
            if (bugleStatus < MessageState.INCOMING_LEGACY_BASE) {
                record.retrieveStatus
            } else {
                record.responseStatus
            }
        val retryStartTimestamp = if (autoDownload) record.dateMillis else 0L

        return database.withTransaction {
            val senderParticipantId = orchestrator.getOrCreateParticipant(sender) // 旧 :110-111
            val selfId =
                orchestrator.getOrCreateParticipant(SyncParticipant.selfParticipant(subId)) // 旧 :112-113

            val message = MessageEntity(
                conversationId = conversationId,
                senderParticipantId = senderParticipantId,
                selfParticipantId = selfId,
                sentTimestamp = record.sentMillis,
                receivedTimestamp = record.dateMillis,
                // 通知行 → PROTOCOL_MMS_PUSH_NOTIFICATION(2)(createMmsMessage 的
                // isNotification 判定,MmsUtils.java:1512-1513)。
                protocol = if (record.pduMessageType ==
                    TelephonySmsGateway.MMS_MESSAGE_TYPE_NOTIFICATION_IND
                ) {
                    Protocol.MMS_PUSH_NOTIFICATION.toLegacyValue()
                } else {
                    Protocol.MMS.toLegacyValue()
                },
                status = bugleStatus,
                seen = if (seen) 1 else 0,
                read = if (read) 1 else 0,
                smsMessageUri = record.uri,
                smsPriority = record.priority,
                smsMessageSize = record.size,
                mmsSubject = record.subject,
                mmsTransactionId = record.transactionId,
                mmsContentLocation = record.contentLocation,
                mmsExpiry = record.expiryMillis,
                rawTelephonyStatus = rawStatus,
                retryStartTimestamp = retryStartTimestamp,
            )
            val parts = buildMmsPartRows(0L, conversationId, record.parts)
            val messageId = syncDao.insertSyncMessage(message) // 旧 :119
            for (part in parts) {
                syncDao.insertSyncPart(part.copy(messageId = messageId))
            }

            var manualToast: MmsReceiveToastPayload? = null
            if (!autoDownload) {
                // 旧 :122-124:元数据刷新(auto-switch 开、blocked 保归档)+ 无条件广播。
                orchestrator.updateConversationMetadataInTransaction(
                    conversationId,
                    messageId,
                    record.dateMillis,
                    keepArchived = blocked,
                    shouldAutoSwitchSelfId = true,
                )
                ui.broadcastConversationSelfIdChange(
                    conversationId.toString(),
                    orchestrator.getConversationSelfId(conversationId)?.toString(),
                )
                // 旧 :125-127:sender 行读回 → onMessageReceived toast(主线程 post 归
                // :app 收尾面)。
                val senderRow = orchestrator.getParticipantRow(senderParticipantId)
                manualToast = MmsReceiveToastPayload(
                    conversationId = conversationId.toString(),
                    senderDisplayName = senderRow?.displayName(preferFullName = false),
                    messageText = joinedMmsMessageText(parts),
                )
            }

            MmsPlaceholderOutcome(
                row = MmsPlaceholderRow(
                    messageId = messageId.toString(),
                    conversationId = conversationId.toString(),
                    autoDownload = autoDownload,
                ),
                manualToast = manualToast,
            )
        }
    }

    /**
     * 下载失败收尾的 DB 腿(旧 ProcessDownloadedMmsAction 失败分支):auto → 读占位行
     * 取 toast 载荷(旧 :356-360 readMessageData + :126 getFromId;行缺失 = 旧码同样
     * 跳过 toast)→ 会话元数据刷新(旧 :530-533,仅会话 id 非空;auto-switch 开、不保
     * 归档)。**读面在刷新前**(旧序);错误通知/toast 落 :app 收尾面
     * ([LegacyMmsOperations.onDownloadSettledFailureUi])。
     */
    suspend fun settleDownloadFailure(params: MmsDownloadFailureParams): MmsFailureUi {
        val orchestrator = orchestratorFactory(gateway)
        var autoToast: MmsReceiveToastPayload? = null
        if (params.autoDownload) {
            val messageId = params.messageId.toLongOrNull()
            if (messageId != null) {
                // 旧 readMessageData(:992-1006 的 _id 形态)的最小投影(toast 三面)。
                database.openHelper.writableDatabase.query(
                    "SELECT _id, conversation_id, sender_id FROM messages WHERE _id=?",
                    arrayOf(messageId.toString()),
                ).use { cursor ->
                    if (cursor.moveToFirst()) {
                        val rowId = cursor.getLong(0)
                        val conversationId = cursor.getLong(1)
                        val senderParticipantId = cursor.getLong(2)
                        val senderRow = orchestrator.getParticipantRow(senderParticipantId)
                        autoToast = MmsReceiveToastPayload(
                            conversationId = conversationId.toString(),
                            senderDisplayName = senderRow?.displayName(preferFullName = false),
                            messageText = joinedMmsMessageText(partsOfMessage(rowId, conversationId)),
                        )
                    }
                }
            }
        }
        params.conversationId?.toLongOrNull()?.let { conversationId ->
            orchestrator.refreshConversationMetadataInTransaction(
                conversationId,
                shouldAutoSwitchSelfId = true,
                keepArchived = false,
            )
        }
        return MmsFailureUi(autoToast)
    }

    /** 消息的部件行读回(toast 文本拼接输入;旧 MessageData 的 parts 绑定等价面)。 */
    private fun partsOfMessage(messageId: Long, conversationId: Long): List<PartEntity> {
        val rows = ArrayList<PartEntity>()
        database.openHelper.writableDatabase.query(
            "SELECT text, uri, content_type FROM parts WHERE message_id=?",
            arrayOf(messageId.toString()),
        ).use { cursor ->
            while (cursor.moveToNext()) {
                rows.add(
                    PartEntity(
                        messageId = messageId,
                        text = if (cursor.isNull(0)) null else cursor.getString(0),
                        uri = if (cursor.isNull(1)) null else cursor.getString(1),
                        contentType = if (cursor.isNull(2)) null else cursor.getString(2),
                        conversationId = conversationId,
                    ),
                )
            }
        }
        return rows
    }
}
