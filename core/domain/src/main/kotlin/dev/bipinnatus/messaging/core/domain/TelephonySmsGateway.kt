package dev.bipinnatus.messaging.core.domain

/**
 * Telephony SMS 网关(phase-2 X3):对系统 Telephony Provider(`content://sms`)的全部**写入**
 * 操作的领域门面。实现位于 :core:data(ContentResolver);本接口保持零 Android 依赖。
 *
 * 方法面从旧码对 `Sms.Inbox` / `Telephony.Sms` / `Sms.Sent` 的操作点提炼(全部 SMS 侧;
 * PDU 落库按票面不涉及,仍归 mmslib):
 *
 * | 领域方法 | 旧操作点 | 说明 |
 * |---|---|---|
 * | [insertInbox] | ReceiveSmsMessageAction.java:117(经 SmsReceiver.deliverSmsMessages 组包) | 收到短信入库 telephony |
 * | [insertSentMessage] | InsertNewMessageAction.java:307-314 / :378-385 → MmsUtils.addMessageToUri(MmsUtils.java:827-852) | 发送/广播短信入库 telephony |
 * | [updateSmsSendingStatus] | SendMessageAction.java:363 → MmsUtils.updateSmsMessageSendingStatus(MmsUtils.java:874-894) | 发送终态回写(TYPE + DATE) |
 * | [updateSmsDeliveryStatus] | ProcessDeliveryReportAction.java:73-76 → MmsUtils.updateSmsStatusAndDateSent(MmsUtils.java:1122-1136) | 送达报告回写(STATUS + DATE_SENT) |
 * | [markThreadRead] | MarkAsReadAction.java:66 → MmsUtils.updateSmsReadStatus(MmsUtils.java:1304-1327) | 线程级已读(连带 seen) |
 *
 * 契约决策(与实现/测试共同遵守):
 *  - **消息行地址以 String 承载**(返回 null = 插入失败):domain 禁 android.net.Uri,
 *    与 W2 的 Message.smsMessageUri / Part.uri 同一载体约定。
 *  - **全 suspend**:调用方(X4 Sync / Phase 3 引擎)运行在协程里,实现负责切 IO。
 *  - **telephony 原始码以 Int + 字面量常量承载**(见 companion):Telephony 常量是跨应用
 *    契约而非本应用状态机,不收编进 MessageState(旧码同样以 Int 透传,如
 *    ProcessDeliveryReportAction.java:72-75)。
 */
interface TelephonySmsGateway {

    /**
     * 收到的短信插入 telephony 收件箱(`Sms.Inbox.CONTENT_URI`)。
     *
     * 列组 = 旧 ReceiveSmsMessageAction 路径的组包并集(SmsReceiver.java:120-135 +
     * MmsUtils.parseReceivedSmsMessage,MmsUtils.java:986-1011):ADDRESS/BODY/DATE/DATE_SENT/
     * READ/SEEN/SUBSCRIPTION_ID + 可选 PROTOCOL/SUBJECT/REPLY_PATH_PRESENT/SERVICE_CENTER/
     * ERROR_CODE。thread_id 不传——与旧码一致,由 telephony provider 自行解析
     * (旧 inbox 插入路径从不写 THREAD_ID)。
     *
     * @return 新行的 `content://sms/...` 地址(字符串);失败返回 null
     *         (捕获 SQLiteException/IllegalArgumentException,对照 MmsUtils.insertSmsMessage
     *         的容错,MmsUtils.java:859-862)。
     */
    suspend fun insertInbox(message: IncomingSms): String?

    /**
     * 发出的短信插入 telephony(`Telephony.Sms.CONTENT_URI`,TYPE = MESSAGE_TYPE_SENT——
     * 旧码不插 Sms.Sent 专用 URI,而是插基础表并写 TYPE 列,InsertNewMessageAction.java:308-314)。
     * read/seen 恒写 1(addMessageToUri 对发送路径硬编码 true,MmsUtils.java:837-838)。
     *
     * @param message 列组见 [SentSmsInsert];[SentSmsInsert.telephonyStatus] 为
     *   [STATUS_NONE] 时不写 STATUS 列(addMessageToUri,MmsUtils.java:842-844);
     *   [SentSmsInsert.threadId] 为 null 时不写 THREAD_ID(MmsUtils.java:848-850)。
     * @return 新行地址(字符串);失败返回 null。
     */
    suspend fun insertSentMessage(message: SentSmsInsert): String?

    /**
     * 发送终态回写既有 telephony 行:TYPE(按 [state] 映射)+ DATE。
     *
     * state → Telephony TYPE 映射照旧 SendMessageAction.java:330-358:
     * 出向在途/成功六态 → MESSAGE_TYPE_SENT;失败两态 → MESSAGE_TYPE_FAILED;
     * 其余(草稿/入向,旧 default 分支)→ MESSAGE_TYPE_ALL 且**不发起更新、直接返回 true**
     * (SendMessageAction.java:362:发送完成度判定只对真实出向行有意义)。
     *
     * @return 更新是否生效(影响行数 == 1;MmsUtils.java:884-887;异常按旧码吞掉返回 false)。
     */
    suspend fun updateSmsSendingStatus(smsMessageUri: String, state: MessageState, dateSentMillis: Long): Boolean

    /**
     * 送达报告回写:STATUS + DATE_SENT(MmsUtils.updateSmsStatusAndDateSent,
     * MmsUtils.java:1122-1136;date_sent 列在 minSdk 26 的 provider 上恒存在,旧码的
     * 运行时探针 hasSmsDateSentColumn 恒真,这里直接写)。
     *
     * @param smsMessageUri null 时 no-op(旧码早退,MmsUtils.java:1124-1126);
     *   [telephonyStatus] 取 [STATUS_COMPLETE] / [STATUS_FAILED] 等 telephony 原始码。
     */
    suspend fun updateSmsDeliveryStatus(smsMessageUri: String?, telephonyStatus: Int, dateSentMillis: Long)

    /**
     * 线程级已读:read=1 且 seen=1("If you read it you saw it",MmsUtils.java:1310),
     * 选择子 `thread_id=? AND date<=? AND read=0`(MmsUtils.java:1312-1320)。
     *
     * 旧码同名操作同时更新 sms 与 mms 两表;本网关按票面只做 SMS 侧,MMS 侧留待彩信票。
     *
     * @return telephony 侧被标记的行数(旧码忽略返回值,这里保留供测试与上层判定)。
     */
    suspend fun markThreadRead(threadId: Long, beforeTimestampMillis: Long): Int

    // ---------------------------------------------------------------------------
    // telephony 原始常量(数值 = android.provider.Telephony.Sms / Telephony.java 契约值;
    // 本模块禁 Android 依赖,按 MessageState 先例以字面量书写)
    // ---------------------------------------------------------------------------

    /**
     * 收到的短信入库参数。
     *
     * @property subId             接收所用订阅 id(旧 SUBSCRIPTION_ID;SmsReceiver.java:134)。
     * @property address           发件方显示地址(旧 Sms.ADDRESS;parseReceivedSmsMessage:996)。
     * @property body              消息正文(多 PDU 已拼接,旧 buildMessageBodyFromPdus:1014-1030)。
     * @property dateMillis        入库时刻(旧 Sms.Inbox.DATE;SmsReceiver.java:127)。
     * @property dateSentMillis    SMSC 侧发出时刻(旧 Sms.DATE_SENT;可 null = 不写该列)。
     * @property read              已读位(旧 Sms.Inbox.READ;ReceiveSmsMessageAction.java:107-111)。
     * @property seen              已看位(旧 Sms.Inbox.SEEN;入向恒 1,ReceiveSmsMessageAction.java:113-114)。
     * @property protocol          协议标识原始码(旧 Sms.PROTOCOL;parseReceivedSmsMessage:1001)。
     * @property subject           伪主题(旧 Sms.SUBJECT;仅非空时旧码才写,:1002-1004)。
     * @property replyPathPresent  回路路径标志(旧 Sms.REPLY_PATH_PRESENT;:1006-1007)。
     * @property serviceCenter     短信中心地址(旧 Sms.SERVICE_CENTER;:1008)。
     * @property errorCode         无线层错误码(旧 Sms.ERROR_CODE;:1010)。
     */
    data class IncomingSms(
        val subId: Int,
        val address: String,
        val body: String,
        val dateMillis: Long,
        val dateSentMillis: Long? = null,
        val read: Boolean = false,
        val seen: Boolean = false,
        val protocol: Int? = null,
        val subject: String? = null,
        val replyPathPresent: Boolean? = null,
        val serviceCenter: String? = null,
        val errorCode: Int? = null,
    )

    /**
     * 发出的短信入库参数(addMessageToUri 列组,MmsUtils.java:827-852)。
     *
     * @property subId           发送所用订阅 id(SUBSCRIPTION_ID)。
     * @property destination     收件方地址(ADDRESS;广播场景为空格拼接的多地址,
     *                           InsertNewMessageAction.java:303)。
     * @property text            正文(BODY)。
     * @property dateMillis      入库时刻(DATE;旧传 message timestamp)。
     * @property threadId        telephony 线程 id(THREAD_ID;null = 不写,交 provider 解析)。
     * @property telephonyStatus telephony 状态码(STATUS;[STATUS_NONE] = 不写该列——
     *                           普通发送路径传 NONE,广播路径传 COMPLETE,
     *                           InsertNewMessageAction.java:313 与 :384)。
     * @property subject         主题(旧发送路径恒传 null,写 NULL;默认保持)。
     */
    data class SentSmsInsert(
        val subId: Int,
        val destination: String,
        val text: String,
        val dateMillis: Long,
        val threadId: Long? = null,
        val telephonyStatus: Int = STATUS_NONE,
        val subject: String? = null,
    )

    companion object {
        /** telephony TYPE:全部(哨兵,不写 TYPE 列时旧码的缺省语义)。 */
        const val MESSAGE_TYPE_ALL: Int = 0

        /** telephony TYPE:已发出(SendMessageAction.java:336/341/346)。 */
        const val MESSAGE_TYPE_SENT: Int = 2

        /** telephony TYPE:发送失败(SendMessageAction.java:351)。 */
        const val MESSAGE_TYPE_FAILED: Int = 5

        /** telephony STATUS:无送达状态(发送中/未定;addMessageToUri 以此判定不写 STATUS)。 */
        const val STATUS_NONE: Int = -1

        /** telephony STATUS:送达完成(ProcessDeliveryReportAction 路径)。 */
        const val STATUS_COMPLETE: Int = 0

        /** telephony STATUS:送达进行中。 */
        const val STATUS_PENDING: Int = 32

        /** telephony STATUS:送达失败。 */
        const val STATUS_FAILED: Int = 64
    }
}
