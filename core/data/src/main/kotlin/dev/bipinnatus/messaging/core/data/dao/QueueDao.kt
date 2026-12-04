package dev.bipinnatus.messaging.core.data.dao

import androidx.room.Dao
import androidx.room.Query
import dev.bipinnatus.messaging.core.data.entity.MessageEntity
import kotlinx.coroutines.flow.Flow

/**
 * 待处理队列 DAO(phase-3 Y2):messages 表状态列即队列的读/裁决/状态迁移面。
 * 语义权威 = ADR-0002 + W1b/W1d 锁定报告;旧操作点逐条对照(行号 = 旧码):
 *
 *  - 队列四态与选取排序:`findNextMessageToSend`(ProcessPendingMessagesAction.java:299-381)
 *    ——可发 = status IN (YET_TO_SEND=4, AWAITING_RETRY=7),在途 = IN (SENDING=5, RESENDING=6),
 *    排序 `received_timestamp ASC`(先到先发,W1d §2.1);本 DAO 以**单消费协程 + 每次
 *    peek 一条**复刻 sendingCnt==0 的串行不变式(实现侧保证)。
 *  - 状态迁移值域:`MessageData.markMessage*`(MessageData.java:745-786)——SENDING(5)/
 *    RESENDING(6)/COMPLETE(1)/AWAITING_RETRY(7)/FAILED(8)/FAILED_EMERGENCY_NUMBER(9);
 *    失败终态连带 seen=0(ProcessSentMessageAction.java:250 经 updateMessageAndStatus 的
 *    clearSeen,W1b §3.7);超窗转 FAILED 只动 status(旧 values 只放 STATUS,
 *    ProcessPendingMessagesAction.java:333-335)。
 *  - telephony 先行不变式(W1b §6.4"先 telephony 后本地")由引擎调用顺序保证,DAO 只
 *    承担本地侧。
 */
@Dao
interface QueueDao {

    /**
     * 待处理队列深度(全引擎跨 subId;状态 ∈ 4/5/6/7 的发送四态 + 102-105 的下载
     * 待重试/在途两对)。QueueEngine.observeQueueDepth 的底座,Room 失效自动追踪。
     *
     * **V 评审修复(ADR-0002 决定 4 的"队列活跃"定义)**:下载重试退避期(102/104)
     * 与下载在途(103/105)的行也在队——此前只计 4-7,下载退避期进程被杀后常驻通知
     * 撤空,只剩 WM 兜底,违背决定 4"存在未完成 Pending Message 即显示"的承诺。
     * 终态(1/8/9/100/106/107)不计。
     */
    @Query(
        "SELECT COUNT(*) FROM messages " +
            "WHERE message_status IN (4, 5, 6, 7, 102, 103, 104, 105)",
    )
    fun observeQueueDepth(): Flow<Int>

    /**
     * 当前有排队行(4/5/6/7 发送四态 + 102-105 下载待重试/在途,与
     * [observeQueueDepth] 同一状态集)的订阅集合(启动统一 drain 的扫描面,Y4)。
     * 按 self 参与者行带出 sub_id(路由口径与 [findSubIdForMessage] 一致);无 self 行
     * 的行不在此列(它们无法按订阅拉起,自愈路径已保守终态)。V 评审修复:下载两对
     * 状态同步入集,使"队列活跃订阅"口径与深度一致(下载车道的启动 drain 另有
     * [pendingDownloadSubIds] 专扫)。Room 失效不追踪本查询(启动一次性读,非观察面)。
     */
    @Query(
        "SELECT DISTINCT p.sub_id FROM messages m " +
            "JOIN participants p ON m.self_id = p._id " +
            "WHERE m.message_status IN (4, 5, 6, 7, 102, 103, 104, 105) AND p.sub_id IS NOT NULL",
    )
    suspend fun pendingSubIds(): List<Int>

    /**
     * 当前有可续发行（YET_TO_SEND=4 / AWAITING_RETRY=7）的订阅集合（S16/D4:
     * [dev.bipinnatus.messaging.core.domain.QueueEngine.pokeRecoverable] 的扫描面）。
     * 与 [pendingSubIds] 分开：后者服务启动统一 drain（4-7 + 102-105）；无线电恢复只该
     * 唤醒发送车道里“还能再试”的行，FAILED(8)/终态下载行不复活。
     */
    @Query(
        "SELECT DISTINCT p.sub_id FROM messages m " +
            "JOIN participants p ON m.self_id = p._id " +
            "WHERE m.message_status IN (4, 7) AND p.sub_id IS NOT NULL",
    )
    suspend fun recoverableSubIds(): List<Int>

    /**
     * 当前有待下载行(102/104)或下载在途行(103/105)的订阅集合(Z2 下载车道的启动
     * 统一 drain 扫描面;路由口径与 [findSubIdForMessage] 一致)。下载行不在发送侧的
     * 状态集内,故单独扫描。Room 失效不追踪本查询(启动一次性读)。
     */
    @Query(
        "SELECT DISTINCT p.sub_id FROM messages m " +
            "JOIN participants p ON m.self_id = p._id " +
            "WHERE m.message_status IN (102, 103, 104, 105) AND p.sub_id IS NOT NULL",
    )
    suspend fun pendingDownloadSubIds(): List<Int>

    /**
     * 消息 → 所属订阅(经 self 参与者行,ProcessPendingMessagesAction 以 self_id 过滤的
     * 路由对应物):`messages.self_id → participants.sub_id`。消息不存在返回 null
     * (enqueue 的 no-op 依据)。
     */
    @Query(
        "SELECT p.sub_id FROM messages m " +
            "JOIN participants p ON m.self_id = p._id " +
            "WHERE m._id = :messageId",
    )
    suspend fun findSubIdForMessage(messageId: Long): Int?

    /**
     * subId → self 参与者行 id(旧 ParticipantData.getParticipantId 的 DB 查询对应物;
     * 返回 null = 该订阅在库内还没有 self 行,与旧"could be happened before refreshing
     * participant"(ProcessPendingMessagesAction.java:206-209)同型,引擎静默跳过)。
     */
    @Query(
        "SELECT _id FROM participants " +
            "WHERE sub_id = :subId " +
            "ORDER BY _id LIMIT 1",
    )
    suspend fun findSelfParticipantIdBySubId(subId: Int): Long?

    /**
     * 在途计数(status IN (5,6) AND self_id = ?;旧 sendingCnt,
     * ProcessPendingMessagesAction.java:308-316)。
     */
    @Query(
        "SELECT COUNT(*) FROM messages " +
            "WHERE message_status IN (5, 6) AND self_id = :selfId",
    )
    suspend fun countSending(selfId: Long): Int

    /**
     * 最早待发候选(status IN (4,7) AND self_id = ? ORDER BY received_timestamp ASC
     * LIMIT 1;旧 findNextMessageToSend 的选取查询,java:319-330)。**不改行**——
     * 旧选取路径不动任何行(W1d §2.1),裁决在引擎。
     *
     * Y3 起 protocol 随行带出([QueueMessageRow.protocol]):引擎排水**只派发 SMS 行**,
     * MMS 行(旧 MessageData.PROTOCOL_MMS=1)留队给 legacy 发送路径
     * (SendMessageAction,Phase 4 翻转)——见 SendQueueEngine.drain 的协议守卫。
     */
    @Query(
        "SELECT _id AS id, conversation_id AS conversationId, sms_message_uri AS smsMessageUri, " +
            "received_timestamp AS receivedTimestamp, retry_start_timestamp AS retryStartTimestamp, " +
            "message_status AS status, message_protocol AS protocol " +
            "FROM messages " +
            "WHERE message_status IN (4, 7) AND self_id = :selfId " +
            "ORDER BY received_timestamp ASC, _id ASC LIMIT 1",
    )
    suspend fun peekOldestPending(selfId: Long): QueueMessageRow?

    /**
     * 发送车道是否仍有**待发 SMS** 行(4/7,protocol=0 或 legacy NULL)——drain 收尾
     * `retryCounter.reset` 的门(S16/QM-10)。
     *
     * MMS 行(protocol 1/2)不计:分账后 MMS 车道的活动不得清掉 SMS 退避档位
     * (V 评审"任一车道成功 reset 会清对方档位"的另一半;`peekOldestPending` 不分协议,
     * 直接拿它当 reset 门会让 MMS-only 排水把 SMS 账本清零)。
     */
    @Query(
        "SELECT COUNT(*) FROM messages " +
            "WHERE message_status IN (4, 7) AND self_id = :selfId " +
            "AND (message_protocol IS NULL OR message_protocol = 0)",
    )
    suspend fun countPendingSms(selfId: Long): Int

    /** telephony 行地址 → 队列行(S11/T11.1 回执结算的行定位;多行同 uri 取最新——重发沿用同 uri)。 */
    @Query(
        "SELECT _id AS id, conversation_id AS conversationId, sms_message_uri AS smsMessageUri, " +
            "received_timestamp AS receivedTimestamp, retry_start_timestamp AS retryStartTimestamp, " +
            "message_status AS status, message_protocol AS protocol " +
            "FROM messages WHERE sms_message_uri = :uri AND message_protocol = 0 " +
            "ORDER BY _id DESC LIMIT 1",
    )
    suspend fun findBySmsMessageUri(uri: String): QueueMessageRow?

    /** 在途判定(S11/T11.1 结算幂等门):仅 SENDING/RESENDING(5/6)可结算。 */
    @Query(
        "SELECT EXISTS(SELECT 1 FROM messages WHERE _id = :messageId AND message_status IN (5, 6))",
    )
    suspend fun isSendingLike(messageId: Long): Boolean

    /**
     * 会话的发送目标列表(旧 getRecipientsForConversation 的投影等价物:
     * conversation_participants(不含 self)JOIN participants 取 send_destination,
     * BugleDatabaseOperations.java:839-851 + getParticipantsForConversation)。
     */
    @Query(
        "SELECT p.send_destination FROM conversation_participants cp " +
            "JOIN participants p ON cp.participant_id = p._id " +
            "WHERE cp.conversation_id = :conversationId " +
            "ORDER BY cp._id ASC",
    )
    // KSP "nullable 元素无意义"警告为误报:生成代码对 send_destination NULL 行显式
    // add(null)(QueueDao_Impl 实证),可空元素是诚实类型——调用方 filterNotNull/
    // any{it != null} 守卫非死代码,与旧码 null 目的地行保形,勿改 List<String>。
    suspend fun findRecipientsForConversation(conversationId: Long?): List<String?>

    /**
     * 会话短信中心(旧 getSmsServiceCenterForConversation,
     * BugleDatabaseOperations.java:854-868;可 null)。
     */
    @Query("SELECT sms_service_center FROM conversations WHERE _id = :conversationId")
    suspend fun findSmsServiceCenter(conversationId: Long?): String?

    // ---------------------------------------------------------------------------
    // 状态迁移(全部带 from 态守卫:乐观状态机,行已被并发改写时影响行数 = 0)
    // ---------------------------------------------------------------------------

    /**
     * 首发 YET_TO_SEND(4) → SENDING(5):sent_timestamp = retry_start_timestamp = now
     * (旧 markMessageSending 置 sentTimestamp,MessageData.java:758-761;retry_start 在
     * 旧码由插入时与 received 同值——引擎以"SENDING 时刻"为窗口基准显式落列,票面
     * "SENDING(标 retry_start_timestamp)";对新鲜插入两者近似相等,行为等价)。
     */
    @Query(
        "UPDATE messages SET message_status = 5, sent_timestamp = :timestamp, " +
            "retry_start_timestamp = :timestamp " +
            "WHERE _id = :messageId AND message_status = 4",
    )
    suspend fun markSending(messageId: Long, timestamp: Long): Int

    /**
     * 重发 AWAITING_RETRY(7) → RESENDING(6):只动 status + sent_timestamp,
     * **retry_start 不动**(旧 markMessageResending,MessageData.java:764-767——重发窗口
     * 从首发起连续计时,W1d §2.1 锁定的窗口基准语义)。
     */
    @Query(
        "UPDATE messages SET message_status = 6, sent_timestamp = :timestamp " +
            "WHERE _id = :messageId AND message_status = 7",
    )
    suspend fun markResending(messageId: Long, timestamp: Long): Int

    /** 成功 SENDING/RESENDING(5,6) → COMPLETE(1)(旧 markMessageSent,MessageData.java:770-773)。 */
    @Query(
        "UPDATE messages SET message_status = 1, sent_timestamp = :timestamp " +
            "WHERE _id = :messageId AND message_status IN (5, 6)",
    )
    suspend fun markComplete(messageId: Long, timestamp: Long): Int

    /**
     * 自动重试 SENDING/RESENDING(5,6) → AWAITING_RETRY(7):retry_start 不动、seen 不动
     * (旧 markMessageNotSent + failed=false 路径不 clearSeen,MessageData.java:781-783 +
     * W1b §3.7)。
     */
    @Query(
        "UPDATE messages SET message_status = 7, sent_timestamp = :timestamp " +
            "WHERE _id = :messageId AND message_status IN (5, 6)",
    )
    suspend fun markAwaitingRetry(messageId: Long, timestamp: Long): Int

    /**
     * 失败终态 SENDING/RESENDING(5,6) → [status](FAILED=8 / FAILED_EMERGENCY_NUMBER=9)
     * 且 **seen = 0**(失败行参与错误通知选择,旧 clearSeen=failed 路径,
     * ProcessSentMessageAction.java:247-252 + SendMessageAction.java:401-405)。
     */
    @Query(
        "UPDATE messages SET message_status = :status, sent_timestamp = :timestamp, seen = 0 " +
            "WHERE _id = :messageId AND message_status IN (5, 6)",
    )
    suspend fun markFailed(messageId: Long, status: Int, timestamp: Long): Int

    /**
     * 超窗/黑名单裁决:待发(4,7) → FAILED(8),只动 status(W1d §2.1:旧过期候选的
     * values 只有 STATUS 列,seen 不动,ProcessPendingMessagesAction.java:333-355)。
     */
    @Query(
        "UPDATE messages SET message_status = 8 " +
            "WHERE _id = :messageId AND message_status IN (4, 7)",
    )
    suspend fun markExpiredFailed(messageId: Long): Int

    /** 非默认短信应用的启动清算(S11/T11.3):待发/在途(4,5,6,7)→ FAILED(8)。 */
    @Query(
        "UPDATE messages SET message_status = 8, seen = 0 " +
            "WHERE message_status IN (4, 5, 6, 7)",
    )
    suspend fun failAllInFlight(): Int

    /** telephony 行丢失时的兜底:待发/在途(4,5,6,7) → FAILED(8)(旧 queueAction 对
     *  telephony 更新失败的 markMessageFailed 分支,SendMessageAction.java:363-366)。 */
    @Query(
        "UPDATE messages SET message_status = 8, sent_timestamp = :timestamp " +
            "WHERE _id = :messageId AND message_status IN (4, 5, 6, 7)",
    )
    suspend fun markTelephonyLostFailed(messageId: Long, timestamp: Long): Int

    // ---------------------------------------------------------------------------
    // MMS 下载车道(Z2,phase-4 下载翻转):102/104 = 待下载候选(旧
    // findNextMessageToDownload 的选取态,ProcessPendingMessagesAction.java:442-454),
    // 103/105 = 下载在途(旧 getDownloadingStatus,DownloadMmsAction.java:205-215)。
    // ---------------------------------------------------------------------------

    /**
     * 最早的待下载候选(status IN (102,104) AND self_id = ? ORDER BY received_timestamp
     * ASC LIMIT 1;旧 findNextMessageToDownload 的选取查询,java:442-454 的投影等价物)。
     * 串行不变式由下载车道的单消费协程保证(旧 downloadingCnt==0 门,java:460,的
     * 实现侧对应物)。**不改行**——裁决在引擎。
     */
    @Query(
        "SELECT m._id AS id, p.sub_id AS subId, m.conversation_id AS conversationId, " +
            "m.sms_message_uri AS notificationUri, m.sender_id AS participantId, " +
            "p.normalized_destination AS subPhoneNumber, " +
            "m.mms_content_location AS contentLocation, " +
            "m.mms_transaction_id AS transactionId, m.mms_expiry AS expiry, " +
            "m.retry_start_timestamp AS retryStartTimestamp, m.message_status AS status " +
            "FROM messages m " +
            "LEFT JOIN participants p ON m.self_id = p._id " +
            "WHERE m.message_status IN (102, 104) AND m.self_id = :selfId " +
            "ORDER BY m.received_timestamp ASC, m._id ASC LIMIT 1",
    )
    suspend fun peekOldestPendingDownload(selfId: Long): QueueDownloadRow?

    /** 下载分派:RETRYING_AUTO(104) → AUTO_DOWNLOADING(105)(旧 getDownloadingStatus,DownloadMmsAction.java:209-210)。 */
    @Query(
        "UPDATE messages SET message_status = 105 " +
            "WHERE _id = :messageId AND message_status = 104",
    )
    suspend fun markAutoDownloading(messageId: Long): Int

    /** 下载分派:RETRYING_MANUAL(102) → MANUAL_DOWNLOADING(103)(旧 :207-208)。 */
    @Query(
        "UPDATE messages SET message_status = 103 " +
            "WHERE _id = :messageId AND message_status = 102",
    )
    suspend fun markManualDownloading(messageId: Long): Int

    /**
     * 下载失败回退(窗口内自动重试):DOWNLOADING 两态(103/105)→ statusIfFailed
     * (auto → 104 / manual → 102,旧 getFailureStatus,DownloadMmsAction.java:223-233,
     * 经 processResult else 分支的 updateMessageStatus 写回,ProcessDownloadedMmsAction
     * .java:516-524)。raw_status 随行(旧 values 的 RAW_TELEPHONY_STATUS,:319)。
     */
    @Query(
        "UPDATE messages SET message_status = :status, raw_status = :rawStatus " +
            "WHERE _id = :messageId AND message_status IN (103, 105)",
    )
    suspend fun markDownloadRetryAwaiting(messageId: Long, status: Int, rawStatus: Int): Int

    /**
     * 下载终态失败:DOWNLOADING 两态(103/105)→ 106(DOWNLOAD_FAILED,旧
     * MMS_REQUEST_MANUAL_RETRY 分支)/ 107(EXPIRED_OR_NOT_AVAILABLE,旧
     * MMS_REQUEST_NO_RETRY 分支)(ProcessDownloadedMmsAction.java:516-522)。
     */
    @Query(
        "UPDATE messages SET message_status = :status, raw_status = :rawStatus " +
            "WHERE _id = :messageId AND message_status IN (103, 105)",
    )
    suspend fun markDownloadTerminal(messageId: Long, status: Int, rawStatus: Int): Int

    /**
     * 超下载窗裁决:待下载(102,104) → 106,只动 status(旧 queueAction 超窗分支,
     * DownloadMmsAction.java:160-167;窗口基准 = retry_start_timestamp)。
     */
    @Query(
        "UPDATE messages SET message_status = 106 " +
            "WHERE _id = :messageId AND message_status IN (102, 104)",
    )
    suspend fun markDownloadExpiredFailed(messageId: Long): Int

    // ---------------------------------------------------------------------------
    // MMS 发送车道(Z2,phase-4 发送翻转)辅助面
    // ---------------------------------------------------------------------------

    /**
     * 发送通道落库回写:insertSendingMmsMessage 产出的 telephony 行地址写回 bugle 行
     * (旧 SendMessageAction.updateMessageUri,SendMessageAction.java:296-307)。
     */
    @Query(
        "UPDATE messages SET sms_message_uri = :messageUri " +
            "WHERE _id = :messageId AND message_status IN (4, 5, 6, 7)",
    )
    suspend fun updateSmsMessageUri(messageId: Long, messageUri: String): Int

    /** 待发 MMS 行的主题(旧 message.getMmsSubject → createSendReq 的 Subject,MmsUtils.java:2086-2088)。 */
    @Query("SELECT mms_subject FROM messages WHERE _id = :messageId")
    suspend fun findMmsSubject(messageId: Long): String?

    /**
     * 待发 MMS 行的部件(parts 表;旧 message.getParts → makePduBody 的遍历序,
     * MmsUtils.java:283-363。text 列非空 = 文本槽,uri 非空 = 附件)。
     */
    @Query(
        "SELECT text, uri, content_type AS contentType, width, height " +
            "FROM parts WHERE message_id = :messageId ORDER BY _id ASC",
    )
    suspend fun findMmsParts(messageId: Long): List<MmsPartRow>

    /**
     * MMS 行的失败终态(5/6 → 8/9)带 raw_status 写入(MMS 失败/重试连带 retrieve/
     * response status 落 raw_status 列;旧 processResult 的 setRawTelephonyStatus,
     * ProcessSentMessageAction.java:245-250)。
     */
    @Query(
        "UPDATE messages SET message_status = :status, sent_timestamp = :timestamp, " +
            "seen = 0, raw_status = :rawStatus " +
            "WHERE _id = :messageId AND message_status IN (5, 6)",
    )
    suspend fun markMmsFailed(messageId: Long, status: Int, timestamp: Long, rawStatus: Int): Int

    /** MMS 自动重试(5/6 → 7)带 raw_status 写入(旧 :244-246 的 setRawTelephonyStatus)。 */
    @Query(
        "UPDATE messages SET message_status = 7, sent_timestamp = :timestamp, raw_status = :rawStatus " +
            "WHERE _id = :messageId AND message_status IN (5, 6)",
    )
    suspend fun markMmsAwaitingRetry(messageId: Long, timestamp: Long, rawStatus: Int): Int

    // ---------------------------------------------------------------------------
    // 启动自愈(旧 FixupMessageStatusOnStartupAction.executeAction 的扫描面对应物)
    // ---------------------------------------------------------------------------

    /**
     * 启动时的在途残骸行(SENDING/RESENDING;JOIN participants 带出 subId 供 per-subId
     * 预算裁决)。进程刚启动 ⇒ 无在途工作,这些行必然是上个进程的残骸(旧码前置条件,
     * FixupMessageStatusOnStartupAction.java:33-34)。
     */
    @Query(
        "SELECT m._id AS id, p.sub_id AS subId, m.retry_start_timestamp AS retryStartTimestamp, " +
            "m.conversation_id AS conversationId, m.sms_message_uri AS smsMessageUri " +
            "FROM messages m " +
            "LEFT JOIN participants p ON m.self_id = p._id " +
            "WHERE m.message_status IN (5, 6)",
    )
    suspend fun staleSendingRows(): List<StaleSendingRow>

    /**
     * 启动时的下载残骸行(MANUAL/AUTO_DOWNLOADING = 103/105;旧 Fixup java:63-71 →
     * DOWNLOAD_FAILED=106)。Z2 起解冻:默认执行(config.healDownloading = true)。
     */
    @Query(
        "SELECT m._id AS id, p.sub_id AS subId, m.retry_start_timestamp AS retryStartTimestamp, " +
            "m.conversation_id AS conversationId, m.sms_message_uri AS smsMessageUri " +
            "FROM messages m " +
            "LEFT JOIN participants p ON m.self_id = p._id " +
            "WHERE m.message_status IN (103, 105)",
    )
    suspend fun staleDownloadingRows(): List<StaleSendingRow>

    /** 自愈:在途(5,6) → AWAITING_RETRY(7)(缺陷修正 b:不直接 FAILED)。 */
    @Query(
        "UPDATE messages SET message_status = 7 " +
            "WHERE _id = :messageId AND message_status IN (5, 6)",
    )
    suspend fun healToAwaitingRetry(messageId: Long): Int

    /**
     * 自愈:在途(5,6) → 终态 [status](FAILED=8),seen = 0(旧 Fixup 直接置 FAILED,
     * FixupMessageStatusOnStartupAction.java:73-81;seen=0 与失败终态语义一致,
     * ProcessSentMessageAction 失败路径同款)。
     */
    @Query(
        "UPDATE messages SET message_status = :status, seen = 0 " +
            "WHERE _id = :messageId AND message_status IN (5, 6)",
    )
    suspend fun healToFailed(messageId: Long, status: Int): Int

    /**
     * 自愈:下载残骸(103,105) → DOWNLOAD_FAILED(106)(旧 Fixup java:63-71 的原样
     * 语义;Z2 起解冻,默认执行)。
     */
    @Query(
        "UPDATE messages SET message_status = 106 " +
            "WHERE _id = :messageId AND message_status IN (103, 105)",
    )
    suspend fun healToDownloadFailed(messageId: Long): Int

    /** 队列行的正文(旧 message.getMessageText = parts 表文本部件;单 part 文本,W1b §3.1.4)。 */
    @Query(
        "SELECT text FROM parts " +
            "WHERE message_id = :messageId AND content_type = 'text/plain' " +
            "ORDER BY _id LIMIT 1",
    )
    suspend fun findMessageText(messageId: Long): String?

    // ---------------------------------------------------------------------------
    // 送达报告(S6/C6;旧 ProcessDeliveryReportAction 的 bugle 侧对应物)
    // ---------------------------------------------------------------------------

    /**
     * 按 telephony 行地址取消息行(旧 readMessageData(db, smsMessageUri),
     * BugleDatabaseOperations.java:931-946 的最小投影;旧 `Assert.inRange(0,1)` 的
     * 事实唯一性以 LIMIT 1 表达)。null = 行已被删除(旧 :92 的判空早退——送达报告
     * 迟到、消息先被用户删掉的竞态)。
     */
    @Query(
        "SELECT _id AS id, conversation_id AS conversationId FROM messages " +
            "WHERE sms_message_uri = :smsMessageUri LIMIT 1",
    )
    suspend fun findDeliveryReportRow(smsMessageUri: String): DeliveryReportRow?

    /**
     * 送达报告的 bugle 行回写(旧 :84-96 的 updateMessageRow values,**无 from 态守卫**
     * ——旧 updateMessageRow 按 id 无条件写;迟到的 PENDING 报告把 DELIVERED 打回
     * COMPLETE 的旧 quirk 原样保留)。**sent_timestamp 单位 = 微秒**(旧 :85-86 的
     * `MILLISECONDS.toMicros`,1:1 复刻;发送路径本 DAO 的 markSending/markComplete 写
     * 毫秒——旧库两制本就并存,详见 DeliveryReportProcessor KDoc)。
     */
    @Query(
        "UPDATE messages SET message_status = :status, sent_timestamp = :sentTimestampMicros " +
            "WHERE _id = :messageId",
    )
    suspend fun markDeliveryReportStatus(messageId: Long, status: Int, sentTimestampMicros: Long): Int
}

/**
 * [QueueDao.peekOldestPending] / [QueueDao.staleSendingRows] / [QueueDao.staleDownloadingRows]
 * 的行载体(引擎裁决所需最小列集)。
 *
 * @property id                   messages._id。
 * @property subId                所属订阅(经 self 参与者 JOIN;自愈扫描用)。
 * @property conversationId       所属会话(收件人/短信中心查询键)。
 * @property smsMessageUri        telephony 行地址(可 null = 未双写,telephony 兜底路径)。
 * @property receivedTimestamp    入队时刻(选取排序键)。
 * @property retryStartTimestamp  重发窗口基准(peek;0 = 旧库遗留哨兵,即刻超窗,W1d §4.2)。
 * @property status               当前状态(peek:4/7)。
 * @property protocol             旧 MessageData 协议列(message_protocol;SMS=0 / MMS=1)。
 *                                引擎只派发 SMS 行,MMS 行留队(Phase 4 前归 legacy)。
 */
data class QueueMessageRow(
    val id: Long,
    // S12 复审注:曾带 `subId: Int? = null`——零查询投影该列(选取/回执定位两查询的
    // 路由 subId 走 findSubIdForMessage/stale 行载体),生成代码恒填 null,KSP QUERY_MISMATCH
    // 警告源,删除(引擎路由面见 findSubIdForMessage)。
    val conversationId: Long?,
    val smsMessageUri: String?,
    val receivedTimestamp: Long?,
    val retryStartTimestamp: Long?,
    val status: Int,
    val protocol: Int? = null,
)

/**
 * [QueueDao.staleSendingRows] / [QueueDao.staleDownloadingRows] 的行载体(自愈裁决所需
 * 最小列集;与 [QueueMessageRow] 分型——下载扫描不含选取列,字段均可空以容 LEFT JOIN 落空)。
 *
 * @property id                  messages._id(自愈迁移的键)。
 * @property subId               所属订阅(经 self 参与者 JOIN;null = 无 self 行,保守终态)。
 * @property retryStartTimestamp 窗口基准(遥测用;Y2 裁决只看预算,见 SendQueueEngine.healNow)。
 * @property conversationId      所属会话(遥测用)。
 * @property smsMessageUri       telephony 行地址(遥测用)。
 */
data class StaleSendingRow(
    val id: Long,
    val subId: Int?,
    val retryStartTimestamp: Long?,
    val conversationId: Long?,
    val smsMessageUri: String?,
)

/**
 * [QueueDao.peekOldestPendingDownload] 的行载体(Z2 下载车道裁决所需列集)。
 *
 * @property id                   messages._id。
 * @property subId                所属订阅(经 self 参与者 JOIN;null = 无 self 行,不路由)。
 * @property conversationId       所属会话。
 * @property notificationUri      telephony 通知行地址(M-Notification.ind 的落库行;
 *                                成功后由 legacy finalize 删除,ProcessDownloadedMmsAction
 *                                .java:427-429)。
 * @property participantId        发件人参与者行 id(notificationParticipantId,旧
 *                                processResult 的一致性校验/落行参数,:416)。
 * @property subPhoneNumber       self 归一化号码(persist 的 subPhoneNumber,旧
 *                                queueAction 的 self.getNormalizedDestination,
 *                                DownloadMmsAction.java:143)。
 * @property contentLocation      M-Retrieve.conf 的下载地址(旧 KEY_CONTENT_LOCATION)。
 * @property transactionId        M-Notification.ind 的事务 id(NotifyResp 用,旧
 *                                KEY_TRANSACTION_ID)。
 * @property expiry               通知的过期时刻 ms(旧 KEY_EXPIRY;persist 回写秒精度)。
 * @property retryStartTimestamp  下载窗口基准(旧 getInDownloadWindow 的 mRetryStart)。
 * @property status               当前状态(102/104;auto ⇔ 104)。
 */
data class QueueDownloadRow(
    val id: Long,
    val subId: Int? = null,
    val conversationId: Long?,
    val notificationUri: String?,
    val participantId: String?,
    val subPhoneNumber: String?,
    val contentLocation: String?,
    val transactionId: String?,
    val expiry: Long?,
    val retryStartTimestamp: Long?,
    val status: Int,
) {
    /** 旧 isAutoDownload(DownloadMmsAction.java:187-197):104 = 自动下载。 */
    val autoDownload: Boolean get() = status == 104
}

/**
 * [QueueDao.findMmsParts] 的行载体(待发 MMS 的部件最小列集;text 非空 = 文本槽,
 * uri 非空 = 附件,与旧 MessagePartData 的二分一致;width/height 供图片缩放判定)。
 */
data class MmsPartRow(
    val text: String?,
    val uri: String?,
    val contentType: String?,
    val width: Int? = null,
    val height: Int? = null,
)

/**
 * [QueueDao.findDeliveryReportRow] 的行载体(S6/C6 送达报告的 bugle 回写所需最小列集)。
 *
 * @property id             messages._id(markDeliveryReportStatus 的键)。
 * @property conversationId 所属会话(失败通知回调用;可 null)。
 */
data class DeliveryReportRow(
    val id: Long,
    val conversationId: Long?,
)
