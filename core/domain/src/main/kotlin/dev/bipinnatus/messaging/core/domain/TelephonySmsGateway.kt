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
 * | [querySmsInWindow] / [countSmsInWindow] | SyncCursorPair.java:92-97/:660-668(远端光标/计数) | 同步窗口读面(X4 扩展,X3 后续票让位——见读面 KDoc) |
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
     * ERROR_CODE。Y4 起补写 THREAD_ID:旧 action 在插入前解析线程 id 并写入同一 ContentValues
     * (ReceiveSmsMessageAction.java:88-89,值经 `MmsSmsUtils.Threads.getOrCreateThreadId`
     * 查询 telephony;W1c 测试锁定该列随收件箱行落库),故 [IncomingSms.threadId] 非 null 时
     * 必须写入(X3 首版"不写 THREAD_ID"的注释与 ReceiveSmsMessageAction 路径不符,此处勘误)。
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
     * 旧 updateSmsReadStatus 同名操作**同时更新 sms 与 mms 两表**(MmsUtils.java:350-377,
     * mms 侧 date 列为秒、入参毫秒/1000)——X3 首版按票面只做 SMS 侧,S12 会话级标已读
     * 消费时补齐 MMS 腿收口。
     *
     * @return telephony **SMS 侧**被标记的行数(mms 侧行数旧码同样忽略;保留供测试)。
     */
    suspend fun markThreadRead(threadId: Long, beforeTimestampMillis: Long): Int

    /**
     * 删 telephony 线程(S12 会话删除的 telephony 腿;旧 MmsUtils.deleteThread,
     * MmsUtils.kt:754-764):`Telephony.Threads.CONTENT_URI` 按 id 删,provider 级联
     * sms/mms 行;cutoff < MAX_VALUE 时带 `date<=?` 选择子(只删截止前的消息)。
     *
     * @return 删除行数(旧码仅记日志,这里保留供测试与日志面)。
     */
    suspend fun deleteTelephonyThread(threadId: Long, cutoffTimestampMillis: Long): Int

    // ---------------------------------------------------------------------------
    // 读面(phase-2 X4 扩展;X3 后续票让位——X3 报告 §2 跨切决策末条明言
    // "X4 的 telephony 读面不在本票……留给 X4 按其锁定语义自定",本节即该让位的落点。
    // 语义权威 = SyncCursorPair 的远端光标:src/com/android/messaging/datamodel/action/
    // SyncCursorPair.java,下称 SyncCursorPair.java)
    // ---------------------------------------------------------------------------

    /**
     * 读取同步窗口内的可同步 SMS 行(SyncCursorPair 远端查询的批量等价物)。
     *
     * 旧远端 SMS 选择子由两部分拼成(SyncCursorPair.java:92-97 → getTimeConstrainedQuery
     * :579-594):
     *  - 类型过滤 `type IN (1, 4, 6, 5, 2)`(MmsUtils.REMOTE_SMS_SELECTION,MmsUtils.java:146-154:
     *    INBOX/OUTBOX/QUEUED/FAILED/SENT,"Sync all remote messages apart from drafts");
     *  - 窗口过滤:date >= from(date >= from 仅当 from > 0)/ date < to(仅当 to > 0)——
     *    **哨兵语义照旧**:from <= 0 视为无下界、to <= 0 视为无上界(含 0:旧判定是严格
     *    `> 0`,to = 0 同样不过滤),全量同步以 from = -1 表达无下界。
     *
     * 排序照旧 `date DESC`(SyncCursorPair.java:325),双游标合并的远端侧即此序。
     * MMS 侧的秒级换算((lower+999)/1000,SyncCursorPair.java:101-102)不适用本方法
     * (SMS 的 date 恒毫秒,旧码亦不换算)。
     *
     * @return 窗口内行,按 date 降序;[TelephonySmsRecord.uri] 为
     *   `content://sms/<_id>`(旧 SmsMessage.mUri 的构造方式)。
     */
    suspend fun querySmsInWindow(fromMillis: Long, toMillis: Long): List<TelephonySmsRecord>

    /**
     * 统计同步窗口内的可同步 SMS 行数(SyncCursorPair.isSynchronized 的远端计数,
     * SyncCursorPair.java:660-668:COUNT 投影 + 同一选择子)。类型过滤与窗口哨兵语义
     * 与 [querySmsInWindow] 完全一致;独立成计数方法是为避免全量入口检查(-1..lower 的
     * 大窗口)为取一个 count 而加载全部行(旧码即以 COUNT 投影实现)。
     */
    suspend fun countSmsInWindow(fromMillis: Long, toMillis: Long): Int

    // ---------------------------------------------------------------------------
    // 读面(MMS 侧,S6/C2 扩展)。语义权威 = SyncCursorPair.RemoteCursorsIterator 的
    // MMS 光标(SyncCursorPair.java:429-545)+ SyncMessagesAction.loadMmsParts /
    // setMmsSenders(SyncMessagesAction.java:518-602)+ MmsUtils.getRecipientsByThread
    // (MmsUtils.java:702-772)。C2 勘记 1(X4 数据丢失隐患):本地过滤
    // `sms_message_uri NOT NULL` 同时命中 MMS 本地行(MMS 也存 content://mms/N 到该列),
    // 远端若只查 SMS 会把全部本地 MMS 行判"本地独有"误删——MMS 读面即该隐患的修复面。
    // ---------------------------------------------------------------------------

    /**
     * 读取同步窗口内的可同步 MMS 行(SyncCursorPair 远端 MMS 查询的批量等价物)。
     *
     * 类型过滤照旧(REMOTE_MMS_SELECTION,MmsUtils.java:156-167):
     * `msg_box IN (INBOX=1, OUTBOX=4, SENT=2, FAILED=5)` 且
     * `m_type IN (SEND_REQ=128, NOTIFICATION_IND=130, RETRIEVE_CONF=132)`。
     *
     * 窗口过滤做 **毫秒→秒换算**(SyncCursorPair.java:101-102):
     * `(bound < 0) ? bound : (bound + 999) / 1000`(0 归 0,负哨兵直通),再按旧
     * `getTimeConstrainedQuery`(SyncCursorPair.java:579-594)语义:**> 0** 才生成
     * `date >= from` / `date < to`(MMS 的 date 列为秒)。
     *
     * 排序照旧 `date DESC`(SyncCursorPair.java:325)——双流归并的 MMS 侧即此序
     * (同时间戳时 SMS 优先,见 RemoteCursorsIterator.next :485-505 的 `>=`)。
     *
     * @return 窗口内行,按 date 降序;[MmsRecord.uri] 为 `content://mms/<_id>`。
     *   **subId 为 telephony 行的原始 sub_id 列值**——旧码在此处经
     *   getEffectiveIncomingSubIdFromSystem(PhoneUtils.java:252-263)做负值→默认订阅
     *   映射,新栈保持与 [querySmsInWindow] 相同的原始透传(X4 已锁定的 SMS 语义),
     *   差异登记于 C2 报告(Robolectric/单卡默认场景两者等价)。
     */
    suspend fun queryMmsInWindow(fromMillis: Long, toMillis: Long): List<MmsRecord>

    /**
     * 统计同步窗口内的可同步 MMS 行数(SyncCursorPair.isSynchronized 的远端 MMS 计数,
     * SyncCursorPair.java:669-677;remoteCount = smsCount + mmsCount 于 :678 合成)。
     * 类型过滤与窗口换算语义与 [queryMmsInWindow] 完全一致。
     */
    suspend fun countMmsInWindow(fromMillis: Long, toMillis: Long): Int

    /**
     * 批量读取一组 MMS 的部件(SyncMessagesAction.loadMmsParts,SyncMessagesAction.java:
     * 518-561 的批量等价物;旧每批 `ct != 'application/smil' AND mid IN (...)`,分批
     * MAX_IDS_PER_QUERY = 128)。列组 = DatabaseMessages.MmsPart.PROJECTION 五列
     * (DatabaseMessages.java:533-539:_id/mid/chset/ct/text)。
     *
     * **不加载媒体**(旧 loadMedia=false,:546-550 的延迟加载注释同源):[MmsPartRecord.text]
     * 为 telephony `text` 列原始值(嵌入文本类型的真实文本;文件型部件该列为 null——
     * 旧码此时会开流读文件,新栈不做,差异登记于 C2 报告)。
     *
     * @return 与入参消息 id 对应的全部非 SMIL 部件行(不分消息归组,调用方按
     *   [MmsPartRecord.messageId] 归组)。
     */
    suspend fun queryMmsParts(messageIds: List<Long>): List<MmsPartRecord>

    /**
     * 读取一条 MMS 的发件人地址(群发场景;SyncMessagesAction.getMmsSender,
     * SyncMessagesAction.java:590-602 → MmsUtils.getMmsSender,MmsUtils.java:1459-1484 的
     * addr 表查询腿:查 `content://mms/<id>/addr`,`type = FROM(137)`,取 address 列并按
     * MmsAddr 语义解码(DatabaseMessages.java:886-903:PduPersister 以 ISO_8859_1 存储,
     * 以行内 charset 列解码还原)。1:1 会话的发件人短路(recipients 唯一即发件人)由
     * 调用方实现——旧 MmsUtils.getMmsSender :1463-1465。
     *
     * @return 解码后的发件人地址;无 addr 行(null 游标/空结果)返回 null(调用方按
     *   unknown sender 兜底,SyncMessagesAction.java:577-581)。
     */
    suspend fun queryMmsSenderAddress(mmsId: Long): String?

    /**
     * 读取一个 telephony 线程的收件人地址列表(MmsUtils.getRecipientsByThread,
     * MmsUtils.java:702-772):查 `content://mms-sms/conversations`(simple=true,同旧
     * ALL_THREADS_URI)按 `_id=?` 取 recipient_ids(空格分隔的 canonical-address id 串),
     * 逐个查 `content://mms-sms/canonical-address/<id>` 取地址(空地址跳过,MmsUtils.java:
     * 737-772)。threadId <= 0 或线程行缺失 → 空表(旧返回 null,归一化)。
     *
     * **全空回退 unknown sender 的语义归调用方**(ThreadInfoCache.getThreadRecipients,
     * SyncManager.java:443-451),本方法不做兜底。
     */
    suspend fun getRecipientsByThread(threadId: Long): List<String>

    /**
     * 按单个收件人取或建 telephony 线程 id(S6/C4 接收链读面;旧
     * `MmsSmsUtils.Threads.getOrCreateThreadId(context, recipient)`,MmsSmsUtils.java:
     * 168-176 → 178-209):查 `content://mms-sms/threadID?recipient=<地址>`(邮箱先剥
     * `Name <addr>` 外壳取 addr-spec,:184-190)取首行 `_id`。查询失败或空结果 → 抛
     * IllegalArgumentException("Unable to find or allocate a thread ID.",旧 :207-209;
     * 调用方不捕获,与旧接收链同语义)。
     */
    suspend fun getOrCreateThreadId(recipient: String): Long

    /**
     * 多收件人线程 id(S9/T3.1:旧 MmsUtils.getOrCreateThreadId(context, recipientList)
     * 的网关面;content://mms-sms/threadID 逐收件人 recipient 查询参数)。失败(提供者
     * 不可达/空收件人)按旧返回 -1(发送链的 threadId<0 失败腿;与单收件人重载的抛
     * IAE 接收链语义各自保形)。
     */
    suspend fun getOrCreateThreadId(recipients: List<String>): Long

    /**
     * 删 telephony 消息行(S9/T3.2:旧 MmsUtils.deleteMessage,MmsUtils.kt:771-774;
     * content://sms|content://mms 行地址直删)。返回删除行数。
     */
    suspend fun deleteTelephonyMessage(uri: String): Int

    /**
     * telephony 侧 SMS 行的最小领域记录(X4 扫描所需列;旧行模型 =
     * `DatabaseMessages.SmsMessage`,src/com/android/messaging/sms/DatabaseMessages.java)。
     *
     * @property uri           行地址 `content://sms/<_id>`(旧 mUri;也是 equals 锚——
     *                         旧 DatabaseMessage.equals 仅比较 uri,DatabaseMessages.java:66-81)。
     * @property threadId      telephony 线程 id(旧 mThreadId;会话编排归后续票,先随行承载)。
     * @property address       发件/收件方地址(旧 mAddress;可为 null,storeSms 以
     *                         unknown sender 兜底,SyncMessageBatch.java:133-137)。
     * @property body          正文(旧 mBody;可为 null,storeSms 补空串,:127-131)。
     * @property dateMillis    行时刻(旧 mTimestampInMillis,列 date;同步窗口/批次推进的基准)。
     * @property dateSentMillis SMSC 发出时刻(旧 mTimestampSentInMillis,列 date_sent;可 null)。
     * @property type          telephony 行类型(TYPE;INBOX=1/SENT=2/OUTBOX=4/FAILED=5/QUEUED=6)。
     * @property status        telephony 送达状态(STATUS;bugleStatusForSms 判定输入)。
     * @property subId         订阅 id(SUBSCRIPTION_ID;旧 mSubId)。
     * @property read          已读位(旧 mRead)。
     * @property seen          已看位(旧 mSeen)。
     */
    data class TelephonySmsRecord(
        val uri: String,
        val threadId: Long,
        val address: String?,
        val body: String?,
        val dateMillis: Long,
        val dateSentMillis: Long?,
        val type: Int,
        val status: Int,
        val subId: Int,
        val read: Boolean,
        val seen: Boolean,
    )

    /**
     * telephony 侧 MMS 行的最小领域记录(S6/C2;旧行模型 =
     * `DatabaseMessages.MmsMessage`,src/com/android/messaging/sms/DatabaseMessages.java:
     * 248-527,投影 :272-300)。
     *
     * @property uri             行地址 `content://mms/<_id>`(旧 mUri;也是扫描判等锚——
     *                           旧 DatabaseMessage.equals 仅比 uri,DatabaseMessages.java:66-81)。
     * @property id              mms._id(parts 批量查询的 mid 键;旧 getId :421-423)。
     * @property threadId        telephony 线程 id(旧 mThreadId;会话编排键)。
     * @property subId           订阅 id(SUBSCRIPTION_ID;原始透传,见 [queryMmsInWindow])。
     * @property type            消息框(msg_box;旧 mType,出向判定输入 :229)。
     * @property mType           PDU 消息类型(m_type;NOTIFICATION_IND 判定输入 :230-231)。
     * @property dateMillis      行时刻(`date` 秒 × 1000,旧 mTimestampInMillis :348)。
     * @property sentMillis      发出时刻(`date_sent` 秒 × 1000,旧 mSentTimestampInMillis :349)。
     * @property subject         主题 **原始列值**(旧在 load :336-345 解码;新栈把解码留在
     *                           落库侧,列值原样上抛以保持网关只读不译)。
     * @property subjectCharset  主题字符集 MIB 枚举(sub_cs;旧 mSubjectCharset :337)。
     * @property read            已读位(旧 mRead :353)。
     * @property seen            已看位(旧 mSeen :354)。
     * @property contentLocation 下载地址(ct_l;旧 mContentLocation :355)。
     * @property transactionId   事务 id(tr_id;旧 mTransactionId :356)。
     * @property priority        优先级(pri;旧 mPriority :351)。
     * @property expirySeconds   过期时刻(exp,秒;旧乘 1000 落库 :358,新栈落库侧同乘)。
     * @property responseStatus  发送响应状态(resp_st;旧 mResponseStatus :359)。
     * @property retrieveStatus  取回状态(retr_st;旧 mRetrieveStatus :360)。
     * @property messageSize     消息大小(m_size;旧 mSize;<= 0 时落库侧按部件尺寸折算,
     *                           DatabaseMessages.java:399-414)。
     */
    data class MmsRecord(
        val uri: String,
        val id: Long,
        val threadId: Long,
        val subId: Int,
        val type: Int,
        val mType: Int,
        val dateMillis: Long,
        val sentMillis: Long,
        val subject: String?,
        val subjectCharset: Int,
        val read: Boolean,
        val seen: Boolean,
        val contentLocation: String?,
        val transactionId: String?,
        val priority: Int,
        val expirySeconds: Long,
        val responseStatus: Int,
        val retrieveStatus: Int,
        val messageSize: Long,
    )

    /**
     * telephony 侧 MMS 部件行(DatabaseMessages.MmsPart 的投影五列,DatabaseMessages.java:
     * 533-539;旧 load :563-589)。
     *
     * @property partId      part._id(dataUri 的数字段;旧 mRowId)。
     * @property messageId   所属 MMS 的 mid(旧 mMessageId;调用方归组键)。
     * @property contentType MIME 类型(ct;旧 mContentType)。
     * @property text        文本列原始值(text;嵌入文本类型才有值,见 [queryMmsParts])。
     * @property charset     文本字符集 MIB 枚举(chset;旧 mCharset,文本解码输入)。
     * @property dataUri     部件内容地址 `content://mms/part/<partId>`(旧 getDataUri :758-760)。
     */
    data class MmsPartRecord(
        val partId: Long,
        val messageId: Long,
        val contentType: String?,
        val text: String?,
        val charset: Int,
        val dataUri: String,
    )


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
     * @property threadId          telephony 线程 id(旧 Sms.THREAD_ID;Y4 起随收件箱行写入,
     *                             ReceiveSmsMessageAction.java:88-89;null = 不写该列)。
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
        val threadId: Long? = null,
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

        // ---- MMS 原始常量(S6/C2;android.provider.Telephony.Mms / PduHeaders 契约值)----

        /** MMS 消息框:收件(Telephony.Mms.MESSAGE_BOX_INBOX;出向判定 SyncMessageBatch.java:229)。 */
        const val MESSAGE_BOX_INBOX: Int = 1

        /** MMS 消息框:已发(Telephony.Mms.MESSAGE_BOX_SENT)。 */
        const val MESSAGE_BOX_SENT: Int = 2

        /** MMS 消息框:发件箱在途(Telephony.Mms.MESSAGE_BOX_OUTBOX)。 */
        const val MESSAGE_BOX_OUTBOX: Int = 4

        /** MMS 消息框:发送失败(Telephony.Mms.MESSAGE_BOX_FAILED)。 */
        const val MESSAGE_BOX_FAILED: Int = 5

        /** PDU 消息类型:发送请求(PduHeaders.MESSAGE_TYPE_SEND_REQ;REMOTE_MMS_SELECTION)。 */
        const val MMS_MESSAGE_TYPE_SEND_REQ: Int = 128

        /** PDU 消息类型:下载通知(PduHeaders.MESSAGE_TYPE_NOTIFICATION_IND;MmsUtils.java:1512-1513)。 */
        const val MMS_MESSAGE_TYPE_NOTIFICATION_IND: Int = 130

        /** PDU 消息类型:取回确认(PduHeaders.MESSAGE_TYPE_RETRIEVE_CONF;REMOTE_MMS_SELECTION)。 */
        const val MMS_MESSAGE_TYPE_RETRIEVE_CONF: Int = 132

        /** MMS addr 表 type 列的"发件人"值(PduHeaders.FROM = 137;MmsUtils.java:1473)。 */
        const val MMS_ADDR_TYPE_FROM: Int = 137
    }
}
