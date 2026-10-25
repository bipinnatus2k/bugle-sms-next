package dev.bipinnatus.messaging.core.data.mms

import android.content.Context
import android.util.Log
import androidx.room.withTransaction
import dev.bipinnatus.messaging.core.data.BugleDatabase
import dev.bipinnatus.messaging.core.data.dao.SyncDao
import dev.bipinnatus.messaging.core.data.dao.emptyTextPart
import dev.bipinnatus.messaging.core.data.dao.messageTextPart
import dev.bipinnatus.messaging.core.data.di.ConversationSelfIdNotifierAccess
import dev.bipinnatus.messaging.core.data.di.ConversationUiReadAccess
import dev.bipinnatus.messaging.core.data.di.SyncAccess
import dev.bipinnatus.messaging.core.data.entity.MessageEntity
import dev.bipinnatus.messaging.core.data.entity.PartEntity
import dev.bipinnatus.messaging.core.data.sync.SyncConversationOrchestrator
import dev.bipinnatus.messaging.core.data.sync.SyncParticipant
import dev.bipinnatus.messaging.core.domain.MessageState
import dev.bipinnatus.messaging.core.domain.Protocol
import dev.bipinnatus.messaging.core.domain.TelephonySmsGateway
import kotlinx.coroutines.runBlocking

/**
 * [MmsReceiveFinalizer.finalizeDownloaded] 的输入载荷(纯数据;:app 侧由 legacy
 * `MmsUtils.loadMms` 的产物映射——PDU/telephony 行读取仍用 mmslib Java 资产,本类只承接
 * 落库半边)。列语义逐条对应旧 `DatabaseMessages.MmsMessage` 已加载字段(load 段已完成
 * 主题解码与秒→毫秒换算;media 部件已带文件尺寸/修正类型,文本部件已带解码文本)。
 *
 * @property mmsId           telephony mms 行 `_id`(部件查询 mid;通知行一致性日志键)。
 * @property uri             行地址 `content://mms/<_id>`(落 messages.sms_message_uri)。
 * @property threadId        telephony 线程 id(会话编排键)。
 * @property subId           行内 sub_id(load 段经 getSubIdFromTelephony 的有效值映射;
 *                           self 参与者的订阅,ProcessDownloadedMmsAction.java:443-445)。
 * @property pduMessageType  PDU 消息类型 m_type(createMmsMessage 的 isNotification 判定,
 *                           MmsUtils.java:1512-1513;RetrieveConf = 132 → 恒非通知)。
 * @property subject         主题(已解码,DatabaseMessages.MmsMessage.load :336-345)。
 * @property size            消息尺寸(mms.getSize(),DatabaseMessages.java:388-414 的
 *                           processParts:m_size 直用,否则主题字节 + 部件尺寸和)。
 * @property dateMillis      行时刻(秒 × 1000,:348)。
 * @property sentMillis      发出时刻(秒 × 1000,:349)。
 * @property priority        优先级(pri)。
 * @property contentLocation 下载地址(ct_l)。
 * @property transactionId   事务 id(tr_id)。
 * @property expiryMillis    过期时刻(exp × 1000,:358)。
 * @property responseStatus  发送响应状态(resp_st)。
 * @property retrieveStatus  取回状态(retr_st;rawStatus 义务见 [MmsReceiveFinalizer])。
 * @property parts           非_SMIL_部件(已按 loadMms 同款查询过滤,SMIL 不在列)。
 */
class FinalizedMmsRecord(
    val mmsId: Long,
    val uri: String,
    val threadId: Long,
    val subId: Int,
    val pduMessageType: Int,
    val subject: String?,
    val size: Long,
    val dateMillis: Long,
    val sentMillis: Long,
    val priority: Int,
    val contentLocation: String?,
    val transactionId: String?,
    val expiryMillis: Long,
    val responseStatus: Int,
    val retrieveStatus: Int,
    val parts: List<FinalizedMmsPart>,
)

/**
 * [FinalizedMmsRecord.parts] 的元素(= 已加载部件的原始三面;文本/媒体归类与截断由
 * [MmsReceiveFinalizer] 按 createMmsMessagePart 语义执行)。
 *
 * @property contentType 部件 MIME 类型(loadMedia 修正后;可 null = 坏行,跳过)。
 * @property text        文本列原始值(嵌入文本按 charset 解码、文件型文本已由 legacy
 *                       loadText 从盘读出并解码——DatabaseMessages.java:612-652)。
 * @property dataUri     部件内容地址 `content://mms/part/<_id>`。
 */
class FinalizedMmsPart(
    val contentType: String?,
    val text: String?,
    val dataUri: String?,
)

/**
 * [MmsReceiveFinalizer.finalizeDownloaded] 的产物(调用方 :app 适配器的事务后处置面)。
 *
 * @property finalized                 落库是否成功(false = 事务内建行失败等,调用方按失败
 *                                     终态兜底;与旧 processResult 的 false 返回同语义)。
 * @property conversationId            消息最终所在会话(通知/READ 回写键;可 null)。
 * @property messageInFocusedConversation 事务内判定的焦点态(telephony mms 行 READ 回写值,
 *                                     旧 :541-547)。
 * @property senderDisplayName         发件人显示名(刷新后参与者行,preferFullName = false;
 *                                     toast 面)。
 * @property messageText               消息文本(部件拼接,MessageData.getMessageText 语义;toast 面)。
 */
class MmsFinalizeOutcome(
    val finalized: Boolean,
    val conversationId: String?,
    val messageInFocusedConversation: Boolean,
    val senderDisplayName: String?,
    val messageText: String,
)

/**
 * MMS 下载成功的最终落行(S6/C4;旧 ProcessDownloadedMmsAction.processResult 的 mms != null
 * 分支,ProcessDownloadedMmsAction.java:425-533 —— 现实体为 :app LegacyMmsOperationsImpl
 * .finalizeDownloadedMms 的**落库半边**)。
 *
 * **分工**:telephony 侧职责(删通知行 :427-429、loadMms 读取 :432、mms 行 READ 回写
 * :541-547)与 UI 面(toast/通知/provider 播发 :550-557)留在 :app 适配器(原样);
 * 本类承接 bugle 侧事务(:443-511):参与者两行(含刷新回填)→ 发件人解析(1:1 短路 /
 * addr 表 / unknown sender)→ blocked → 会话 get-or-create → 焦点/可观察读点
 * (经 [dev.bipinnatus.messaging.core.data.di.ConversationUiReadAccess] 读缝,S14/T14.5 前为
 * ConversationUiAccess,**mRead = focused、mSeen = observable**,旧 :475-476 —— 不并
 * blocked,与短信接收的 seen 判定有意不同)→ createMmsMessage 组装(INCOMING_COMPLETE)
 * → 覆写占位行(updateMessageInTransaction:删旧部件重插 + 全列覆写)→ 会话迁移记账
 * (删空/按需刷新,旧 :497-508)→ 最终会话元数据刷新(auto-switch = true,旧 :510-511;
 * 逐次广播 quirk 经 [dev.bipinnatus.messaging.core.data.di.ConversationSelfIdNotifierAccess]
 * 通告缝原样保留)。
 *
 * rawStatus 取值照旧 MmsUtils.java:1514-1515 的旧实现(bugleStatus < 100 ? retrieveStatus
 * : responseStatus;INCOMING_COMPLETE = 100 → 恒 responseStatus),与其 KDoc 相反——C2
 * 报告已登记的同款 1:1 复刻。
 */
class MmsReceiveFinalizer(
    private val context: Context,
    private val database: BugleDatabase,
    private val gateway: TelephonySmsGateway,
    private val orchestratorFactory: (TelephonySmsGateway) -> SyncConversationOrchestrator,
) {

    private val syncDao: SyncDao get() = database.syncDao()

    /**
     * 执行最终落行(调用方持有 [params] 的载荷语义;[record] = loadMms 产物映射)。
     * 异常照旧向上传播(事务由 withTransaction 回滚,事务后处置被调用方跳过)。
     */
    fun finalizeDownloaded(
        params: MmsDownloadFinalizeParams,
        record: FinalizedMmsRecord,
    ): MmsFinalizeOutcome {
        val orchestrator = orchestratorFactory(gateway)
        val ui = ConversationUiReadAccess.reads(context)
        val messageId = params.messageId.toLong()

        return runBlocking {
            database.withTransaction {
                // self(行内订阅;旧 :443-445 ParticipantData.getSelfParticipant(mms.getSubId()))。
                val selfId = orchestrator.getOrCreateParticipant(
                    SyncParticipant.selfParticipant(record.subId),
                )

                // 发件人(旧 :447-455):1:1 线程 → 收件人即发件人(MmsUtils.getMmsSender
                // :1463-1465);群发 → addr 表查询;两路皆空 → unknown sender。
                val recipients = orchestrator.getThreadRecipients(record.threadId)
                var from = if (recipients.size == 1) {
                    recipients[0]
                } else {
                    gateway.queryMmsSenderAddress(record.mmsId)
                }
                if (from == null) {
                    from = SyncParticipant.UNKNOWN_SENDER_DESTINATION // 旧 :449-453
                }
                val sender = orchestrator.newOtherParticipant(from, params.subId) // 旧 :454-455
                val senderParticipantId = orchestrator.getOrCreateParticipant(sender) // 旧 :456-457
                if (params.notificationParticipantId?.toLongOrNull() != senderParticipantId) {
                    // 旧 :458-463 的一致性日志。
                    Log.e(TAG, "Downloaded MMS message " + params.messageId +
                        " has different sender than notification")
                }
                val blockedSender = orchestrator.isBlockedDestination(sender.normalizedDestination)
                val conversationId = orchestrator.getOrCreateConversation(
                    threadId = record.threadId,
                    refSubId = params.subId,
                    archived = blockedSender,
                ) ?: throw IllegalStateException( // 旧 :466-467(建行失败走断言语义)
                    "Failed to get or create conversation for thread " + record.threadId,
                )
                val conversationIdString = conversationId.toString()

                // 接收可见性(旧 :469-476;mRead = focused、mSeen = observable)。
                val messageInFocusedConversation = ui.isFocusedConversation(conversationIdString)
                val messageInObservableConversation = ui.isNewMessageObservable(conversationIdString)

                // createMmsMessage 组装(旧 :479-480;bugleStatus = INCOMING_COMPLETE=100)。
                val bugleStatus = MessageState.INCOMING_COMPLETE.toLegacyValue()
                val rawStatus =
                    if (bugleStatus < MessageState.INCOMING_LEGACY_BASE) {
                        record.retrieveStatus
                    } else {
                        record.responseStatus
                    }
                val message = MessageEntity(
                    conversationId = conversationId,
                    senderParticipantId = senderParticipantId,
                    selfParticipantId = selfId,
                    sentTimestamp = record.sentMillis,
                    receivedTimestamp = record.dateMillis,
                    // 旧 :354:通知 → PROTOCOL_MMS_PUSH_NOTIFICATION(2),否则 PROTOCOL_MMS(1)。
                    protocol = if (record.pduMessageType ==
                        TelephonySmsGateway.MMS_MESSAGE_TYPE_NOTIFICATION_IND
                    ) {
                        Protocol.MMS_PUSH_NOTIFICATION.toLegacyValue()
                    } else {
                        Protocol.MMS.toLegacyValue()
                    },
                    status = bugleStatus,
                    seen = if (messageInObservableConversation) 1 else 0,
                    read = if (messageInFocusedConversation) 1 else 0,
                    smsMessageUri = record.uri,
                    smsPriority = record.priority,
                    smsMessageSize = record.size,
                    mmsSubject = record.subject,
                    mmsTransactionId = record.transactionId,
                    mmsContentLocation = record.contentLocation,
                    mmsExpiry = record.expiryMillis,
                    rawTelephonyStatus = rawStatus,
                    // createMmsMessage 仅 RETRYING_AUTO_DOWNLOAD/RESENDING 写 retry_start
                    // (MessageData.java:361-366);finalize 恒 INCOMING_COMPLETE → 0。
                    retryStartTimestamp = 0L,
                )
                val parts = buildMmsPartRows(0L, conversationId, record.parts)

                // 旧 :482-485:updateSizesForImageParts 只改内存尺寸(parts 表无尺寸列,落库
                // 无差,不移植);sync 通告按消息的接收时刻原样保留(事务内时序照旧)。
                SyncAccess.onNewMessageInserted(context, record.dateMillis)

                // 覆写占位行(旧 :486-494 readMessageData → insert 或 updateMessageInTransaction:
                // 删旧部件 → 重插 → 全列覆写)。
                val current = syncDao.countMessageRow(messageId)
                val storedParts: List<PartEntity>
                val effectiveMessageId: Long
                if (current == 0) {
                    effectiveMessageId = syncDao.insertSyncMessage(message)
                    storedParts = rebindParts(parts, effectiveMessageId)
                } else {
                    effectiveMessageId = messageId
                    syncDao.deletePartsForMessage(messageId)
                    syncDao.updateSyncMessage(message.copy(id = messageId))
                    storedParts = rebindParts(parts, messageId)
                }
                for (part in storedParts) {
                    syncDao.insertSyncPart(part)
                }

                // 会话迁移记账(旧 :497-508):通知占位会话与最终会话不同 → 删空,否则按需刷新
                // (五参形态:仅当该会话的 latest_message_id == 正在离开的占位行 id)。
                val notificationConversationId = params.notificationConversationId
                if (notificationConversationId != null &&
                    notificationConversationId != conversationIdString
                ) {
                    val notificationConversation = notificationConversationId.toLong()
                    if (!orchestrator.deleteConversationIfEmptyInTransaction(notificationConversation)) {
                        val refreshed = orchestrator
                            .maybeRefreshConversationMetadataForLeavingMessageInTransaction(
                                notificationConversation,
                                leavingMessageId = messageId,
                                shouldAutoSwitchSelfId = true,
                                keepArchived = blockedSender,
                            )
                        if (refreshed) {
                            // 旧 :549-555 的无条件广播(刷新路径内)。
                            ConversationSelfIdNotifierAccess.notifier(context)
                                .broadcastConversationSelfIdChange(
                                    notificationConversationId,
                                    orchestrator.getConversationSelfId(notificationConversation)
                                        ?.toString(),
                                )
                        }
                    }
                }

                // 最终会话元数据刷新(旧 :510-511;auto-switch = true、keepArchived = blocked)。
                orchestrator.refreshConversationMetadataInTransaction(
                    conversationId,
                    shouldAutoSwitchSelfId = true,
                    keepArchived = blockedSender,
                )
                // 无条件 self id 广播(旧 :549-555 的 quirk;最终会话的当前值)。
                ConversationSelfIdNotifierAccess.notifier(context).broadcastConversationSelfIdChange(
                    conversationIdString,
                    orchestrator.getConversationSelfId(conversationId)?.toString(),
                )

                // 发件人显示名(刷新后行读回;toast 面 = 旧 ParticipantData.getFromId +
                // getDisplayName(false))与消息文本(文本部件拼接,MessageData.getMessageText)。
                val senderRow = orchestrator.getParticipantRow(senderParticipantId)
                MmsFinalizeOutcome(
                    finalized = true,
                    conversationId = conversationIdString,
                    messageInFocusedConversation = messageInFocusedConversation,
                    senderDisplayName = senderRow?.displayName(preferFullName = false),
                    messageText = joinedMmsMessageText(storedParts),
                )
            }
        }
    }

    /** 部件行的 message_id 回填(落行 id 先于部件插入确定;旧 insertNewMessagePartInTransaction 的 updateMessageId 同型)。 */
    private fun rebindParts(parts: List<PartEntity>, messageId: Long): List<PartEntity> =
        parts.map { it.copy(messageId = messageId) }

    private companion object {
        const val TAG = "MmsReceiveFinalizer"
    }
}

// ---------------------------------------------------------------------------
// MMS 部件行装配(文件内共享;S12 起占位行(MmsPlaceholderWriter)与最终落行
// (MmsReceiveFinalizer)同一套过滤/拼接,消除双写)
// ---------------------------------------------------------------------------

/**
 * 部件行构建(旧 MmsUtils.createMmsMessage + createMmsMessagePart,MmsUtils.java:
 * 1523-1533/1538-1556 的行级等价;与 C2 同步链 storeMms 同款过滤:文本三型 → text part
 * (截断 2000)、媒体四型 → media part、其余跳过;全空 → 补 empty part)。
 * [messageId] 占位 0,由调用方按实际落行 id 回填。
 */
internal fun buildMmsPartRows(
    messageId: Long,
    conversationId: Long,
    parts: List<FinalizedMmsPart>,
): ArrayList<PartEntity> {
    val rows = ArrayList<PartEntity>()
    for (part in parts) {
        val contentType = part.contentType ?: continue
        when {
            isMmsTextPartType(contentType) -> {
                var text = part.text ?: ""
                if (text.length > MMS_TEXT_LIMIT) {
                    text = text.substring(0, MMS_TEXT_LIMIT) // 旧 :1543-1548
                }
                rows.add(messageTextPart(messageId, conversationId, text))
            }

            isMmsMediaPartType(contentType) -> {
                rows.add(
                    PartEntity(
                        messageId = messageId,
                        text = null,
                        contentType = contentType,
                        uri = part.dataUri,
                        width = UNSPECIFIED_SIZE,
                        height = UNSPECIFIED_SIZE,
                        conversationId = conversationId,
                    ),
                )
            }
        }
    }
    if (rows.isEmpty()) {
        rows.add(emptyTextPart(messageId, conversationId)) // 旧 :1531-1533
    }
    return rows
}

/** 消息文本(旧 MessageData.getMessageText,MessageData.java:662-673:非附件非空文本按行分隔拼接)。 */
internal fun joinedMmsMessageText(parts: List<PartEntity>): String {
    val text = StringBuilder()
    for (part in parts) {
        if (part.uri == null && !part.text.isNullOrEmpty()) {
            if (text.isNotEmpty()) text.append(System.lineSeparator())
            text.append(part.text)
        }
    }
    return text.toString()
}

/** 旧 MmsPart.isText(:741-745)= ContentType 三值。 */
private fun isMmsTextPartType(contentType: String): Boolean =
    contentType == "text/plain" ||
        contentType == "text/html" ||
        contentType == "application/vnd.wap.xhtml+xml"

/** 旧 MmsPart.isMedia(:747-752)= image/video/audio 前缀 + vCard 精确。 */
private fun isMmsMediaPartType(contentType: String): Boolean =
    contentType.startsWith("image/") ||
        contentType.startsWith("video/") ||
        contentType.startsWith("audio/") ||
        contentType.equals("text/vCard", ignoreCase = true)

/** MMS 文本部件上限(BugleGservicesKeys.MMS_TEXT_LIMIT_DEFAULT = 2000)。 */
private const val MMS_TEXT_LIMIT: Int = 2000

/** parts 宽/高未指定哨兵(MessagingContentProvider.UNSPECIFIED_SIZE = -1)。 */
private const val UNSPECIFIED_SIZE: Int = -1
