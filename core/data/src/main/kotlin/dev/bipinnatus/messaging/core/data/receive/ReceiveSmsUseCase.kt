package dev.bipinnatus.messaging.core.data.receive

import android.content.ContentValues
import android.provider.Telephony.Sms
import android.text.TextUtils
import dev.bipinnatus.messaging.core.domain.TelephonySmsGateway
import kotlinx.coroutines.runBlocking

/**
 * SMS 接收入库用例(phase-3 Y4,ADR-0001 绞杀缝的接收侧翻转物):旧
 * `ReceiveSmsMessageAction.executeAction` 的 SMS 主分支(ReceiveSmsMessageAction.java:60-181)
 * 的编排权接收者。
 *
 * ## 用例持有什么 / 委托什么
 *
 * **持有(本类内的纯编排逻辑)**:
 *  - subId 缺省(`Sms.SUBSCRIPTION_ID` 缺失 → 旧 DEFAULT_SELF_SUB_ID = -1,
 *    ReceiveSmsMessageAction.java:67-70);
 *  - 发件人地址缺省(空地址 → legacy unknown-sender 哨兵并回写 values,:72-77);
 *  - read/seen 判定(read = values READ || focused;seen = read || observable || blocked,
 *    :107-110)与 telephony 侧 read 回写、seen 无条件置 1(:111-114——W1c 惊讶点 3:
 *    telephony 行 SEEN=1/READ=0 与 bugle 行 seen/read 不对齐,迁移不得假设对齐);
 *  - 会话短信中心条件(仅 REPLY_PATH_PRESENT=1 且非空才传,:135-139);
 *  - ContentValues → [TelephonySmsGateway.IncomingSms] 的列映射(telephony 收件箱插入面)。
 *
 * **委托([LegacySmsReceiveOperations],零漂移过渡态,Phase 5 随 DB 写路径统一迁移)**:
 *  - bugle 落库事务(参与者三行 / 会话 upsert / 消息 INCOMING_COMPLETE / parts 行 / toast)
 *    ——逐行复用 `BugleDatabaseOperations.*InTransaction` 系列,因而**auto-switch 的
 *    ParticipantRefresh 隐式耦合**(W1c 惊讶点 1:入库瞬间用 SubscriptionInfo 回填 self 的
 *    sim_slot_id,"切换是否发生"由"系统能否报出该订阅"决定)原样保留在 legacy 事务内;
 *  - **conversation_self_id_change 本地广播**(W1c 惊讶点 2:legacy
 *    `updateConversationMetadataInTransaction` 无条件播发、未切换也通告当前 self id)随同一
 *    legacy 方法保留,本用例不做任何再播发;
 *  - 通知本体(接收通知未迁移):`BugleNotifications.update` + provider 播发。
 *
 * ## 与旧路径的对应关系
 *
 * ```
 * ReceiveSmsMessageAction.executeAction            ← 翻转点(:app,薄壳化)
 *   └─ ReceiveSmsUseCase.receive(messageValues)     ← 本类
 *        ├─ resolveIncomingConversation(legacy:sync/thread/blocked/会话 upsert/focus)  [委托]
 *        ├─ read/seen 判定 + values 回写(本类,纯)
 *        ├─ TelephonySmsGateway.insertInbox(telephony 收件箱 insert)                   [X3 网关]
 *        ├─ insertIncomingSmsInTransaction(bugle 事务:INCOMING_COMPLETE/三行/auto-switch)
 *        │    [委托;广播随 updateConversationMetadataInTransaction 无条件播发]
 *        └─ notifyReceiveHandled(BugleNotifications + provider notifies)               [委托]
 *   └─ (action 侧保留)ProcessPendingMessagesAction.scheduleProcessPendingMessagesAction(
 *        false, this) —— 排队扳机仍以**正在执行的 action** 为 MMS background-work 载体
 *        (SendMessageAction.queueAction 会 requestBackgroundWork 挂到载体上,新造 action
 *        会丢工作),且仅主 user 分支执行(ReceiveSmsMessageAction.java:166-167)。
 * ```
 *
 * MMS 接收分支(ReceiveMmsMessageAction/WAP push/下载)**不在本票范围**(Phase 4),零接触。
 *
 * 线程模型:调用方为 legacy 工作线程(ActionService worker / 测试 worker);[telephonyInsert]
 * 的挂起网关在本方法内以 runBlocking 收口(与旧码同为同步方法体,Phase 5 用例全协程化时
 * 该收口自然消失)。
 */
class ReceiveSmsUseCase(
    private val legacy: LegacySmsReceiveOperations,
    private val gateway: TelephonySmsGateway,
) {

    /**
     * 执行一条收到的 SMS 的入库(旧 ReceiveSmsMessageAction SMS 主分支语义)。
     *
     * @param messageValues `SmsReceiver.deliverSmsMessages` 组包的 ContentValues
     *   (MmsUtils.parseReceivedSmsMessage + 四个 put,SmsReceiver.java:119-132);本方法按旧码
     *   原样回写 READ/SEEN/ADDRESS/THREAD_ID。
     * @return [ReceiveSmsUseCaseResult](subId 供载体 action 的排队扳机使用;inserted 供其
     *   区分主/secondary user 分支)。
     */
    fun receive(messageValues: ContentValues): ReceiveSmsUseCaseResult {
        // Get the SIM subscription ID(ReceiveSmsMessageAction.java:67-70;缺省 = -1)。
        val subId = messageValues.getAsInteger(Sms.SUBSCRIPTION_ID) ?: LEGACY_DEFAULT_SELF_SUB_ID

        // Make sure we have a sender address(:72-77;哨兵地址来自 legacy,locale 契约不收编)。
        var address = messageValues.getAsString(Sms.ADDRESS)
        if (TextUtils.isEmpty(address)) {
            address = legacy.unknownSenderDestination
            messageValues.put(Sms.ADDRESS, address)
        }

        // 前置解析(sync/thread/blocked/会话 upsert/focus)——顺序即旧码 :78-98。
        val received = messageValues.getAsLong(Sms.DATE) ?: 0L
        val resolved = legacy.resolveIncomingConversation(address, subId, received)
        messageValues.put(Sms.THREAD_ID, resolved.threadId) // 旧 :89 的 values 回写

        val inserted: Boolean
        var messageId: String? = null
        if (!legacy.isSecondaryUser()) {
            // Only the primary user inserts(旧 :100-114;secondary user 只走通知)。
            // 旧接收链(SmsReceiver)恒预填 READ;其他入口(调试注入)缺键时按未读。
            val read = (messageValues.getAsBoolean(Sms.Inbox.READ) ?: false) ||
                resolved.inFocusedConversation
            // If you have read it you have seen it
            val seen = read || resolved.inObservableConversation || resolved.blocked
            messageValues.put(Sms.Inbox.READ, if (read) 1 else 0)
            // incoming messages are marked as seen in the telephony db(telephony SEEN 恒 1,
            // 与 bugle 行的 seen/read 无对齐关系——W1c 惊讶点 3)。
            messageValues.put(Sms.Inbox.SEEN, 1)

            // Insert into telephony(旧 :117-127 的 ContentResolver.insert → X3 网关;返回
            // null = telephony insert 失败,旧码同样继续落 bugle 行,uri 记 null)。
            val telephonyUri = runBlocking {
                gateway.insertInbox(messageValues.toIncomingSms(subId, read, resolved.threadId))
            }

            // bugle 落库事务(旧 :140-161;参与者三行/会话 upsert/INCOMING_COMPLETE/
            // auto-switch/无条件广播/toast 全部在 legacy 事务方法内,零漂移)。
            messageId = legacy.insertIncomingSmsInTransaction(
                IncomingSmsBugleWrite(
                    sender = resolved.sender,
                    selfSubId = subId,
                    telephonyUri = telephonyUri,
                    conversationId = resolved.conversationId,
                    text = messageValues.getAsString(Sms.BODY) ?: "",
                    subject = messageValues.getAsString(Sms.SUBJECT),
                    sentTimestampMillis = messageValues.getAsLong(Sms.DATE_SENT) ?: 0L,
                    receivedTimestampMillis = received,
                    seen = seen,
                    read = read,
                    keepArchived = resolved.blocked,
                    // Only set service center if message REPLY_PATH_PRESENT = 1(旧 :135-139)。
                    smsServiceCenter = conversationServiceCenter(messageValues),
                ),
            )
            inserted = true
        } else {
            inserted = false
        }

        // Show a notification ...(旧 :174-178;主/secondary user 都走,顺序照旧)
        legacy.notifyReceiveHandled(resolved.conversationId)

        return ReceiveSmsUseCaseResult(
            subId = subId,
            inserted = inserted,
            conversationId = resolved.conversationId,
            messageId = messageId,
        )
    }

    /**
     * ContentValues → 网关入库参数的列映射。键存在性逐列守护(旧 values 组包里
     * PROTOCOL/SUBJECT/REPLY_PATH_PRESENT/SERVICE_CENTER/ERROR_CODE/DATE_SENT 都是条件列,
     * MmsUtils.parseReceivedSmsMessage,MmsUtils.java:991-1011;含键才写列的语义由
     * "containsKey → 值,缺键 → null(不写列)"保留)。
     */
    private fun ContentValues.toIncomingSms(
        subId: Int,
        read: Boolean,
        threadId: Long,
    ): TelephonySmsGateway.IncomingSms = TelephonySmsGateway.IncomingSms(
        subId = subId,
        address = getAsString(Sms.ADDRESS) ?: "",
        body = getAsString(Sms.BODY) ?: "",
        dateMillis = getAsLong(Sms.Inbox.DATE) ?: 0L,
        dateSentMillis = if (containsKey(Sms.DATE_SENT)) getAsLong(Sms.DATE_SENT) else null,
        read = read,
        // telephony 收件箱行的 SEEN 恒 1(旧 :114;bugle 行另用判定的 seen,两者不对齐)。
        seen = true,
        protocol = if (containsKey(Sms.PROTOCOL)) getAsInteger(Sms.PROTOCOL) else null,
        subject = getAsString(Sms.SUBJECT),
        replyPathPresent = if (containsKey(Sms.REPLY_PATH_PRESENT)) {
            getAsInteger(Sms.REPLY_PATH_PRESENT) == 1
        } else {
            null
        },
        serviceCenter = getAsString(Sms.SERVICE_CENTER),
        errorCode = if (containsKey(Sms.ERROR_CODE)) getAsInteger(Sms.ERROR_CODE) else null,
        threadId = threadId,
    )

    /** 会话短信中心条件(旧 ReceiveSmsMessageAction.java:133-139 的原样判定)。 */
    private fun conversationServiceCenter(messageValues: ContentValues): String? {
        val pathPresent = messageValues.getAsInteger(Sms.REPLY_PATH_PRESENT)
        val smsServiceCenter = messageValues.getAsString(Sms.SERVICE_CENTER)
        return if (pathPresent != null && pathPresent == 1 && !TextUtils.isEmpty(smsServiceCenter)) {
            smsServiceCenter
        } else {
            null
        }
    }

    private companion object {
        /**
         * 旧 `ParticipantData.DEFAULT_SELF_SUB_ID`(ParticipantData.java:64,-1;域外 legacy
         * 契约值,按 QueueDao 的状态码先例以字面量承载,不收编进 domain)。
         */
        const val LEGACY_DEFAULT_SELF_SUB_ID = -1
    }
}

/**
 * [ReceiveSmsUseCase.receive] 的结果(载体 action 的扳机分支输入)。
 *
 * @property subId           生效订阅 id(缺省回填后)。
 * @property inserted        是否执行了主 user 落库分支(secondary user = false:旧码该分支
 *                           不 schedule 排队扳机,ReceiveSmsMessageAction.java:168-173)。
 * @property conversationId  会话 id。
 * @property messageId       新 bugle 消息行 id(未落库为 null)。
 */
data class ReceiveSmsUseCaseResult(
    val subId: Int,
    val inserted: Boolean,
    val conversationId: String,
    val messageId: String?,
)
