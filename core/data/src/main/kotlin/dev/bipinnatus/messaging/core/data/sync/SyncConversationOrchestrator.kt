package dev.bipinnatus.messaging.core.data.sync

import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.provider.ContactsContract
import android.telephony.SmsManager
import androidx.room.withTransaction
import com.google.i18n.phonenumbers.NumberParseException
import com.google.i18n.phonenumbers.PhoneNumberUtil
import com.google.i18n.phonenumbers.PhoneNumberUtil.PhoneNumberFormat
import dev.bipinnatus.messaging.core.data.BugleDatabase
import dev.bipinnatus.messaging.core.domain.SelfIdAutoSwitch
import dev.bipinnatus.messaging.core.domain.TelephonySmsGateway
import java.util.Locale

/**
 * 同步侧会话/参与者编排器(S6/C2):旧 `SyncManager.ThreadInfoCache` +
 * `BugleDatabaseOperations` 中被 SyncMessageBatch 消费的那组编排算法的 Kotlin/Room 移植,
 * 供 [dev.bipinnatus.messaging.core.data.RoomSyncService.applyBatch] 与 C4 接收路径复用。
 *
 * 全部方法要求运行在 Room 事务内(`withTransaction`;旧码以
 * `Assert.isTrue(db.inTransaction())` 表达同一纪律)。SQL 经 `openHelper.writableDatabase`
 * 直书 —— 与旧 DatabaseWrapper 的 rawQuery/insert/delete 一一同型,行号锚点逐处标注。
 *
 * **每次 sync run 新建一个实例**(票面勘记 3):实例即 ThreadInfoCache 等价物
 * (threadId→conversationId、threadId→recipients、archived 集合)与旧
 * `sNormalizedPhoneNumberToParticipantIdCache` 进程级缓存的 run 级替代——
 * 跨 run 不复用(旧缓存只是只读语义下的加速,行为等价)。
 *
 * **登记差异(票面勘记 3 + C2/C4 报告)**:
 *  - 参与者创建时的内联联系人刷新(ParticipantRefresh.refreshParticipant,
 *    BugleDatabaseOperations.java:1599-1602)→ C4 起 [participantInitializer] 钩子承接
 *    (接收链注入 [dev.bipinnatus.messaging.core.data.participant.ParticipantRefresher];
 *    sync 链的注入闭合计入 C5);
 *  - auto-switch 命中后的 UI 广播(broadcastConversationSelfIdChange,
 *    BugleDatabaseOperations.java:553-554)→ 决策本体已下沉 core/domain 的
 *    SelfIdAutoSwitch;广播由接收链用例在元数据刷新后显式触发(接收面特征测试锁定的
 *    无条件广播语义),sync 链仍不广播——现代 UI 走 Room Flow 自动刷新;
 *  - 会话名/头像更新后的 Widget 广播(WidgetConversationProvider.notifyConversationRenamed,
 *    BugleDatabaseOperations.java:803-804)不做(S4 已由 Glance 接管);
 *  - ThreadInfoCache.getOrCreateConversation 的 customization 参数(库升级恢复归档态,
 *    SyncMessageBatch.java:147-148)恒为 false/无——现代栈无该恢复面。
 */
// 旧 MessageData 状态常量(MessageData.kt:610-624;T3.2/T3.3 消息写路径所需)。
private const val OUTGOING_COMPLETE = 1 // BUGLE_STATUS_OUTGOING_COMPLETE
private const val OUTGOING_DRAFT = 3 // BUGLE_STATUS_OUTGOING_DRAFT
private const val OUTGOING_YET_TO_SEND = 4 // BUGLE_STATUS_OUTGOING_YET_TO_SEND
private const val INCOMING_RETRYING_MANUAL_DOWNLOAD = 102 // BUGLE_STATUS_INCOMING_RETRYING_MANUAL_DOWNLOAD
private const val OUTGOING_FAILED = 8 // BUGLE_STATUS_OUTGOING_FAILED
private const val INCOMING_YET_TO_MANUAL_DOWNLOAD = 101 // BUGLE_STATUS_INCOMING_YET_TO_MANUAL_DOWNLOAD
private const val INCOMING_DOWNLOAD_FAILED = 106 // BUGLE_STATUS_INCOMING_DOWNLOAD_FAILED

class SyncConversationOrchestrator(
    private val database: BugleDatabase,
    private val gateway: TelephonySmsGateway,
    /**
     * 订阅 → SIM 国家码(旧 PhoneUtils.getSimCountry,PhoneUtils.java:96-106)。
     * 生产由 DataModule 接 SubscriptionManager;默认 null = 无 SIM 国别信息,规范化
     * 直接走系统 locale 回退(旧 getSimOrDefaultLocaleCountry 的回退腿,PhoneUtils.java:
     * 417-423;缺省降级的差异登记于 C2 报告)。
     */
    private val simCountryForSub: (Int) -> String? = { null },
    /**
     * 系统默认 SMS 订阅 id(旧 PhoneUtils.getDefaultSmsSubscriptionId,PhoneUtils.java:
     * 221-228;静态 SmsManager,免 Context)。负值归 -1 的旧语义在 [SyncPhoneCodec.
     * effectiveSubId] 复刻。
     */
    private val defaultSmsSubscriptionId: () -> Int = { SmsManager.getDefaultSmsSubscriptionId() },
    /**
     * 参与者创建时的行级刷新钩子(S6/C4 注入,闭合 C2 登记差异 1):插入 participants 前
     * 对 contactId 未解析的壳跑一次刷新(旧 getOrCreateParticipantInTransaction 的
     * `ParticipantRefresh.refreshParticipant`,BugleDatabaseOperations.java:1599-1602)。
     * 生产 = [dev.bipinnatus.messaging.core.data.participant.ParticipantRefresher] 的
     * refreshParticipant(self → SubscriptionInfo 号码/槽位 + CP2 profile,他人 → CP2
     * 联系人匹配);缺省恒等(sync 路径 C2 形态,刷新闭合计入 C5)。
     */
    private val participantInitializer: (SyncParticipant) -> SyncParticipant = { it },
    /**
     * 本机(各活动订阅)规范化号码集(旧 PhoneUtils.getNormalizedSelfNumbers,
     * PhoneUtils.kt:286-292;S9/T3.1 发送链 sanitize 的 self 剔除源)。生产 =
     * ParticipantRefresher.normalizedSelfNumbers(per-sub 覆盖偏好优先 +
     * SubscriptionInfo 号码,canonicalForSelf 同一规范化);缺省空集 = 不剔除
     * (sync/接收链无 sanitize 面)。
     */
    private val normalizedSelfNumbers: () -> Set<String> = { emptySet() },
    /**
     * 次用户判定(旧 OsUtil.isSecondaryUser,MessageData.canRedownloadMessage :288-292
     * 的门:次用户不可手动下载彩信)。生产 = UserManager.isSystemUser 的反例;缺省恒否。
     */
    private val isSecondaryUser: () -> Boolean = { false },
    /**
     * 默认短信应用门(S11/T11.3):非默认时发送早退不落行(旧行为 = UI 禁发,队列
     * 扳机有默认应用门;本门兜住一切绕过 UI 的入口,消除"入队但永不排水"的滞留面)。
     * 缺省恒 true(既有测试零改)。
     */
    private val defaultSmsAppGate: dev.bipinnatus.messaging.core.domain.DefaultSmsAppGate =
        dev.bipinnatus.messaging.core.domain.DefaultSmsAppGate { true },
    /**
     * 新消息落库的同步脏标记(旧 SyncAccess.onNewMessageInserted;发送链广播/逐收件人行
     * 落 telephony 后、本地事务前调用,旧 InsertNewMessageAction :228/:282 同位)。
     * 缺省空实现(测试面)。
     */
    private val onNewMessageInserted: (Long) -> Unit = {},
    /**
     * 草稿孤儿附件文件回收(旧 MessagePartData.destroySync :333-339 = scratch uri
     * contentResolver 删;T3.3 清草稿/写草稿的孤儿腿)。缺省空实现(测试面)。
     */
    private val deleteOrphanAttachments: (List<String>) -> Unit = {},
) {

    private val db get() = database.openHelper.writableDatabase

    /** 编解码器(刷新面复用同一 SIM 国别源;内部可见,避免第二份 codec 实例)。 */
    internal val phoneCodec: SyncPhoneCodec get() = phone

    // ---- ThreadInfoCache 等价物(SyncManager.java:362-455;run 级,见类 KDoc)----

    /** 旧 mThreadToConversationId(:364)。 */
    private val threadToConversationId = HashMap<Long, Long>()

    /** 旧 mThreadToRecipients(:367)。 */
    private val threadToRecipients = HashMap<Long, List<String>>()

    /** 旧 mArchivedConversations(:370)。 */
    private val archivedConversations = HashSet<Long>()

    /** 旧 sNormalizedPhoneNumberToParticipantIdCache(BugleDatabaseOperations.java:70-71)。 */
    private val participantIdCache = HashMap<String, Long>()

    private val phone = SyncPhoneCodec(
        simCountryForSub = { simCountryForSub(it) },
        defaultSmsSubscriptionId = { defaultSmsSubscriptionId() },
    )

    // ---------------------------------------------------------------------------
    // 收件人(ThreadInfoCache.getThreadRecipients,SyncManager.java:434-454)
    // ---------------------------------------------------------------------------

    /**
     * 线程收件人(带缓存 + unknown sender 兜底):缓存只存非空结果(:438-440);查不到
     * (网关空表)→ unknown sender 单元素表(:443-451),**兜底结果不入缓存**(与旧一致:
     * 旧只缓存 MmsUtils.getRecipientsByThread 的非空返回)。
     */
    suspend fun getThreadRecipients(threadId: Long): List<String> {
        threadToRecipients[threadId]?.let { return it }
        val recipients = gateway.getRecipientsByThread(threadId)
        if (recipients.isNotEmpty()) {
            threadToRecipients[threadId] = recipients
            return recipients
        }
        // SyncManager.java:443-451:收件人信息损坏时以 unknown sender 兜底尽力导入。
        return listOf(SyncParticipant.UNKNOWN_SENDER_DESTINATION)
    }

    // ---------------------------------------------------------------------------
    // 会话 get-or-create(ThreadInfoCache.getOrCreateConversation,
    // SyncManager.java:393-427 + BugleDatabaseOperations.getOrCreateConversation:205-237)
    // ---------------------------------------------------------------------------

    /**
     * 按线程 id 取或建会话。缓存命中直接返回(:399-402);未命中 → 收件人 → 参与者列表 →
     * 查既有会话(sms_thread_id)→ 无则建(默认 self + 参与者全落);归档定制经
     * [archived] 恢复并记入 archived 集合(:409-419)。返回 null = 建会话失败(旧调用方
     * storeSms/storeMms 以 null 早退,SyncMessageBatch.java:149-154/240-244)。
     *
     * @param refSubId 号码规范化参考订阅(消息的 subId;旧 getOrCreateConversation :389)。
     */
    suspend fun getOrCreateConversation(threadId: Long, refSubId: Int, archived: Boolean): Long? {
        threadToConversationId[threadId]?.let { return it }

        // recipient 查询（ContentResolver provider I/O）必须在事务外完成；事务只包
        // check-then-insert 的会话/参与者写入（S16/D9）。
        val recipients = getThreadRecipients(threadId)
        val participants =
            recipients.map { SyncParticipant.fromRawPhoneBySimLocale(it, refSubId, phone) }
        return database.withTransaction {
            getOrCreateConversation(threadId, refSubId, archived, participants)
        }
    }

    /**
     * 会话 get-or-create 的**显式参与者形态**(旧 getOrCreateConversation,
     * BugleDatabaseOperations.java:205-237 的收口):[participants] 直接给定而不查线程收件人。
     * 两个消费面:
     *  - sync 链([getOrCreateConversation] 两参重载,收件人来自 telephony 线程);
     *  - 接收链([getOrCreateConversationFromRecipient],收件人 = 已构建的发送者——接收时
     *    telephony 线程行可能尚不存在,查不到收件人,旧 ReceiveSmsMessageAction.java:94-96
     *    为此走 getOrCreateConversationFromRecipient 形态)。
     */
    private fun getOrCreateConversation(
        threadId: Long,
        refSubId: Int,
        archived: Boolean,
        participants: List<SyncParticipant>,
    ): Long? {
        var conversationId = getExistingConversation(threadId)
        if (conversationId == null) {
            val conversationName = generateConversationName(participants)
            // BugleDatabaseOperations.java:217-233:默认 self(系统默认订阅)+ 参与者。
            val self = SyncParticipant.selfParticipant(SyncParticipant.DEFAULT_SELF_SUB_ID)
            val selfId = getOrCreateParticipant(self)
            conversationId = createConversationInTransaction(
                threadId, conversationName, selfId, participants, archived,
            )
        }
        if (conversationId == null) return null

        if (archived) {
            archivedConversations.add(conversationId) // SyncManager.java:413-415
        }
        threadToConversationId[threadId] = conversationId // SyncManager.java:421-423
        return conversationId
    }

    /**
     * 按已知的单个收件人取或建会话(旧 getOrCreateConversationFromRecipient,
     * BugleDatabaseOperations.java:187-193;接收链专用,见 [getOrCreateConversation] 重载
     * KDoc)。参与者壳由 [recipient] 原地址按 [refSubId] 的 SIM 国别构建(与接收链构建
     * 发件人同一构造,保证只规范化一次)。
     *
     * **事务自持(S16/D9)**:check-then-insert 必须在同一 Room 事务内完成。此前接收前置
     * (ReceiveSmsUseCase)、MMS 占位前置(MmsPlaceholderWriter)与广播扇出
     * (insertSendingSmsRow)都在事务外调用，WAL 下并发写可同时看到 0 行并各自插入同
     * `sms_thread_id` 的会话；后续 `getExistingConversation` 的
     * `check(cursor.count == 1)` 会抛 ISE，而接收侧 executor 无 catch。
     *
     * 会话插入失败按旧接收链的断言语义抛出(旧 :369 Assert.isTrue(rowId != -1);sync 链
     * 的 null 早退语义只属于 sync 侧调用方)。
     */
    suspend fun getOrCreateConversationFromRecipient(
        threadId: Long,
        refSubId: Int,
        archived: Boolean,
        recipient: String,
    ): Long {
        val participants = listOf(SyncParticipant.fromRawPhoneBySimLocale(recipient, refSubId, phone))
        return database.withTransaction {
            getOrCreateConversation(threadId, refSubId, archived, participants)
        } ?: throw IllegalStateException("Failed to create conversation for thread $threadId")
    }

    /**
     * 发送链会话 get-or-create(S9/T3.1:旧 ConversationOpsDirect
     * .getOrCreateConversationByRecipients 收口,即旧 GetOrCreateConversationAction
     * .executeAction 语义;写机械与 sync/接收链共用 [getOrCreateConversation] 私有形态):
     *  1) raw 收件人 → 参与者壳(系统 locale 规范化,trim + 空跳过,旧 ConversationOpsDirect
     *     :51-60;日志噪音不搬,:core:data 无 LogUtil,空收件人静默跳过);
     *  2) sanitize(去重 + 群发去 self,旧 BugleDatabaseOperations.kt:98-135);
     *  3) sendDestination 串 → telephony 多收件人 threadId(旧 MmsUtils.getOrCreateThreadId);
     *  4) threadId < 0 → null(旧 :66-71 建失败腿,调用方失败回调);
     *  5) 事务内 get-or-create(旧 BDO.getOrCreateConversation :231-242 的事务包裹,
     *     archived = false;内部 ThreadInfoCache 写入与库一致,仅性能面)。
     */
    suspend fun getOrCreateConversationFromRecipients(recipients: List<String>): Long? {
        val participants = ArrayList<SyncParticipant>()
        for (recipient in recipients) {
            val trimmed = recipient.trim()
            if (trimmed.isNotEmpty()) {
                participants.add(SyncParticipant.fromRawPhoneBySystemLocale(trimmed, phone))
            }
        }
        sanitizeConversationParticipants(participants)
        val sendDestinations = participants.map { it.sendDestination!! }
        val threadId = gateway.getOrCreateThreadId(sendDestinations)
        if (threadId < 0) {
            return null
        }
        return database.withTransaction {
            getOrCreateConversation(
                threadId,
                SyncParticipant.DEFAULT_SELF_SUB_ID,
                /* archived = */ false,
                participants,
            )
        }
    }

    /**
     * 旧 sanitizeConversationParticipants(BugleDatabaseOperations.kt:98-135):按
     * normalizedDestination 去重(倒序扫描保留首个;null 可入集,Java HashSet 语义);
     * 群发(>1)剔除 self 号码——除非全员 self(那是用户本意,原样保留)。
     */
    private fun sanitizeConversationParticipants(participants: ArrayList<SyncParticipant>) {
        if (participants.isEmpty()) return
        val seen = HashSet<String?>()
        for (i in participants.indices.reversed()) {
            val normalized = participants[i].normalizedDestination
            if (!seen.contains(normalized)) {
                seen.add(normalized)
            } else {
                participants.removeAt(i)
            }
        }
        if (participants.size > 1) {
            val selfNumbers = normalizedSelfNumbers()
            var removed = 0
            for (p in participants) {
                if (selfNumbers.contains(p.normalizedDestination)) {
                    removed++
                }
            }
            if (removed < participants.size) {
                for (i in participants.indices.reversed()) {
                    if (selfNumbers.contains(participants[i].normalizedDestination)) {
                        participants.removeAt(i)
                    }
                }
            }
        }
    }

    /** 旧 isArchived(SyncManager.java:381-383)。 */
    fun isArchived(conversationId: Long): Boolean = archivedConversations.contains(conversationId)

    // -------------------------------------------------------------------------
    // 发送链(S9/T3.3:旧 MessagingOpsDirect.insertNewMessage 全链 + writeDraftMessage
    // 直连体的收口;参与者/元数据/空会话机械与 sync/接收/生命周期链共用)
    // -------------------------------------------------------------------------

    /**
     * 发送(S9/T3.3:旧 InsertNewMessageAction.executeAction :122-194 全链):
     *  1) self 绑定(旧 getSelf :127-167):requestedSubId 指定 → get-or-create;未指定
     *     → 会话 current_self_id,unbound(-1)/NULL → 系统默认订阅;会话行缺失 → null 早退;
     *  2) recipients = 会话参与者 send_destination(旧 getRecipientsForConversation
     *     :876-890);空 → null 早退(旧 :79-82);
     *  3) SMS 分流(旧 protocol==SMS;现代等价判据 = 附件空且主题空——覆盖 UI 附件驱动
     *     与 NoConfirmation 主题驱动两条旧路径):>1 收件人 = broadcast(镜像行
     *     status=COMPLETE @ts+1 + 逐收件人 1:1 发送行,1:1 会话按收件人 get-or-create,
     *     旧 :90-101)→ 清草稿(无保留,旧 :104-105);单收件人单发送行;
     *  4) MMS(占位行 protocol=1+subject+text/附件 parts @ts 取整秒,旧 :107-109)→
     *     清草稿(附件由占位行承接,旧 :113-114);
     *  5) 返回 poke 所需 subId(默认短信应用门与扳机在调用方,旧 :119-121)。
     *  telephony 行经 [TelephonySmsGateway.insertSentMessage](旧 MmsUtils.insertSmsMessage
     *  的网关面,引擎车道同源);行缺失(null)按旧"不落库返回 null"(:338-340)。
     */
    suspend fun sendMessage(
        conversationId: Long,
        body: String,
        subject: String?,
        attachments: List<dev.bipinnatus.messaging.core.domain.OutgoingAttachment>,
        requestedSubId: Int,
        forceMms: Boolean = false,
    ): Int? {
        // 非默认短信应用禁发(S11/T11.3;早退不落行,消除"入队但永不排水"的滞留面)。
        if (!defaultSmsAppGate.isDefaultSmsApp()) {
            dev.bipinnatus.messaging.core.data.debug.RingLog.log(
                "GATE",
                "sendMessage blocked (non-default sms app) conv=$conversationId",
            )
            return null
        }
        val selfId = resolveSelfForSend(conversationId, requestedSubId) ?: return null
        val timestamp = System.currentTimeMillis()
        val recipients = recipientsForConversation(conversationId)
        if (recipients.isEmpty()) {
            return null
        }
        val subId = selfSubscriptionId(selfId)
        // 旧 protocol 分流:VM 附件驱动(附件非空 = MMS)/ NoConfirmation 的 REQUIRES_MMS
        // 直传(forceMms,主题可空)/ 主题驱动(subject 非空 = MMS)。
        val isSms = !forceMms && attachments.isEmpty() && subject.isNullOrEmpty()
        if (isSms) {
            var sendingConversationId: Long? = conversationId
            if (recipients.size > 1) {
                // 旧 :90-96:broadcast SMS——镜像行先落,再逐收件人 1:1
                insertBroadcastSmsRow(conversationId, selfId, subId, body, timestamp + 1, recipients)
                sendingConversationId = null
            }
            for (recipient in recipients) {
                insertSendingSmsRow(selfId, subId, recipient, body, timestamp, sendingConversationId)
            }
            clearDraftToEmpty(conversationId)
        } else {
            val timestampRoundedToSecond = 1000 * ((timestamp + 500) / 1000)
            val placeholderId = insertSendingMmsRow(
                conversationId, selfId, body, subject, attachments, timestampRoundedToSecond,
            )
            clearDraftToPlaceholder(
                conversationId, placeholderId, selfId, body, subject, attachments,
                timestampRoundedToSecond,
            )
        }
        return subId
    }

    /**
     * 按收件人串发送(S9/T3.3:旧四参静态入口 :382-391 + createMessage :170-212 的收口;
     * NoConfirmationSmsSendService 快捷回复路径):raw 收件人 → 参与者(订阅 SIM 国别
     * 规范化,旧 :179)→ sanitize(旧 :187)→ threadId(旧 :194)→ 会话 get-or-create
     * (旧 :202-203)→ self get-or-create(旧 :205)→ [sendMessage]。Assert.fail 腿按
     * null 早退(旧 :181-200)。
     */
    suspend fun sendMessageToRecipients(
        recipientsJoined: String,
        body: String,
        subject: String?,
        subId: Int,
    ): Int? {
        // 非默认短信应用禁发(S11/T11.3,同 sendMessage)。
        if (!defaultSmsAppGate.isDefaultSmsApp()) {
            dev.bipinnatus.messaging.core.data.debug.RingLog.log(
                "GATE",
                "sendMessageToRecipients blocked (non-default sms app)",
            )
            return null
        }
        val participants = ArrayList<SyncParticipant>()
        for (recipient in recipientsJoined.split(",")) {
            if (recipient.isEmpty()) continue
            participants.add(newOtherParticipant(recipient, subId))
        }
        if (participants.isEmpty()) {
            return null
        }
        sanitizeConversationParticipants(participants)
        val recipients = participants.mapNotNull { it.sendDestination }
        if (recipients.isEmpty()) {
            return null
        }
        val threadId = gateway.getOrCreateThreadId(recipients)
        if (threadId < 0) {
            return null
        }
        val conversationId = database.withTransaction {
            getOrCreateConversation(threadId, subId, /* archived = */ false, participants)
        } ?: return null
        getOrCreateParticipant(SyncParticipant.selfParticipant(subId)) // 旧 :205
        // S16/D3:显式 subId 必须透传为 requestedSubId(legacy InsertNewMessageAction.getSelf
        // 的 requestedSubId 分支);此前传 DEFAULT 会让发送链回落到系统默认订阅,双卡下
        // 外部 ACTION_RESPOND_VIA_MESSAGE 可能从错误 SIM 发出。
        return sendMessage(conversationId, body, subject, emptyList(), subId)
    }

    /** 旧 getSelf(:127-167)。 */
    private fun resolveSelfForSend(conversationId: Long, requestedSubId: Int): Long? {
        if (requestedSubId != SyncParticipant.DEFAULT_SELF_SUB_ID) {
            return getOrCreateParticipant(SyncParticipant.selfParticipant(requestedSubId))
        }
        if (!conversationRowExists(conversationId)) {
            return null // 旧 :148-153:会话先于发送被删 → abort
        }
        val conversationSelfId = queryConversationSelfId(conversationId)
        // 旧 :156-164:self 未绑定(-1)→ 系统默认订阅;NULL current_self_id 的防御腿按
        // 未绑定处理(旧 getExistingParticipant(null)!! 为 NPE 路径,现代流不可达)。
        return if (conversationSelfId == null ||
            selfSubscriptionId(conversationSelfId) == SyncParticipant.DEFAULT_SELF_SUB_ID
        ) {
            getOrCreateParticipant(SyncParticipant.selfParticipant(defaultSmsSubscriptionId()))
        } else {
            conversationSelfId
        }
    }

    private fun conversationRowExists(conversationId: Long): Boolean {
        db.query("SELECT 1 FROM conversations WHERE _id=?", arrayOf(conversationId.toString())).use {
            return it.moveToFirst()
        }
    }

    private fun queryConversationSelfId(conversationId: Long): Long? {
        db.query(
            "SELECT current_self_id FROM conversations WHERE _id=?",
            arrayOf(conversationId.toString()),
        ).use {
            if (it.moveToFirst()) {
                return if (it.isNull(0)) null else it.getLong(0)
            }
        }
        return null
    }

    /** 旧 getRecipientsForConversation(:876-890):非 self 参与者的 send_destination。 */
    private fun recipientsForConversation(conversationId: Long): List<String> =
        getParticipantsForConversation(conversationId).mapNotNull { it.sendDestination }

    /** 旧 BDO.getThreadId(:288-306):会话的 telephony 线程 id(NULL/缺失 = -1)。 */
    internal fun threadIdForConversation(conversationId: Long): Long {
        db.query(
            "SELECT sms_thread_id FROM conversations WHERE _id=?",
            arrayOf(conversationId.toString()),
        ).use {
            if (it.moveToFirst()) {
                return if (it.isNull(0)) -1L else it.getLong(0)
            }
        }
        return -1L
    }

    /**
     * 逐收件人发送行(旧 insertSendingSmsMessage :271-343):脏标记 → 1:1 会话解析
     * (broadcast 扇出:单收件人线程 + 会话 get-or-create,旧 :289-294;失败 = 跳过该
     * 收件人,旧同型异常在 ActionService 层吞)→ telephony 行 → 本地事务
     * (status=YET_TO_SEND(4)+read/seen=1+received=sent=retry_start=ts;1:1 才刷会话
     * 元数据,旧 :324-329)。返回消息行 _id(telephony 失败 = null)。
     */
    private suspend fun insertSendingSmsRow(
        selfId: Long,
        subId: Int,
        recipient: String,
        body: String,
        timestamp: Long,
        sendingConversationId: Long?,
    ): Long? {
        onNewMessageInserted(timestamp) // 旧 :282
        val threadId: Long
        val targetConversationId: Long
        if (sendingConversationId == null) {
            try {
                threadId = gateway.getOrCreateThreadId(recipient)
                targetConversationId = getOrCreateConversationFromRecipient(
                    threadId, subId, /* archived = */ false, recipient,
                )
            } catch (_: IllegalArgumentException) {
                return null // 旧 getOrCreateSmsThreadId 的 IAE 腿,扇出隔离
            } catch (_: android.database.sqlite.SQLiteException) {
                return null
            }
        } else {
            threadId = threadIdForConversation(sendingConversationId)
            targetConversationId = sendingConversationId
        }
        val uri = gateway.insertSentMessage(
            TelephonySmsGateway.SentSmsInsert(
                subId = subId,
                destination = recipient,
                text = body,
                dateMillis = timestamp,
                threadId = threadId.takeIf { it >= 0 },
            ),
        ) ?: return null
        return database.withTransaction {
            val messageId = insertOutgoingMessageRow(
                conversationId = targetConversationId,
                selfId = selfId,
                body = body,
                subject = null,
                attachments = emptyList(),
                protocol = 0, // PROTOCOL_SMS
                smsMessageUri = uri,
                status = OUTGOING_YET_TO_SEND,
                timestamp = timestamp,
            )
            if (sendingConversationId != null) {
                // 旧 :324-329:broadcast 扇出的自动 1:1 不刷会话元数据
                updateConversationMetadataInTransaction(
                    targetConversationId, messageId, timestamp,
                    keepArchived = false, shouldAutoSwitchSelfId = false,
                )
            }
            messageId
        }
    }

    /**
     * broadcast 镜像行(旧 insertBroadcastSmsMessage :215-268):脏标记 → 会话线程 →
     * telephony 行(STATUS_COMPLETE)→ 本地事务(status=COMPLETE(1) 直落)+ 会话元数据。
     * telephony 失败按旧忽略(:262-267)。
     */
    private suspend fun insertBroadcastSmsRow(
        conversationId: Long,
        selfId: Long,
        subId: Int,
        body: String,
        laterTimestamp: Long,
        recipients: List<String>,
    ) {
        onNewMessageInserted(laterTimestamp) // 旧 :228
        val threadId = threadIdForConversation(conversationId)
        val address = recipients.joinToString(" ") // 旧 :231 TextUtils.join(" ", recipients)
        val uri = gateway.insertSentMessage(
            TelephonySmsGateway.SentSmsInsert(
                subId = subId,
                destination = address,
                text = body,
                dateMillis = laterTimestamp,
                threadId = threadId.takeIf { it >= 0 },
                telephonyStatus = 0, // 旧 :242 Telephony.Sms.STATUS_COMPLETE
            ),
        ) ?: return
        database.withTransaction {
            val messageId = insertOutgoingMessageRow(
                conversationId = conversationId,
                selfId = selfId,
                body = body,
                subject = null,
                attachments = emptyList(),
                protocol = 0, // PROTOCOL_SMS
                smsMessageUri = uri,
                status = OUTGOING_COMPLETE,
                timestamp = laterTimestamp,
            )
            updateConversationMetadataInTransaction(
                conversationId, messageId, laterTimestamp,
                keepArchived = false, shouldAutoSwitchSelfId = false,
            )
        }
    }

    /**
     * MMS 占位行(旧 insertSendingMmsMessage :346-374):无 telephony 腿(无 uri 不做
     * 脏标记,旧 :358)——本地事务内 status=YET_TO_SEND(4)+read/seen=1+ts 取整秒 +
     * 会话元数据。返回占位消息行 _id。
     */
    private suspend fun insertSendingMmsRow(
        conversationId: Long,
        selfId: Long,
        body: String,
        subject: String?,
        attachments: List<dev.bipinnatus.messaging.core.domain.OutgoingAttachment>,
        timestamp: Long,
    ): Long = database.withTransaction {
        val messageId = insertOutgoingMessageRow(
            conversationId = conversationId,
            selfId = selfId,
            body = body,
            subject = subject,
            attachments = attachments,
            protocol = 1, // PROTOCOL_MMS
            smsMessageUri = null,
            status = OUTGOING_YET_TO_SEND,
            timestamp = timestamp,
        )
        updateConversationMetadataInTransaction(
            conversationId, messageId, timestamp,
            keepArchived = false, shouldAutoSwitchSelfId = false,
        )
        messageId
    }

    /**
     * 发送态消息行 + parts(旧 insertNewMessageInTransaction :1080-1100 的列集 + 
     * updateSendingMessage :408-420 / markMessageSent :438-442 落列语义):read/seen=1、
     * received=sent=retry_start=timestamp、participant_id=self_id=self、parts = 文本部件
     * (SMS 恒有,旧 createDraftSmsMessage :704-717;MMS body 非空才有,旧 :730-734)+
     * 附件部件(width/height = 0,旧 createMediaMessagePart 调用面)。返回消息行 _id。
     */
    private fun insertOutgoingMessageRow(
        conversationId: Long,
        selfId: Long,
        body: String,
        subject: String?,
        attachments: List<dev.bipinnatus.messaging.core.domain.OutgoingAttachment>,
        protocol: Int,
        smsMessageUri: String?,
        status: Int,
        timestamp: Long,
    ): Long {
        val values = ContentValues()
        values.put("conversation_id", conversationId)
        // 旧 INSERT 列集的 participant_id 已被 Room 映射剪除(X1 死列清理;outgoing 行
        // 旧值 = self id,与 self_id 同值零消费方);sender_id 出向行为 NULL(旧不写)。
        values.put("self_id", selfId.toString()) // 旧 bindSelfId
        values.put("sent_timestamp", timestamp)
        values.put("received_timestamp", timestamp)
        values.put("seen", 1)
        values.put("read", 1)
        values.put("message_protocol", protocol)
        values.put("message_status", status)
        values.put("sms_message_uri", smsMessageUri)
        values.put("sms_priority", 0)
        values.put("sms_message_size", 0L)
        values.put("mms_subject", subject)
        values.put("mms_transaction_id", null as String?)
        values.put("mms_content_location", null as String?)
        values.put("mms_expiry", 0L)
        values.put("raw_status", 0)
        values.put("retry_start_timestamp", timestamp)
        val messageId = db.insert("messages", SQLiteDatabase.CONFLICT_NONE, values)
        if (protocol == 0 || body.isNotEmpty()) {
            insertPartRow(messageId, conversationId, text = body, uri = null,
                contentType = "text/plain", width = -1, height = -1)
        }
        for (attachment in attachments) {
            insertPartRow(messageId, conversationId, text = null, uri = attachment.uri,
                contentType = attachment.contentType, width = 0, height = 0)
        }
        return messageId
    }

    /** 旧 MessagePartData.getInsertStatement 列集(:message_id/text/uri/content_type/width/height/conversation_id)。 */
    private fun insertPartRow(
        messageId: Long,
        conversationId: Long,
        text: String?,
        uri: String?,
        contentType: String,
        width: Int,
        height: Int,
    ) {
        val values = ContentValues()
        values.put("message_id", messageId)
        values.put("text", text)
        values.put("uri", uri)
        values.put("content_type", contentType)
        values.put("width", width)
        values.put("height", height)
        values.put("conversation_id", conversationId)
        db.insert("parts", SQLiteDatabase.CONFLICT_NONE, values)
    }

    /**
     * 写草稿(S9/T3.3:旧 writeDraftMessage :397-422 = WriteDraftMessageAction 收口):
     * 会话缺失 → null(旧 :412-417);self 取会话 current_self_id(现代流恒走该腿,
     * 旧 :399-411);孤儿附件回收 → 删旧草稿行(级联 parts)→ body 非空写新草稿行
     * (status=DRAFT(3),received=now,seen/read=0)+ 文本部件(旧 ADD_DRAFT+hasContent
     * 腿 :1445-1454;空文本 = 旧 CLEAR 等价,不写行)→ 草稿 snippet/preview 列 +
     * current_self_id 刷新(旧 :1448-1456)。返回草稿消息 _id(空内容 = null)。
     */
    suspend fun writeDraft(conversationId: Long, body: String): Long? {
        if (!conversationRowExists(conversationId)) {
            return null
        }
        val selfId = queryConversationSelfId(conversationId)
        val now = System.currentTimeMillis()
        return database.withTransaction {
            // 旧 :1420-1438:孤儿附件 = 草稿视图附件全集(新草稿纯文本,无承接)
            val orphans = db.query(
                "SELECT uri FROM draft_parts_view WHERE conversation_id=? AND uri IS NOT NULL",
                arrayOf(conversationId.toString()),
            ).use { c -> buildList { while (c.moveToNext()) add(c.getString(0)) } }
            if (orphans.isNotEmpty()) {
                deleteOrphanAttachments(orphans)
            }
            // 旧 :1440-1443:删旧草稿行(级联 parts)
            db.delete(
                "messages", "message_status=? AND conversation_id=?",
                arrayOf("3", conversationId.toString()),
            )
            var messageId: Long? = null
            if (body.isNotEmpty()) {
                val values = ContentValues()
                values.put("conversation_id", conversationId)
                values.put("self_id", selfId?.toString()) // 旧 bindSelfId
                values.put("sent_timestamp", 0L) // 旧 MessageData 缺省
                values.put("received_timestamp", now) // 旧 createDraftSmsMessage :716
                values.put("seen", 0)
                values.put("read", 0)
                values.put("message_protocol", 0) // PROTOCOL_SMS
                values.put("message_status", OUTGOING_DRAFT)
                values.put("sms_priority", 0)
                values.put("sms_message_size", 0L)
                values.put("mms_expiry", 0L)
                values.put("raw_status", 0)
                values.put("retry_start_timestamp", 0L)
                messageId = db.insert("messages", SQLiteDatabase.CONFLICT_NONE, values)
                insertPartRow(messageId, conversationId, text = body, uri = null,
                    contentType = "text/plain", width = -1, height = -1)
                updateConversationDraftColumnsInTransaction(
                    conversationId, draftBody = body, draftSubject = null,
                    draftAttachments = emptyList(), draftTimestamp = now,
                )
            } else {
                updateConversationDraftColumnsInTransaction(
                    conversationId, draftBody = null, draftSubject = null,
                    draftAttachments = emptyList(), draftTimestamp = null,
                )
            }
            // 旧 :1452-1455:current_self_id 刷新(selfId 非空才刷;值来自会话,幂等)
            if (selfId != null) {
                db.update(
                    "conversations", SQLiteDatabase.CONFLICT_NONE,
                    ContentValues().apply { put("current_self_id", selfId.toString()) },
                    "_id=?", arrayOf(conversationId.toString()),
                )
            }
            messageId
        }
    }

    /** SMS 送出后的清草稿(旧 :104-105:CLEAR + message=null)。 */
    private suspend fun clearDraftToEmpty(conversationId: Long) {
        database.withTransaction {
            clearDraftRowsAndOrphans(conversationId, preservedUris = emptySet())
            updateConversationDraftColumnsInTransaction(
                conversationId, draftBody = null, draftSubject = null,
                draftAttachments = emptyList(), draftTimestamp = null,
            )
        }
    }

    /**
     * MMS 送出后的清草稿(旧 :113-114:CLEAR + message=占位行——占位行按 uri 承接附件,
     * 旧 :1427-1434;snippet 走有内容分支 + current_self_id 刷新,旧 :1448-1456)。
     */
    private suspend fun clearDraftToPlaceholder(
        conversationId: Long,
        placeholderId: Long,
        selfId: Long,
        body: String,
        subject: String?,
        attachments: List<dev.bipinnatus.messaging.core.domain.OutgoingAttachment>,
        timestamp: Long,
    ) {
        database.withTransaction {
            val preservedUris = db.query(
                "SELECT uri FROM parts WHERE message_id=? AND uri IS NOT NULL",
                arrayOf(placeholderId.toString()),
            ).use { c -> buildList { while (c.moveToNext()) add(c.getString(0)) } }.toSet()
            clearDraftRowsAndOrphans(conversationId, preservedUris)
            updateConversationDraftColumnsInTransaction(
                conversationId, draftBody = body.ifEmpty { null }, draftSubject = subject,
                draftAttachments = attachments, draftTimestamp = timestamp,
            )
            db.update(
                "conversations", SQLiteDatabase.CONFLICT_NONE,
                ContentValues().apply { put("current_self_id", selfId.toString()) },
                "_id=?", arrayOf(conversationId.toString()),
            )
        }
    }

    /** 旧 updateDraftMessageData 的删行 + 孤儿回收腿(:1420-1443):孤儿 = 草稿视图附件 - 被承接 uri;行删级联 parts。 */
    private fun clearDraftRowsAndOrphans(conversationId: Long, preservedUris: Set<String>) {
        val orphans = db.query(
            "SELECT uri FROM draft_parts_view WHERE conversation_id=? AND uri IS NOT NULL",
            arrayOf(conversationId.toString()),
        ).use { c -> buildList { while (c.moveToNext()) add(c.getString(0)) } }
            .filterNot { it in preservedUris }
        if (orphans.isNotEmpty()) {
            deleteOrphanAttachments(orphans)
        }
        db.delete(
            "messages", "message_status=? AND conversation_id=?",
            arrayOf("3", conversationId.toString()),
        )
    }

    /**
     * 旧 updateConversationDraftSnippetAndPreviewInTransaction(:1313-1345):无内容 →
     * show_draft=0 + 四列清空;有内容 → show_draft=1 + snippet/subject/preview(首个
     * 可预览附件:audio/video/image/vcard)+ sort_timestamp = max(最新消息 ts, 草稿 ts)。
     */
    private fun updateConversationDraftColumnsInTransaction(
        conversationId: Long,
        draftBody: String?,
        draftSubject: String?,
        draftAttachments: List<dev.bipinnatus.messaging.core.domain.OutgoingAttachment>,
        draftTimestamp: Long?,
    ) {
        val latest = db.query(
            "SELECT received_timestamp FROM messages WHERE conversation_id=? " +
                "ORDER BY received_timestamp DESC LIMIT 1",
            arrayOf(conversationId.toString()),
        ).use { c -> if (c.moveToFirst()) c.getLong(0) else 0L }
        val values = ContentValues()
        val hasContent = !draftSubject.isNullOrEmpty() || draftAttachments.isNotEmpty() ||
            !draftBody.isNullOrEmpty()
        if (!hasContent) {
            values.put("show_draft", 0)
            values.put("draft_snippet_text", "")
            values.put("draft_subject_text", "")
            values.put("draft_preview_content_type", "")
            values.put("draft_preview_uri", "")
            values.put("sort_timestamp", latest)
        } else {
            values.put("show_draft", 1)
            values.put("draft_snippet_text", draftBody)
            values.put("draft_subject_text", draftSubject)
            val preview = draftAttachments.firstOrNull {
                it.contentType.startsWith("image/") || it.contentType.startsWith("video/") ||
                    it.contentType.startsWith("audio/") || it.contentType == "text/x-vcard"
            }
            values.put("draft_preview_content_type", preview?.contentType)
            values.put("draft_preview_uri", preview?.uri)
            values.put("sort_timestamp", maxOf(latest, draftTimestamp ?: 0L))
        }
        db.update(
            "conversations", SQLiteDatabase.CONFLICT_NONE, values,
            "_id=?", arrayOf(conversationId.toString()),
        )
    }

    // -------------------------------------------------------------------------
    // 消息生命周期(S9/T3.2:旧 MessagingOpsDirect 删除/重发/重下载直连体的收口;
    // 空会话删除/元数据刷新机械与 sync/接收链共用)
    // -------------------------------------------------------------------------

    /** 生命周期所需消息行(旧 readMessage 的本面列;isMms = 旧 getIsMms :314-317)。 */
    private class LifecycleRow(
        val conversationId: Long,
        val status: Int,
        val isMms: Boolean,
        val smsMessageUri: String?,
        val selfId: Long?,
    )

    private fun readLifecycleRow(messageId: Long): LifecycleRow? {
        db.query(
            "SELECT conversation_id, message_status, message_protocol, sms_message_uri, self_id " +
                "FROM messages WHERE _id=?",
            arrayOf(messageId.toString()),
        ).use { cursor ->
            if (!cursor.moveToFirst()) return null
            val protocol = cursor.getInt(2)
            return LifecycleRow(
                conversationId = cursor.getLong(0),
                status = cursor.getInt(1),
                isMms = protocol == 1 || protocol == 2,
                smsMessageUri = if (cursor.isNull(3)) null else cursor.getString(3),
                selfId = if (cursor.isNull(4)) null else cursor.getLong(4),
            )
        }
    }

    /** 旧 BugleDatabaseOperations.getSelfSubscriptionId :928-937(self 行缺失 = 默认订阅)。 */
    private fun selfSubscriptionId(selfId: Long?): Int {
        if (selfId == null) return SyncParticipant.DEFAULT_SELF_SUB_ID
        db.query(
            "SELECT sub_id FROM participants WHERE _id=?",
            arrayOf(selfId.toString()),
        ).use { cursor ->
            if (cursor.moveToFirst()) return cursor.getInt(0)
        }
        return SyncParticipant.DEFAULT_SELF_SUB_ID
    }

    /**
     * 删除一条消息(S9/T3.2:旧 MessagingOpsDirect.deleteMessage = DeleteMessageAction 体
     * 收口):事务内本地删(BugleDatabaseOperations.deleteMessage :1163-1189:读行定位会话
     * → 删行(parts 外键级联)→ 空会话级联删或元数据刷新,auto-switch 关、不保归档),事务后
     * 按 sms_message_uri 删 telephony 行(旧 :85-100;缺 uri = 本地消息,跳过)。通知刷新:
     * 旧直连体无此腿,列表刷新由 Room 失效承载;telephony 删行数日志不搬(无 LogUtil)。
     */
    suspend fun deleteMessage(messageId: Long) {
        var telephonyUri: String? = null
        database.withTransaction {
            val row = readLifecycleRow(messageId) ?: return@withTransaction
            telephonyUri = row.smsMessageUri
            val count = db.delete("messages", "_id=?", arrayOf(messageId.toString()))
            if (count > 0) {
                if (!deleteConversationIfEmptyInTransaction(row.conversationId)) {
                    refreshConversationMetadataInTransaction(
                        row.conversationId,
                        shouldAutoSwitchSelfId = false,
                        keepArchived = false,
                    )
                }
            }
        }
        telephonyUri?.let { uri -> gateway.deleteTelephonyMessage(uri) }
    }

    /**
     * 重发(S9/T3.2:旧 MessagingOpsDirect.resendMessage = ResendMessageAction
     * .executeAction :54-90):仅 OUTGOING_FAILED(8)态生效(旧 canResendMessage
     * :299-302);状态回 YET_TO_SEND(4)+ retry_start=now(MMS 取整秒,旧 :476-479)。
     * 返回 poke 所需 subId(不触发 = null);默认短信应用门与
     * QueueEngineAccess.pokeSendAndDownload 扳机在调用方(与旧 queueActions 同位)。
     */
    suspend fun resendMessage(messageId: Long): Int? {
        val row = readLifecycleRow(messageId) ?: return null
        if (row.status != OUTGOING_FAILED) return null
        var timestamp = System.currentTimeMillis()
        if (row.isMms) {
            timestamp = 1000 * ((timestamp + 500) / 1000)
        }
        db.execSQL(
            "UPDATE messages SET message_status=?, retry_start_timestamp=? WHERE _id=?",
            arrayOf<Any?>(OUTGOING_YET_TO_SEND, timestamp, messageId),
        )
        return selfSubscriptionId(row.selfId)
    }

    /**
     * 手动重下载彩信(S9/T3.2:旧 MessagingOpsDirect.redownloadMessage =
     * RedownloadMmsAction.executeAction :66-109):仅 DOWNLOAD_FAILED(106)/
     * YET_TO_MANUAL_DOWNLOAD(101)态生效(旧 canRedownloadMessage :287-298;次用户门 =
     * [isSecondaryUser]);状态回 RETRYING_MANUAL_DOWNLOAD(102)+ retry_start=now。
     * 返回 poke 所需 subId(不触发 = null);通知刷新在调用方(成功失败都刷,清 heads-up)。
     */
    suspend fun redownloadMms(messageId: Long): Int? {
        val row = readLifecycleRow(messageId) ?: return null
        if (isSecondaryUser()) return null
        if (row.status != INCOMING_DOWNLOAD_FAILED &&
            row.status != INCOMING_YET_TO_MANUAL_DOWNLOAD
        ) {
            return null
        }
        db.execSQL(
            "UPDATE messages SET message_status=?, retry_start_timestamp=? WHERE _id=?",
            arrayOf<Any?>(INCOMING_RETRYING_MANUAL_DOWNLOAD, System.currentTimeMillis(), messageId),
        )
        return selfSubscriptionId(row.selfId)
    }

    // ---------------------------------------------------------------------------
    // 会话列表写族(S12:旧 LegacyConversationOperationsImpl 直连体的 Room 收口;语义锚 =
    // 旧 UpdateConversationArchiveStatusAction / DeleteConversationAction / MarkAsReadAction
    // / UpdateDestinationBlockedAction 体 + BugleDatabaseOperations 对应函数)
    // ---------------------------------------------------------------------------

    /**
     * 归档/取消归档一个会话(旧 UpdateConversationArchiveStatusAction.executeAction :52-66
     * 的事务体 = updateConversationArchiveStatusInTransaction,BugleDatabaseOperations.java:
     * 594-602):archive_status 置位;行不存在时更新 0 行(旧 updateConversationRowIfExists
     * 同效,静默)。
     */
    suspend fun archiveConversation(conversationId: Long, archived: Boolean) {
        db.execSQL(
            "UPDATE conversations SET archive_status=? WHERE _id=?",
            arrayOf<Any?>(if (archived) 1 else 0, conversationId.toString()),
        )
    }

    /**
     * 删除一个会话的本地数据(旧 BDO.deleteConversation :456-516 零漂移;单语句自动提交
     * 升级为 Room 事务,提交原子性严格更优,S9/T3.2 deleteMessage 同型):事务内
     *  - cutoff = MAX_VALUE → 全量删消息(旧 :462-467);
     *  - 否则 → 删 `received_timestamp <= cutoff` 的消息 + **无条件删草稿**(草稿时刻可
     *    大于 cutoff(发送中场景),而旧 b/20262204 要求"删光消息必删会话行",故草稿腿独立
     *    于 cutoff,旧 :469-486)→ 计数判空;
     *  - 消息删空才删会话行(parts 外键级联,同 T3.2),返回会话行是否被删。
     * 「删后仍有消息」的诊断日志不搬(:core:data 无 LogUtil,T3.2 同理由)。
     */
    suspend fun deleteConversation(conversationId: Long, cutoffTimestampMillis: Long): Boolean =
        database.withTransaction {
            val allMessagesDeleted: Boolean
            if (cutoffTimestampMillis == Long.MAX_VALUE) {
                db.delete("messages", "conversation_id=?", arrayOf(conversationId.toString()))
                allMessagesDeleted = true
            } else {
                db.delete(
                    "messages",
                    "conversation_id=? AND received_timestamp<=?",
                    arrayOf(conversationId.toString(), cutoffTimestampMillis.toString()),
                )
                db.delete(
                    "messages",
                    "message_status=? AND conversation_id=?",
                    arrayOf(OUTGOING_DRAFT.toString(), conversationId.toString()),
                )
                allMessagesDeleted = queryMessageCountOfConversation(conversationId) == 0L
            }
            if (allMessagesDeleted) {
                db.delete("conversations", "_id=?", arrayOf(conversationId.toString())) > 0
            } else {
                false
            }
        }

    /** 会话剩余消息计数(旧 :489-490 queryNumEntries 同义)。 */
    private fun queryMessageCountOfConversation(conversationId: Long): Long {
        db.query(
            "SELECT COUNT(*) FROM messages WHERE conversation_id=?",
            arrayOf(conversationId.toString()),
        ).use { cursor ->
            cursor.moveToFirst()
            return cursor.getLong(0)
        }
    }

    /**
     * 会话全部消息置已读已见(旧 MarkAsReadAction.executeAction 的本地腿 :63-79):
     * `(read != 1 OR seen != 1)` 谓词保形(只翻转未读行)。
     */
    suspend fun markConversationMessagesRead(conversationId: Long) {
        db.execSQL(
            "UPDATE messages SET read=1, seen=1 " +
                "WHERE (read!=1 OR seen!=1) AND conversation_id=?",
            arrayOf(conversationId.toString()),
        )
    }

    /**
     * 全部消息置已见(S13②:旧 BugleNotifications.markMessagesSeenInDatabase(null),
     * BugleNotifications.kt:840-865 的忠实移植,裁定 (a)):`UPDATE messages SET seen=1
     * WHERE seen!=1`,谓词保形(只翻转未示行)。**read 列一律不动**——移植红线:不得与
     * [markConversationMessagesRead](read=1+seen=1)混同,read 锚下列表进入不清通知
     * (S11/T11.5,NotificationDao.unreadMessages 的 read=0 条件)。尾腿通知刷新(旧
     * :863 update(false, UPDATE_ALL))在仓库层 = notifier.refreshAfterMarkAllSeen;
     * ding 重置腿(旧 :821 resetLastMessageDing)有意不移植:其唯一读者链是 legacy
     * 音频腿 updateBuilderAudioVibrate(:513-543),BugleNotifications.kt 外零消费
     * (2026-10-27 测绘),随 legacy 构建链同亡。
     */
    suspend fun markAllMessagesSeen() {
        db.execSQL("UPDATE messages SET seen=1 WHERE seen!=1")
    }

    /**
     * 单会话全部消息置已见(S13②:旧 markMessagesSeenInDatabase(conversationId) 的
     * 单会话形态,同 BugleNotifications.kt:840-865):全局形态加 `AND conversation_id=?`,
     * read 列不动(红线同 [markAllMessagesSeen])。
     */
    suspend fun markConversationMessagesSeen(conversationId: Long) {
        db.execSQL(
            "UPDATE messages SET seen=1 WHERE seen!=1 AND conversation_id=?",
            arrayOf(conversationId.toString()),
        )
    }

    /**
     * 目的地拉黑/解拉黑(旧 BDO.updateDestination :1646-1656):participants.blocked 置位,
     * 按 normalized_destination + sub_id = -2(非自身行)。
     */
    fun setDestinationBlocked(destination: String, blocked: Boolean) {
        db.execSQL(
            "UPDATE participants SET blocked=? WHERE normalized_destination=? AND sub_id=?",
            arrayOf<Any?>(
                if (blocked) 1 else 0,
                destination,
                SyncParticipant.OTHER_THAN_SELF_SUB_ID.toString(),
            ),
        )
    }

    /**
     * 按非自身参与者规范化地址反查会话(旧 BDO.getConversationFromOtherParticipantDestination
     * :1660-1676)。**登记差异(列丢失等价改写)**:旧直查反规范化列
     * `other_participant_normalized_destination`(仅在 fillParticipantData 的单参与者
     * 分支写入,BugleDatabaseOperations.java:435-447)——该列不在 X1 Room 映射列集内,
     * 改走 conversation_participants ⋈ participants 的等价 join,并以
     * `participant_count = 1` 保住旧列"只有 1:1 会话才写入"的语义(调用场景 =
     * 拉黑列表行的 1:1 反查);命中 0..1 行(旧 Assert.inRange 保形),无行 → null。
     */
    fun conversationFromOtherParticipantDestination(destination: String): Long? {
        db.query(
            "SELECT cp.conversation_id FROM conversation_participants cp " +
                "INNER JOIN participants p ON p._id = cp.participant_id " +
                "INNER JOIN conversations c ON c._id = cp.conversation_id " +
                "WHERE p.normalized_destination=? AND p.sub_id=? AND c.participant_count=1",
            arrayOf(destination, SyncParticipant.OTHER_THAN_SELF_SUB_ID.toString()),
        ).use { cursor ->
            check(cursor.count <= 1) // 旧 Assert.inRange(0, 1)
            if (cursor.moveToFirst()) return cursor.getLong(0)
        }
        return null
    }

    /**
     * 会话全部消息的 telephony 行地址(旧 DeleteConversationAction
     * .deleteConversationMessagesFromTelephony :130-160 的读取腿;会话无有效 telephony
     * 线程时逐消息删兜底的数据源)。旧按行 Uri.parse 失败逐条跳过的兜底不搬:列值由本应用
     * 写入的 content://mms|sms 行地址,不可解析即坏库,telephony 删行面交网关原样处置。
     */
    fun conversationTelephonyMessageUris(conversationId: Long): List<String> {
        val uris = ArrayList<String>()
        db.query(
            "SELECT sms_message_uri FROM messages WHERE conversation_id=?",
            arrayOf(conversationId.toString()),
        ).use { cursor ->
            while (cursor.moveToNext()) {
                if (!cursor.isNull(0)) {
                    uris.add(cursor.getString(0))
                }
            }
        }
        return uris
    }

    /**
     * 他人参与者壳构造(ParticipantData.getFromRawPhoneBySimLocale,ParticipantData.java:
     * 251-262;供落库侧构造 sender 参与者,codec 由本编排器持有)。
     */
    fun newOtherParticipant(address: String, subId: Int): SyncParticipant =
        SyncParticipant.fromRawPhoneBySimLocale(address, subId, phone)

    /** 清空三张缓存(旧 ThreadInfoCache.clear :372-379;run 级实例下仅测试/C4 复用面)。 */
    fun clearCache() {
        threadToConversationId.clear()
        threadToRecipients.clear()
        archivedConversations.clear()
    }

    /**
     * 按线程 id 查既有会话(旧 getExistingConversation,BugleDatabaseOperations.java:
     * 248-266):`SELECT _id FROM conversations WHERE sms_thread_id=?`;命中 0 行 → null。
     */
    private fun getExistingConversation(threadId: Long): Long? {
        db.query("SELECT _id FROM conversations WHERE sms_thread_id=$threadId").use { cursor ->
            if (cursor.moveToFirst()) {
                // 旧 Assert.isTrue(cursor.getCount() == 1)(:260);线程 id 是会话键,多行即坏库。
                check(cursor.count == 1) { "Multiple conversations for sms_thread_id=$threadId" }
                return cursor.getLong(0)
            }
        }
        return null
    }

    /**
     * 事务内建会话(旧 createConversationInTransaction,BugleDatabaseOperations.java:
     * 337-399):列组(:353-362)→ fillParticipantData(:401-425)→ 逐参与者挂会话
     * (addParticipantToConversation :1478-1488)→ 以**库内已落参与者**重算会话名/头像
     * (:383-396;旧 b/16437575 注释:参与者可能已存在,须回读而非信内存壳)。
     */
    private fun createConversationInTransaction(
        threadId: Long,
        conversationName: String,
        selfId: Long,
        participants: List<SyncParticipant>,
        archived: Boolean,
    ): Long? {
        // 旧 :342-348:任一参与者是 email → include_email_addr。
        val hasEmailAddress = participants.any { it.isEmail }

        val values = ContentValues()
        values.put("sms_thread_id", threadId)
        // :355-356:会话起手隐藏(sort_timestamp = 0),发送/存草稿才会改变。
        values.put("sort_timestamp", 0L)
        values.put("current_self_id", selfId.toString())
        values.put("participant_count", participants.size)
        values.put("include_email_addr", if (hasEmailAddress) 1 else 0)
        if (archived) {
            values.put("archive_status", 1) // :360-362。
        }
        fillParticipantData(values, participants)

        val rowId = db.insert("conversations", SQLiteDatabase.CONFLICT_NONE, values)
        if (rowId == -1L) {
            return null // 旧 :370-373。
        }
        val conversationId = rowId

        // :377-381:参与者逐个 get-or-create 并挂会话(旧 addParticipantToConversation :1478-1488)。
        for (participant in participants) {
            val participantId = getOrCreateParticipant(participant)
            val linkValues = ContentValues()
            linkValues.put("conversation_id", conversationId)
            linkValues.put("participant_id", participantId)
            db.insert(
                "conversation_participants", SQLiteDatabase.CONFLICT_NONE, linkValues,
            )
        }

        // :383-396:回读库内参与者,更新会话名/头像/IS_ENTERPRISE(旧
        // updateConversationNameAndAvatarInTransaction :784-805)。
        val stored = getParticipantsForConversation(conversationId)
        val nameValues = ContentValues()
        nameValues.put("name", generateConversationName(stored))
        nameValues.put("IS_ENTERPRISE", if (stored.any { it.isEnterpriseContact }) 1 else 0)
        fillParticipantData(nameValues, stored)
        db.update(
            "conversations", SQLiteDatabase.CONFLICT_NONE, nameValues,
            "_id=?", arrayOf(conversationId.toString()),
        )
        // 旧 :803-804 的 Widget 广播不做(类 KDoc 登记差异)。
        return conversationId
    }

    /**
     * 旧 fillParticipantData(BugleDatabaseOperations.java:401-425):单参与者 → 联系人
     * id/lookupKey/规范化地址;群发 → 0/null/null;icon = 头像 URI。
     */
    private fun fillParticipantData(values: ContentValues, participants: List<SyncParticipant>) {
        if (participants.isEmpty()) return
        values.put("icon", createAvatarUri(participants).toString())
        val first = participants.first()
        if (participants.size == 1) {
            values.put("participant_contact_id", first.contactId)
            values.put("participant_lookup_key", first.lookupKey)
            values.put("participant_normalized_destination", first.normalizedDestination)
        } else {
            values.put("participant_contact_id", 0L)
            values.put("participant_lookup_key", null as String?)
            values.put("participant_normalized_destination", null as String?)
        }
    }

    /** 回读会话参与者(旧 getParticipantsForConversation,BugleDatabaseOperations.java:899-919)。 */
    private fun getParticipantsForConversation(conversationId: Long): List<SyncParticipant> {
        val out = ArrayList<SyncParticipant>()
        db.query(
            "SELECT * FROM participants WHERE _id IN (" +
                "SELECT participant_id FROM conversation_participants WHERE conversation_id = ?)",
            arrayOf(conversationId.toString()),
        ).use { cursor ->
            while (cursor.moveToNext()) {
                out.add(SyncParticipant.fromRow(cursor))
            }
        }
        return out
    }

    // ---------------------------------------------------------------------------
    // 参与者 get-or-create(旧 getOrCreateParticipantInTransaction,
    // BugleDatabaseOperations.java:1579-1617 + getParticipantId :1503-1553)
    // ---------------------------------------------------------------------------

    /**
     * 参与者 get-or-create:缓存键 = "SELF(<subId>)"(self)或规范化地址(他人)
     * (:1583-1591);查库:self 按 sub_id(:1518-1523),他人按 normalized+sub_id=-2
     * (:1524-1532)。未命中 → contactId 未解析时先跑 [participantInitializer] 刷新(旧
     * :1599-1602 的 ParticipantRefresh.refreshParticipant;C4 起闭合 C2 登记差异 1)→ 按
     * [SyncParticipant.toContentValues] 落 participants 表并回填缓存。
     */
    fun getOrCreateParticipant(participant: SyncParticipant): Long {
        val subId: Int
        val canonicalRecipient: String
        if (participant.isSelf) {
            subId = participant.subId
            canonicalRecipient = "SELF($subId)" // 旧 getCanonicalRecipientFromSubId :1493-1495
        } else {
            subId = SyncParticipant.OTHER_THAN_SELF_SUB_ID
            canonicalRecipient = participant.normalizedDestination!! // 旧 :1590 + Assert :1592
        }
        getParticipantId(subId, canonicalRecipient)?.let { return it }

        // 旧 :1599-1602:contactId 未解析(新壳)→ 刷新后再落库(已解析行直接返回,不刷)。
        val toInsert =
            if (participant.isContactIdResolved) participant else participantInitializer(participant)
        val participantId = db.insert(
            "participants", SQLiteDatabase.CONFLICT_NONE, toInsert.toContentValues(),
        )
        participantIdCache[canonicalRecipient] = participantId // 旧 :1611-1614
        return participantId
    }

    /**
     * 按规范化地址判拉黑(旧 isBlockedDestination,BugleDatabaseOperations.java:299-323 的
     * normalized_destination 形态):`blocked` 列 + sub_id = -2;无行 = 未拉黑。
     * 接收链的发件人判定入口(ReceiveSmsMessageAction.java:92-93 / LegacyMmsOperationsImpl
     * 的 placeholder/finalize 面)。
     */
    fun isBlockedDestination(normalizedDestination: String?): Boolean {
        if (normalizedDestination == null) return false
        db.query(
            "SELECT blocked FROM participants WHERE normalized_destination=? AND sub_id=?",
            arrayOf(normalizedDestination, SyncParticipant.OTHER_THAN_SELF_SUB_ID.toString()),
        ).use { cursor ->
            check(cursor.count <= 1) // 旧 :317 Assert.inRange(0,1)
            if (cursor.moveToFirst()) return cursor.getInt(0) == 1
        }
        return false
    }

    /** 旧 getParticipantId(BugleDatabaseOperations.java:1503-1553):run 级缓存 → 库。 */
    private fun getParticipantId(subId: Int, canonicalRecipient: String): Long? {
        participantIdCache[canonicalRecipient]?.let { return it }

        val cursor = if (subId != SyncParticipant.OTHER_THAN_SELF_SUB_ID) {
            // self:按 sub_id 查(:1518-1523)。
            db.query(
                "SELECT _id FROM participants WHERE sub_id=?",
                arrayOf(subId.toString()),
            )
        } else {
            // 他人:按规范化地址 + sub_id=-2 查(:1524-1532)。
            db.query(
                "SELECT _id FROM participants WHERE normalized_destination=? AND sub_id=?",
                arrayOf(canonicalRecipient, subId.toString()),
            )
        }
        cursor.use { c ->
            if (c.moveToFirst()) {
                check(c.count == 1) { // 旧 :1536 Assert.isTrue(getCount()==1)
                    "Multiple participants for $canonicalRecipient"
                }
                val participantId = c.getLong(0)
                participantIdCache[canonicalRecipient] = participantId
                return participantId
            }
        }
        return null
    }

    // ---------------------------------------------------------------------------
    // 会话元数据(SyncMessageBatch.updateConversations :323-335 的依赖链)
    // ---------------------------------------------------------------------------

    /**
     * 空会话删除(旧 deleteConversationIfEmptyInTransaction,BugleDatabaseOperations.java:
     * 1153-1178):无非草稿消息 → 删会话行(消息/parts 级联),返回 true。
     */
    fun deleteConversationIfEmptyInTransaction(conversationId: Long): Boolean {
        db.query(
            "SELECT _id FROM messages WHERE conversation_id=? AND message_status!=3 " +
                "ORDER BY received_timestamp DESC LIMIT 1",
            arrayOf(conversationId.toString()),
        ).use { cursor ->
            // 旧 :1168:无(非草稿)消息 → 删会话行。
            if (cursor.count == 0) {
                db.delete("conversations", "_id=?", arrayOf(conversationId.toString()))
                return true
            }
        }
        return false
    }

    /**
     * 按需刷新(旧 maybeRefreshConversationMetadataInTransaction 三参重载,
     * BugleDatabaseOperations.java:1308-1331):会话 latest_message_id 与 messages 最新行
     * (**不限草稿**,QUERY_MESSAGES_LATEST_MESSAGE_SQL :1278-1281)不一致时刷新。
     */
    fun maybeRefreshConversationMetadataInTransaction(
        conversationId: Long,
        shouldAutoSwitchSelfId: Boolean,
        keepArchived: Boolean,
    ) {
        val currentLatestMessageId = queryLatestMessageOfConversation(conversationId)
        val latestMessageId = queryLatestMessageIdAny(conversationId)
        if (currentLatestMessageId.isNullOrEmpty() || currentLatestMessageId != latestMessageId) {
            refreshConversationMetadataInTransaction(conversationId, shouldAutoSwitchSelfId, keepArchived)
        }
    }

    /**
     * 按需刷新的**离开消息**形态(旧五参重载,BugleDatabaseOperations.java:1227-1250):
     * 仅当会话 latest_message_id == [leavingMessageId](正在离开/已被搬走的消息)时才刷新
     * ——MMS finalize 的会话迁移记账面(ProcessDownloadedMmsAction.java:253-256)。
     * @return 是否实际执行了刷新(调用方据此播发 self id 广播,与旧 updateConversationMetadata
     * 的无条件广播同位)。
     */
    fun maybeRefreshConversationMetadataForLeavingMessageInTransaction(
        conversationId: Long,
        leavingMessageId: Long,
        shouldAutoSwitchSelfId: Boolean,
        keepArchived: Boolean,
    ): Boolean {
        // 旧 :1232-1246:messageId 非空才比对(latest_message_id == messageId)。
        var refresh = true
        if (leavingMessageId >= 0) {
            refresh = false
            db.query(
                "SELECT latest_message_id FROM conversations WHERE _id=?",
                arrayOf(conversationId.toString()),
            ).use { cursor ->
                if (cursor.moveToFirst() && !cursor.isNull(0)) {
                    refresh = cursor.getString(0) == leavingMessageId.toString()
                }
            }
        }
        if (refresh) {
            refreshConversationMetadataInTransaction(
                conversationId, shouldAutoSwitchSelfId, keepArchived,
            )
        }
        return refresh
    }

    /** 旧 QUERY_CONVERSATIONS_LATEST_MESSAGE_SQL(:1257-1259)的取值。 */
    private fun queryLatestMessageOfConversation(conversationId: Long): String? {
        db.query(
            "SELECT latest_message_id FROM conversations WHERE _id=? LIMIT 1",
            arrayOf(conversationId.toString()),
        ).use { cursor ->
            if (cursor.moveToFirst()) return if (cursor.isNull(0)) null else cursor.getString(0)
        }
        return null
    }

    /** 旧 QUERY_MESSAGES_LATEST_MESSAGE_SQL(:1278-1281;SQLiteDoneException → null 由空表表达)。 */
    private fun queryLatestMessageIdAny(conversationId: Long): String? {
        db.query(
            "SELECT _id FROM messages WHERE conversation_id=? ORDER BY received_timestamp DESC LIMIT 1",
            arrayOf(conversationId.toString()),
        ).use { cursor ->
            if (cursor.moveToFirst()) return cursor.getString(0)
        }
        return null
    }

    /**
     * 刷新会话元数据(旧 refreshConversationMetadataInTransaction,
     * BugleDatabaseOperations.java:1191-1216):最新**非草稿**消息 → sender 拉黑态并入
     * keepArchived(:1210-1213)→ [updateConversationMetadataInTransaction]。
     */
    fun refreshConversationMetadataInTransaction(
        conversationId: Long,
        shouldAutoSwitchSelfId: Boolean,
        keepArchived: Boolean,
    ) {
        db.query(
            "SELECT _id, received_timestamp, sender_id FROM messages " +
                "WHERE conversation_id=? AND message_status!=3 " +
                "ORDER BY received_timestamp DESC LIMIT 1",
            arrayOf(conversationId.toString()),
        ).use { cursor ->
            if (cursor.moveToFirst()) {
                val latestMessageId = cursor.getLong(0)
                val latestTimestamp = cursor.getLong(1)
                val senderParticipantId = cursor.getLong(2)
                val senderBlocked = isBlockedParticipant(senderParticipantId)
                updateConversationMetadataInTransaction(
                    conversationId, latestMessageId, latestTimestamp,
                    senderBlocked || keepArchived, shouldAutoSwitchSelfId,
                )
            }
        }
    }

    /**
     * 会话元数据落列(旧 updateConversationMetadataInTransaction,
     * BugleDatabaseOperations.java:518-556):latest_message_id/sort_timestamp、
     * (keepArchived 为假才)unarchive(:532-536)、snippet/preview(:538-539 → :578-596)、
     * sms_service_center(:528-530,接收链传值、sync 链恒 null)、auto-switch(:541-543 →
     * :603-645,决策经 core/domain SelfIdAutoSwitch)。命中 auto-switch 后不广播(sync 链;
     * 接收链的广播由用例在刷新后显式触发,见类 KDoc)。internal = 接收链
     * (ReceiveSmsUseCase/MmsReceiveFinalizer)在事务内直调,与旧接收路径同一入口。
     */
    internal fun updateConversationMetadataInTransaction(
        conversationId: Long,
        messageId: Long,
        latestTimestamp: Long,
        keepArchived: Boolean,
        shouldAutoSwitchSelfId: Boolean,
        smsServiceCenter: String? = null,
    ) {
        val values = ContentValues()
        values.put("latest_message_id", messageId)
        values.put("sort_timestamp", latestTimestamp)
        if (!smsServiceCenter.isNullOrEmpty()) {
            values.put("sms_service_center", smsServiceCenter) // 旧 :528-530
        }
        if (!keepArchived) {
            values.put("archive_status", 0)
        }
        addSnippetTextAndPreviewToContentValues(messageId, values)

        if (shouldAutoSwitchSelfId) {
            addSelfIdAutoSwitchInfoToContentValues(conversationId, messageId, values)
        }

        db.update(
            "conversations", SQLiteDatabase.CONFLICT_NONE, values,
            "_id=?", arrayOf(conversationId.toString()),
        )
    }

    /**
     * snippet/preview(旧 addSnippetTextAndPreviewToContentValues,
     * BugleDatabaseOperations.java:578-596):show_draft = 0;snippet = 文本部件以
     * System.lineSeparator() 拼接(旧 MessageData.getMessageText,MessageData.java:662-673);
     * subject = messages.mms_subject;preview = 第一个可预览附件部件(audio/video/image/
     * vcard,ContentType.java:127-130)。
     */
    private fun addSnippetTextAndPreviewToContentValues(messageId: Long, values: ContentValues) {
        values.put("show_draft", 0)
        var previewType: String? = null
        var previewUri: String? = null
        val text = StringBuilder()
        db.query(
            "SELECT text, uri FROM parts WHERE message_id=?",
            arrayOf(messageId.toString()),
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val partText = if (cursor.isNull(0)) null else cursor.getString(0)
                val partUri = if (cursor.isNull(1)) null else cursor.getString(1)
                // 旧 :666:非附件(uri == null)且非空文本才进 snippet。
                if (partUri == null && !partText.isNullOrEmpty()) {
                    if (text.isNotEmpty()) {
                        text.append(System.lineSeparator())
                    }
                    text.append(partText)
                }
            }
        }
        // preview 走第二遍查询(附件判定需要 content_type;旧 :585-593 取第一个命中即 break)。
        db.query(
            "SELECT uri, content_type FROM parts WHERE message_id=? AND uri IS NOT NULL",
            arrayOf(messageId.toString()),
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val partUri = if (cursor.isNull(0)) null else cursor.getString(0)
                val contentType = if (cursor.isNull(1)) null else cursor.getString(1)
                if (SyncMessageText.isConversationListPreviewableType(contentType)) {
                    previewUri = partUri
                    previewType = contentType
                    break
                }
            }
        }
        values.put("snippet_text", text.toString())
        // 旧 :582:subject_text = message.getMmsSubject()(messages.mms_subject 列)。
        db.query("SELECT mms_subject FROM messages WHERE _id=?", arrayOf(messageId.toString())).use { c ->
            values.put("subject_text", if (c.moveToFirst() && !c.isNull(0)) c.getString(0) else null)
        }
        values.put("preview_content_type", previewType)
        values.put("preview_uri", previewUri)
    }

    /**
     * 会话名/头像重算(旧 updateConversationNameAndAvatarInTransaction,
     * BugleDatabaseOperations.java:771-805:会话存在才刷;以库内参与者回读重算 name/
     * IS_ENTERPRISE/参与者三列)。C5 批量参与者刷新的消费面;旧 :803-804 的 Widget 广播
     * 不做(C2 登记差异 3)。
     */
    internal fun updateConversationNameAndAvatarInTransaction(conversationId: Long) {
        // 旧 :774-777 的存在性守卫(getConversationExists)。
        db.query(
            "SELECT 1 FROM conversations WHERE _id=?", arrayOf(conversationId.toString()),
        ).use { cursor ->
            if (!cursor.moveToFirst()) return
        }
        val stored = getParticipantsForConversation(conversationId)
        val values = ContentValues()
        values.put("name", generateConversationName(stored))
        values.put("IS_ENTERPRISE", if (stored.any { it.isEnterpriseContact }) 1 else 0)
        fillParticipantData(values, stored)
        db.update(
            "conversations", SQLiteDatabase.CONFLICT_NONE, values,
            "_id=?", arrayOf(conversationId.toString()),
        )
    }

    /**
     * 会话 self id 切换(旧 updateConversationSelfIdInTransaction,
     * BugleDatabaseOperations.java:811-820:目标 self 有效(slot != -1)才落列)。
     * C5 会话 self id 回退的消费面。@return 是否落列。
     */
    internal fun updateConversationSelfIdInTransaction(conversationId: Long, selfId: Long): Boolean {
        val values = ContentValues()
        if (addConversationSelfIdToContentValues(selfId, values)) {
            db.update(
                "conversations", SQLiteDatabase.CONFLICT_NONE, values,
                "_id=?", arrayOf(conversationId.toString()),
            )
            return true
        }
        return false
    }

    /**
     * auto-switch 判定(旧 addSelfIdAutoSwitchInfoToContentValues,
     * BugleDatabaseOperations.java:603-645):行级事实(入向性/self id 在场性/槽位/subId/
     * 会话有效订阅)在此读出,**六分支决策**经 core/domain 的 [SelfIdAutoSwitch] 单一事实源
     * (C4 下沉);切时落列仍经 [addConversationSelfIdToContentValues] 的目标 self 有效性
     * 守卫(:652-668)。
     */
    private fun addSelfIdAutoSwitchInfoToContentValues(
        conversationId: Long,
        messageId: Long,
        values: ContentValues,
    ): Boolean {
        // 消息入向性 + self id(:606-615)。
        var messageStatus = 0
        var messageSelfId: Long? = null
        db.query(
            "SELECT message_status, self_id FROM messages WHERE _id=?",
            arrayOf(messageId.toString()),
        ).use { c ->
            if (c.moveToFirst()) {
                messageStatus = c.getInt(0)
                if (!c.isNull(1)) messageSelfId = c.getLong(1)
            }
        }
        val messageSelfRowId = messageSelfId
        val conversationSelfId = getConversationSelfId(conversationId)

        val conversationSelf = conversationSelfId?.let { getParticipantRow(it) }
        val messageSelf = messageSelfRowId?.let { getParticipantRow(it) }

        // 六分支决策(旧 :606-644 的判定段,现 SingleSource = SelfIdAutoSwitch)。
        val shouldSwitch = SelfIdAutoSwitch.shouldSwitch(
            incoming = messageStatus >= INCOMING_STATUS_BASE,
            messageSelfPresent = messageSelf != null,
            conversationSelfPresent = conversationSelf != null,
            messageSelfSlotActive = messageSelf?.isActiveSubscription() ?: false,
            messageSelfSubId = messageSelf?.subId ?: SyncParticipant.DEFAULT_SELF_SUB_ID,
            // 旧 :638-639:会话有效订阅(getEffectiveSubId,PhoneUtils.java:193-198)。
            conversationSelfEffectiveSubId = conversationSelf?.let {
                phone.effectiveSubId(it.subId)
            } ?: SyncParticipant.DEFAULT_SELF_SUB_ID,
        )
        if (!shouldSwitch) return false
        return addConversationSelfIdToContentValues(messageSelfRowId!!, values) // 旧 :641-643
    }

    /**
     * 旧 addConversationSelfIdToContentValues(BugleDatabaseOperations.java:652-668):
     * 目标 self 存在且 slot != -1 才落 current_self_id。
     */
    private fun addConversationSelfIdToContentValues(selfId: Long, values: ContentValues): Boolean {
        db.query(
            "SELECT _id FROM participants WHERE _id=? AND sim_slot_id<>?",
            arrayOf(selfId.toString(), SyncParticipant.INVALID_SLOT_ID.toString()),
        ).use { cursor ->
            if (cursor.count > 0) {
                values.put("current_self_id", selfId.toString())
                return true
            }
        }
        return false
    }

    /** 旧 getConversationSelfId(BugleDatabaseOperations.java:822-836)。 */
    fun getConversationSelfId(conversationId: Long): Long? {
        db.query(
            "SELECT current_self_id FROM conversations WHERE _id=?",
            arrayOf(conversationId.toString()),
        ).use { cursor ->
            if (cursor.moveToFirst() && !cursor.isNull(0)) return cursor.getLong(0)
        }
        return null
    }

    /** 参与者行读取([SyncParticipant.fromRow];旧 getExistingParticipant :871-886 的行级形态)。
     *  internal = 接收链读刷新后的发件人显示名(toast 面)复用。 */
    internal fun getParticipantRow(participantId: Long): SyncParticipant? {
        db.query("SELECT * FROM participants WHERE _id=?", arrayOf(participantId.toString())).use { cursor ->
            if (cursor.moveToFirst()) return SyncParticipant.fromRow(cursor)
        }
        return null
    }

    /** 旧 isBlockedParticipant(BugleDatabaseOperations.java:308-323):_id 命中 + sub_id=-2 的 blocked 列。 */
    private fun isBlockedParticipant(participantId: Long): Boolean {
        db.query(
            "SELECT blocked FROM participants WHERE _id=? AND sub_id=?",
            arrayOf(participantId.toString(), SyncParticipant.OTHER_THAN_SELF_SUB_ID.toString()),
        ).use { cursor ->
            if (cursor.moveToFirst()) return cursor.getInt(0) == 1
        }
        return false
    }

    /**
     * 会话名(旧 ConversationListItemData.generateConversationName,
     * ConversationListItemData.java:485-500):单人 → displayName(preferFullName);
     * 群发 → displayName(取 first name 优先)以 ", " 连接(DIVIDER_TEXT :445)。
     */
    private fun generateConversationName(participants: List<SyncParticipant>): String {
        if (participants.size == 1) {
            return participants[0].displayName(preferFullName = true)
        }
        return participants.joinToString(", ") { it.displayName(preferFullName = false) }
    }

    /**
     * 会话头像 URI(旧 AvatarUriUtil.createAvatarUri 的 sync 命中面):单参与者先取
     * **profile_photo_uri 真照片 URI**(旧 :176-190 的 `profilePhotoUri != null → 返回照片`
     * 分支,android.resource:// 形态除外——Coil/Glance 都不能跨应用读资源 uri,走 tile
     * 兜底,旧 fromLocalResourceWithFallback 同为 tile 语义);无照片时有姓名走 letter tile
     * messaging://avatar/l?n=<名>&i=<lookupKey|名>,无姓名走 identifier 形态
     * messaging://avatar/d?i=<地址>;群发拼 messaging://avatar/g?p=<...>,最多 4 人
     * (AvatarUriUtil.java:92-135/156-176/241-264)。
     *
     * Bug 修复(列表头像恒 fallback):此前照片分支缺失,有照片的联系人也只写 tile uri,
     * 而现代渲染面(Coil 头像加载 / Glance widget)解析不了 messaging:// tile 协议
     * → 加载必败回退首字。tile 形态本身保留:它与现代头像加载面的首字兜底视觉等价,
     * legacy 读面(若有)也仍可解析。
     */
    private fun createAvatarUri(participants: List<SyncParticipant>): Uri {
        fun individual(p: SyncParticipant): Uri {
            val tile: Uri = run {
                val name = p.fullName
                if (!name.isNullOrEmpty() && name[0].isLetter()) {
                    // fromName(:241-254):letter tile + identifier = lookupKey ?: name。
                    Uri.Builder()
                        .scheme("messaging")
                        .authority("avatar")
                        .appendPath("l")
                        .appendQueryParameter("n", name)
                        .appendQueryParameter("i", p.lookupKey ?: name)
                        .build()
                } else {
                    // fromIdentifier(:256-264)。
                    Uri.Builder()
                        .scheme("messaging")
                        .authority("avatar")
                        .appendPath("d")
                        .appendQueryParameter("i", p.normalizedDestination ?: "")
                        .build()
                }
            }
            // 真照片优先(旧 :189-190):tile 仅作无照片/不可加载照片的兜底。
            val photo = p.profilePhotoUri?.takeIf { it.isNotEmpty() }?.let(Uri::parse)
            return when {
                photo != null && photo.scheme != "android.resource" -> photo
                else -> tile
            }
        }
        if (participants.size == 1) return individual(participants[0])
        // joinAvatarUriToGroup(:114-136):最多 4 个参与者 uri 拼 g 型。
        val builder = Uri.Builder().scheme("messaging").authority("avatar").appendPath("g")
        for (p in participants.take(MAX_GROUP_PARTICIPANTS)) {
            builder.appendQueryParameter("p", individual(p).toString())
        }
        return builder.build()
    }

    private companion object {
        /** MessageData.BUGLE_STATUS_FIRST_INCOMING = 100(MessageData.java:189;入向判定基线)。 */
        const val INCOMING_STATUS_BASE: Int = 100

        /** 旧 AvatarUriUtil.MAX_GROUP_PARTICIPANTS(AvatarUriUtil.java:70)。 */
        const val MAX_GROUP_PARTICIPANTS: Int = 4
    }
}

/**
 * 同步参与者模型:旧 `ParticipantData`(src/com/android/messaging/datamodel/data/
 * ParticipantData.java)中被 sync 链消费的最小面。self 行仅 sub_id 有效(其余列空,
 * getSelfParticipant :264-283);他人行经 raw phone 构造(getFromRawPhoneBySimLocale
 * :251-262):send = Unicode 数字替换后的原串(:206)、normalized = E164 规范化(:254-256)、
 * display = formatForDisplay(:257-259)、email 判定(:207)、unknown sender 复位
 * (maybeSetupUnknownSender :313-321)。
 */
class SyncParticipant private constructor(
    val isSelf: Boolean,
    val subId: Int,
    val slotId: Int,
    val sendDestination: String?,
    val normalizedDestination: String?,
    val displayDestination: String?,
    val fullName: String?,
    val firstName: String?,
    val profilePhotoUri: String?,
    val contactId: Long,
    val lookupKey: String?,
    val blocked: Boolean,
    val subscriptionColor: Int,
    val subscriptionName: String?,
    /** 匹配联系人在 CP2 里的主数据地址(ParticipantData.java:114,contact_destination 列;
     * 仅刷新面写入,C5;插入路径不落列——旧 toContentValues 亦不写,ParticipantData.java:520-541)。 */
    val contactDestination: String? = null,
) {

    /** 旧 isEmail(:503-505,构造时按 MmsSmsUtils.isEmailAddress 语义判定,见 [SyncPhoneCodec])。 */
    val isEmail: Boolean = SyncPhoneCodec.isEmailAddress(sendDestination)

    /** 旧 isContactIdResolved(:507-509):contactId 已被刷新面解析(非"未解析"哨兵)。 */
    val isContactIdResolved: Boolean
        get() = contactId != CONTACT_ID_NOT_RESOLVED

    /**
     * 刷新面的字段替换(旧 ParticipantRefresh 直接改 ParticipantData 私有字段,如
     * setContactId/setFullName/updateSubscriptionInfoForSelfIfChanged;新栈不可变行模型以
     * 显式 copy 表达同一语义)。仅刷新面(ParticipantRefresher)使用。
     */
    fun copy(
        slotId: Int = this.slotId,
        sendDestination: String? = this.sendDestination,
        normalizedDestination: String? = this.normalizedDestination,
        displayDestination: String? = this.displayDestination,
        fullName: String? = this.fullName,
        firstName: String? = this.firstName,
        profilePhotoUri: String? = this.profilePhotoUri,
        contactId: Long = this.contactId,
        lookupKey: String? = this.lookupKey,
        subscriptionColor: Int = this.subscriptionColor,
        subscriptionName: String? = this.subscriptionName,
        contactDestination: String? = this.contactDestination,
    ): SyncParticipant = SyncParticipant(
        isSelf = isSelf,
        subId = subId,
        slotId = slotId,
        sendDestination = sendDestination,
        normalizedDestination = normalizedDestination,
        displayDestination = displayDestination,
        fullName = fullName,
        firstName = firstName,
        profilePhotoUri = profilePhotoUri,
        contactId = contactId,
        lookupKey = lookupKey,
        blocked = blocked,
        subscriptionColor = subscriptionColor,
        subscriptionName = subscriptionName,
        contactDestination = contactDestination,
    )

    /** 企业联系人判定(旧 ConversationListItemData.hasAnyEnterpriseContact :447-455 的单行形态;
     * ContactUtil.isEnterpriseContactId = ContactsContract.Contacts.isEnterpriseContactId)。 */
    val isEnterpriseContact: Boolean
        get() = ContactsContract.Contacts.isEnterpriseContactId(contactId)

    /** 旧 isActiveSubscription(:464-466):slot 基,默认 self 行(未知槽位)恒非活跃。 */
    fun isActiveSubscription(): Boolean = slotId != INVALID_SLOT_ID

    /** 旧 isUnknownSender(:515-518)。 */
    fun isUnknownSender(): Boolean = sendDestination == UNKNOWN_SENDER_DESTINATION

    /**
     * 旧 getDisplayName(:347-373):preferFullName → fullName ?? firstName ?? display ??
     * "Unknown sender"(R.string.unknown_sender,res/values/strings.xml:140 的字面量,
     * :core:data 不引 app 资源)。
     */
    fun displayName(preferFullName: Boolean): String {
        if (preferFullName) {
            if (!fullName.isNullOrEmpty()) return fullName
            if (!firstName.isNullOrEmpty()) return firstName
        } else {
            if (!firstName.isNullOrEmpty()) return firstName
            if (!fullName.isNullOrEmpty()) return fullName
        }
        if (!displayDestination.isNullOrEmpty()) return displayDestination
        return UNKNOWN_SENDER_DISPLAY
    }

    /**
     * 旧 toContentValues(:520-541):unknown sender 行只落 sub/slot/send(+常量列)——
     * display/normalized/姓名列刻意留空(:526-532;显示串由读取侧 on-the-fly 生成,
     * maybeSetupUnknownSender :313-321 注释)。
     */
    fun toContentValues(): ContentValues {
        val values = ContentValues()
        values.put("sub_id", subId)
        values.put("sim_slot_id", slotId)
        values.put("send_destination", sendDestination)
        if (!isUnknownSender()) {
            values.put("display_destination", displayDestination)
            values.put("normalized_destination", normalizedDestination)
            values.put("full_name", fullName)
            values.put("first_name", firstName)
        }
        values.put("profile_photo_uri", profilePhotoUri)
        values.put("contact_id", contactId)
        values.put("lookup_key", lookupKey)
        values.put("blocked", blocked)
        values.put("subscription_color", subscriptionColor)
        values.put("subscription_name", subscriptionName)
        return values
    }

    companion object {
        /** ParticipantData.DEFAULT_SELF_SUB_ID = -1(:51)。 */
        const val DEFAULT_SELF_SUB_ID: Int = -1

        /** ParticipantData.OTHER_THAN_SELF_SUB_ID = -2(:54)。 */
        const val OTHER_THAN_SELF_SUB_ID: Int = -2

        /** ParticipantData.INVALID_SLOT_ID = -1(:57)。 */
        const val INVALID_SLOT_ID: Int = -1

        /** 未知发件人哨兵(getUnknownSenderDestination :102-106 的原字面量)。 */
        const val UNKNOWN_SENDER_DESTINATION: String = "\u02BCUNKNOWN_SENDER!\u02BC"

        /** 显示名回退(R.string.unknown_sender,strings.xml:140)。 */
        const val UNKNOWN_SENDER_DISPLAY: String = "Unknown sender"

        /** PARTICIPANT_CONTACT_ID_NOT_RESOLVED(:60)。 */
        const val CONTACT_ID_NOT_RESOLVED: Long = -1L

        /** 订阅色透明(Color.TRANSPARENT,:214/280)。 */
        const val SUBSCRIPTION_COLOR_TRANSPARENT: Int = 0

        /** self 行(getSelfParticipant :264-283):仅 subId,其余空/哨兵。 */
        fun selfParticipant(subId: Int): SyncParticipant = SyncParticipant(
            isSelf = true,
            subId = subId,
            slotId = INVALID_SLOT_ID,
            sendDestination = null,
            normalizedDestination = null,
            displayDestination = null,
            fullName = null,
            firstName = null,
            profilePhotoUri = null,
            contactId = CONTACT_ID_NOT_RESOLVED,
            lookupKey = null,
            blocked = false,
            subscriptionColor = SUBSCRIPTION_COLOR_TRANSPARENT,
            subscriptionName = null,
        )

        /**
         * 他人行(getFromRawPhoneBySimLocale :251-262):send = Unicode 数字替换、
         * email 判定、normalized(SIM locale)、display(formatForDisplay)、
         * unknown sender 复位。
         */
        fun fromRawPhoneBySimLocale(
            phoneNumber: String,
            subId: Int,
            codec: SyncPhoneCodec,
        ): SyncParticipant {
            val sendDestination = SyncPhoneCodec.replaceUnicodeDigits(phoneNumber) // :206
            val isEmail = SyncPhoneCodec.isEmailAddress(sendDestination) // :207
            val normalized =
                if (isEmail) sendDestination else codec.canonicalBySimLocale(sendDestination, subId)
            val display = if (isEmail) normalized else codec.formatForDisplay(normalized)
            return rawPhoneParticipant(sendDestination, normalized, display)
        }

        /**
         * 他人行(发送链形态,ParticipantData.getFromRawPhoneBySystemLocale :481-495;
         * S9/T3.1):与 [fromRawPhoneBySimLocale] 同一构造,规范化**恒走系统 locale 国别**
         * ——旧发送入口不用 SIM 国别(收件人归属未知,系统 locale 是用户心智)。
         */
        fun fromRawPhoneBySystemLocale(
            phoneNumber: String,
            codec: SyncPhoneCodec,
        ): SyncParticipant {
            val sendDestination = SyncPhoneCodec.replaceUnicodeDigits(phoneNumber)
            val isEmail = SyncPhoneCodec.isEmailAddress(sendDestination)
            val normalized =
                if (isEmail) sendDestination else codec.canonicalBySystemLocale(sendDestination)
            val display = if (isEmail) normalized else codec.formatForDisplay(normalized)
            return rawPhoneParticipant(sendDestination, normalized, display)
        }

        /** 两个 raw 工厂共用的构造尾(行构造 + maybeSetupUnknownSender :313-321 复位)。 */
        private fun rawPhoneParticipant(
            sendDestination: String,
            normalized: String,
            display: String,
        ): SyncParticipant {
            val participant = SyncParticipant(
                isSelf = false,
                subId = OTHER_THAN_SELF_SUB_ID,
                slotId = INVALID_SLOT_ID,
                sendDestination = sendDestination,
                normalizedDestination = normalized,
                displayDestination = display,
                fullName = null,
                firstName = null,
                profilePhotoUri = null,
                contactId = CONTACT_ID_NOT_RESOLVED,
                lookupKey = null,
                blocked = false,
                subscriptionColor = SUBSCRIPTION_COLOR_TRANSPARENT,
                subscriptionName = null,
            )
            if (participant.isUnknownSender()) {
                // maybeSetupUnknownSender(:313-321):display/fullName = 本地化未知发件人。
                return SyncParticipant(
                    isSelf = false,
                    subId = OTHER_THAN_SELF_SUB_ID,
                    slotId = INVALID_SLOT_ID,
                    sendDestination = sendDestination,
                    normalizedDestination = normalized,
                    displayDestination = UNKNOWN_SENDER_DISPLAY,
                    fullName = UNKNOWN_SENDER_DISPLAY,
                    firstName = null,
                    profilePhotoUri = null,
                    contactId = CONTACT_ID_NOT_RESOLVED,
                    lookupKey = null,
                    blocked = false,
                    subscriptionColor = SUBSCRIPTION_COLOR_TRANSPARENT,
                    subscriptionName = null,
                )
            }
            return participant
        }

        /** 从 participants 表行构造(getFromCursor :129-150;email 判定取 send_destination,:144)。 */
        fun fromRow(cursor: Cursor): SyncParticipant {
            fun str(column: String): String? {
                val idx = cursor.getColumnIndexOrThrow(column)
                return if (cursor.isNull(idx)) null else cursor.getString(idx)
            }
            fun int(column: String): Int = cursor.getInt(cursor.getColumnIndexOrThrow(column))
            val sendDestination = str("send_destination")
            return SyncParticipant(
                isSelf = int("sub_id") != OTHER_THAN_SELF_SUB_ID,
                subId = int("sub_id"),
                slotId = int("sim_slot_id"),
                sendDestination = sendDestination,
                normalizedDestination = str("normalized_destination"),
                displayDestination = str("display_destination"),
                fullName = str("full_name"),
                firstName = str("first_name"),
                profilePhotoUri = str("profile_photo_uri"),
                contactId = cursor.getLong(cursor.getColumnIndexOrThrow("contact_id")),
                lookupKey = str("lookup_key"),
                blocked = int("blocked") != 0,
                subscriptionColor = int("subscription_color"),
                subscriptionName = str("subscription_name"),
                contactDestination = str("contact_destination"),
            )
        }
    }
}

/**
 * 号码编解码(旧 PhoneUtils 的 sync 命中面:getCanonicalBySimLocale :493-520、
 * formatForDisplay :549-569、getEffectiveSubId :193-198;email 判定 =
 * MmsSmsUtils.isEmailAddress :94-105;Unicode 数字 = TextUtil.replaceUnicodeDigits :46-57)。
 */
class SyncPhoneCodec(
    private val simCountryForSub: (Int) -> String?,
    private val defaultSmsSubscriptionId: () -> Int,
    private val canonicalCache: MutableMap<Pair<String, String?>, String> = HashMap(),
) {

    /** SIM 国别(优先)否则系统 locale 国别(旧 getSimOrDefaultLocaleCountry,PhoneUtils.java:417-423)。 */
    private fun simOrDefaultLocaleCountry(subId: Int): String? =
        simCountryForSub(subId) ?: systemCountry()

    private fun systemCountry(): String? =
        Locale.getDefault().country.ifEmpty { null }?.uppercase()

    /** 旧 getCanonicalBySimLocale(getCanonicalByCountry :505-520):E164 或原串,带缓存。 */
    fun canonicalBySimLocale(phoneText: String, subId: Int): String {
        val country = simOrDefaultLocaleCountry(subId)
        val key = phoneText to country
        canonicalCache[key]?.let { return it }
        val canonical = validE164(phoneText, country) ?: phoneText
        canonicalCache[key] = canonical
        return canonical
    }

    /**
     * 系统国别规范化(旧 getCanonicalBySystemLocale,PhoneUtils.kt;S9/T3.1 发送链入口):
     * 恒走系统 locale 国别,不用 SIM 国别——发送时收件人归属未知,系统 locale 是用户心智。
     */
    fun canonicalBySystemLocale(phoneText: String): String {
        val country = systemCountry()
        val key = phoneText to country
        canonicalCache[key]?.let { return it }
        val canonical = validE164(phoneText, country) ?: phoneText
        canonicalCache[key] = canonical
        return canonical
    }

    /**
     * 旧 formatForDisplay(PhoneUtils.java:549-569):数字位数 < 6 原样;系统国别码与
     * 号码国别码一致 → NATIONAL,否则 INTERNATIONAL;解析失败原样。
     */
    fun formatForDisplay(phoneText: String): String {
        if (phoneText.isEmpty() || phoneText.replace(Regex("\\D"), "").length < MIN_LENGTH_TO_FORMAT) {
            return phoneText
        }
        val util = PhoneNumberUtil.getInstance()
        val systemCountry = systemCountry()
        val systemCountryCode =
            if (systemCountry == null) 0 else util.getCountryCodeForRegion(systemCountry)
        return try {
            val parsed = util.parse(phoneText, systemCountry)
            val format =
                if (systemCountryCode > 0 && parsed.countryCode == systemCountryCode) {
                    PhoneNumberFormat.NATIONAL
                } else {
                    PhoneNumberFormat.INTERNATIONAL
                }
            util.format(parsed, format)
        } catch (_: NumberParseException) {
            phoneText
        }
    }

    /** 旧 getEffectiveSubId(PhoneUtils.java:193-198):默认订阅映射到系统默认 SMS 订阅。 */
    fun effectiveSubId(subId: Int): Int {
        if (subId == SyncParticipant.DEFAULT_SELF_SUB_ID) {
            val systemDefault = defaultSmsSubscriptionId()
            // 旧 221-228:系统负值一律归 -1。
            return if (systemDefault < 0) SyncParticipant.DEFAULT_SELF_SUB_ID else systemDefault
        }
        return subId
    }

    companion object {
        /** 旧 MINIMUM_PHONE_NUMBER_LENGTH_TO_FORMAT(PhoneUtils.java:68)。 */
        private const val MIN_LENGTH_TO_FORMAT = 6

        /**
         * 旧 TextUtil.replaceUnicodeDigits(TextUtil.java:46-57):Unicode 数字字符
         * (Character.digit 可解析的)替换为 ASCII 数字,其余字符原样。
         */
        fun replaceUnicodeDigits(number: String): String {
            val sb = StringBuilder(number.length)
            for (c in number) {
                val digit = Character.digit(c, 10)
                if (digit != -1) sb.append(digit) else sb.append(c)
            }
            return sb.toString()
        }

        /**
         * 旧 getValidE164Number(:462-474):parse + isValidNumber → E164;否则 null。
         * (u10 收尾:实例方法与本伴生 [canonicalForMatching] 共用。)
         */
        private fun validE164(phoneText: String, country: String?): String? {
            val util = PhoneNumberUtil.getInstance()
            return try {
                val number = util.parse(phoneText, country)
                if (util.isValidNumber(number)) {
                    util.format(number, PhoneNumberFormat.E164)
                } else {
                    null
                }
            } catch (_: NumberParseException) {
                null
            }
        }

        /**
         * 规则键/匹配归一化(u10 收尾;票面 §4「归一化匹配需接 SyncPhoneCodec」的
         * 落实):系统 locale 国别 parse → E164;解析失败或非常规号码(短号/字母
         * 发件人/email)原串返回。写路径与读路径同用——两侧同法即 +86 前缀、空白/
         * 横线、Unicode 数字等格式变体等价。
         */
        fun canonicalForMatching(phoneText: String): String {
            val country = Locale.getDefault().country.ifEmpty { null }?.uppercase()
            return validE164(phoneText, country) ?: phoneText
        }

        /**
         * 旧 MmsSmsUtils.isEmailAddress(MmsSmsUtils.java:78-105):先剥
         * `Name <addr>` 外壳(extractAddrSpec :83-91),再按
         * android.util.Patterns.EMAIL_ADDRESS 全串匹配。
         */
        fun isEmailAddress(address: String?): Boolean {
            if (address.isNullOrEmpty()) return false
            val s = extractAddrSpec(address)
            return android.util.Patterns.EMAIL_ADDRESS.matcher(s).matches()
        }

        /** 旧 extractAddrSpec(MmsSmsUtils.java:83-91;线程 id 解析与接收链共用)。 */
        fun extractAddrSpec(address: String): String {
            val match = NAME_ADDR_EMAIL_PATTERN.matcher(address)
            return if (match.matches()) match.group(2) ?: address else address
        }

        /** 旧 NAME_ADDR_EMAIL_PATTERN(MmsSmsUtils.java:78-79)。 */
        private val NAME_ADDR_EMAIL_PATTERN =
            Regex("\\s*(\"[^\"]*\"|[^<>\"]+)\\s*<([^<>]+)>\\s*").toPattern()
    }
}

/** 文本/预览判定(旧 MessageData.getMessageText 与 ContentType 预览面的行级等价物)。 */
internal object SyncMessageText {

    /**
     * 旧 MessageData.getMessageText(MessageData.java:662-673):非附件且非空文本的部件,
     * 以 System.lineSeparator() 拼接(part = (text, uri) 对;uri 非空即附件 :306-308)。
     */
    fun joinMessageText(parts: List<Pair<String?, String?>>): String {
        val text = StringBuilder()
        for ((partText, partUri) in parts) {
            if (partUri == null && !partText.isNullOrEmpty()) {
                if (text.isNotEmpty()) text.append(System.lineSeparator())
                text.append(partText)
            }
        }
        return text.toString()
    }

    /**
     * 旧 ContentType.isConversationListPreviewableType(ContentType.java:127-130):
     * audio/video/image 前缀型 + vCard 精确型(TEXT_VCARD = "text/vCard",
     * ContentType.java:118-121)。
     */
    fun isConversationListPreviewableType(contentType: String?): Boolean {
        if (contentType == null) return false
        return contentType.startsWith("audio/") ||
            contentType.startsWith("video/") ||
            contentType.startsWith("image/") ||
            contentType.equals("text/vCard", ignoreCase = true)
    }
}
