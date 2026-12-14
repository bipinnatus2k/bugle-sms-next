package dev.bipinnatus.messaging.core.data.receive

import android.content.ContentValues
import android.content.Context
import android.os.UserManager
import android.provider.Telephony.Sms
import android.text.TextUtils
import androidx.room.withTransaction
import dev.bipinnatus.messaging.core.data.BugleDatabase
import dev.bipinnatus.messaging.core.data.dao.messageTextPart
import dev.bipinnatus.messaging.core.data.debug.RingLog
import dev.bipinnatus.messaging.core.data.di.ConversationSelfIdNotifierAccess
import dev.bipinnatus.messaging.core.data.di.ConversationUiReadAccess
import dev.bipinnatus.messaging.core.data.di.SyncAccess
import dev.bipinnatus.messaging.core.data.entity.MessageAnalysisEntity
import dev.bipinnatus.messaging.core.data.entity.MessageEntity
import dev.bipinnatus.messaging.core.data.sync.SyncConversationOrchestrator
import dev.bipinnatus.messaging.core.data.sync.SyncParticipant
import dev.bipinnatus.messaging.core.domain.InterceptRulesSource
import dev.bipinnatus.messaging.core.domain.MessageAnalysis
import dev.bipinnatus.messaging.core.domain.MessageTagsJson
import dev.bipinnatus.messaging.core.domain.MessageState
import dev.bipinnatus.messaging.core.domain.Protocol
import dev.bipinnatus.messaging.core.domain.SelfIdAutoSwitch
import dev.bipinnatus.messaging.core.domain.SenderVerdict
import dev.bipinnatus.messaging.core.domain.SmsContentAnalyzer
import dev.bipinnatus.messaging.core.domain.SpamVerdict
import dev.bipinnatus.messaging.core.domain.TelephonySmsGateway
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/**
 * SMS 接收入库用例(Y4 建链,S6/C4 **事务自持**):旧
 * `ReceiveSmsMessageAction.executeAction` 的 SMS 主分支(ReceiveSmsMessageAction.java:60-181)
 * 的编排权接收者。C4 起落库链不再委托 legacy BugleDatabaseOperations——thread 解析、
 * blocked 判定、会话 get-or-create、self/sender 参与者(含 SubscriptionInfo 回填)、
 * 消息+parts 落库、会话元数据刷新(auto-switch 决策经 core/domain [SelfIdAutoSwitch])
 * 全部在 [SyncConversationOrchestrator] + Room 事务内完成;等价性由接收面特征测试
 * (ReceiveSmsMessageActionCharacterizationTest,断言零改)机判。
 *
 * ## 用例持有什么 / 委托什么
 *
 * **持有(本类内的编排逻辑)**:
 *  - subId 缺省(`Sms.SUBSCRIPTION_ID` 缺失 → 旧 DEFAULT_SELF_SUB_ID = -1,
 *    ReceiveSmsMessageAction.java:67-70);
 *  - 发件人地址缺省(空地址 → legacy unknown-sender 哨兵并回写 values,:72-77;哨兵字面量
 *    已收编为 [SyncParticipant.UNKNOWN_SENDER_DESTINATION],与 legacy 同串);
 *  - 接收前置顺序(:78-98 的原样顺序):构建发件人 → 记 sync 时刻
 *    ([SyncAccess.onNewMessageInserted]) → thread id 解析(网关
 *    [TelephonySmsGateway.getOrCreateThreadId])→ blocked 判定 → 会话 get-or-create
 *    (收件人 = 发送者)→ focus/observable 读点([ConversationUiReadAccess]);
 *  - read/seen 判定(read = values READ || focused;seen = read || observable || blocked,
 *    :107-110)与 telephony 侧 read 回写、seen 无条件置 1(:111-114——W1c 惊讶点 3);
 *  - 事务内编排(:140-161):参与者两行 → INCOMING_COMPLETE 消息 + text part → 元数据刷新
 *    (smsServiceCenter/keepArchived=blocked/auto-switch=true)→ **无条件** self id 广播
 *    (W1c 惊讶点 2 quirk 经读缝原样保留)→ 接收 toast;
 *  - ContentValues → [TelephonySmsGateway.IncomingSms] 的列映射(telephony 收件箱插入面);
 *  - secondary user 判定(UserManager.isSystemUser,C3 TelephonySyncObserver 同款换算)。
 *
 * **委托([LegacySmsReceiveOperations],S6/C4 收窄后的残余面)**:通知本体
 * ([LegacySmsReceiveOperations.notifyReceiveHandled],通知状态机按票面"刻意不做"归
 * legacy)与接收 toast。
 *
 * ## 与旧路径的对应关系
 *
 * ```
 * ReceiveSmsMessageAction.executeAction            ← 翻转点(:app,薄壳)
 *   └─ ReceiveSmsUseCase.receive(messageValues)     ← 本类
 *        ├─ 发件人构建(orchestrator.newOtherParticipant)                         [纯]
 *        ├─ SyncAccess.onNewMessageInserted(received)                             [sync 缝]
 *        ├─ TelephonySmsGateway.getOrCreateThreadId(address)                      [X3 网关]
 *        ├─ orchestrator.isBlockedDestination / getOrCreateConversationFromRecipient
 *        ├─ ConversationUiReadAccess:isFocusedConversation / isNewMessageObservable [UI 读缝]
 *        ├─ read/seen 判定 + values 回写(本类,纯)
 *        ├─ TelephonySmsGateway.insertInbox(telephony 收件箱 insert)              [X3 网关]
 *        ├─ Room 事务:参与者两行(SubscriptionInfo/CP2 刷新回填)→ 消息+text part →
 *        │    元数据刷新(auto-switch = true)→ 无条件广播 → toast
 *        └─ legacy.notifyReceiveHandled(BugleNotifications + provider notifies)   [委托]
 *   └─ (action 侧保留)ProcessPendingMessagesAction.scheduleProcessPendingMessagesAction(
 *        false, this) —— 排队扳机仍以**正在执行的 action** 为 MMS background-work 载体。
 * ```
 *
 * 线程模型:调用方为 legacy 工作线程(ActionService worker / 测试 worker);挂起面(网关/
 * Room 事务)在本方法内以 runBlocking 收口(与旧码同为同步方法体)。
 */
class ReceiveSmsUseCase(
    private val context: Context,
    private val database: BugleDatabase,
    private val gateway: TelephonySmsGateway,
    private val legacy: LegacySmsReceiveOperations,
    /**
     * u9 门禁分析器(:core:analysis 规则包,DataModule 经图注入)。失败策略在实现内
     * 归一 UNKNOWN——本链不感知分析故障(票面 §3.1:分析层永远不能成为丢短信的原因)。
     */
    private val analyzer: SmsContentAnalyzer,
    /**
     * u10:发件人规则快照读(白/黑名单,缓存 O(1);白=ALLOW 恒不拦、黑=DENY 恒拦、
     * NEUTRAL=引擎 verdict 照旧;白优先于黑)。**黑名单高于 per-sub 开关**——用户
     * 手动拉黑是显式意志,开关关时仍拦(票面 §1.4)。
     */
    private val interceptRules: InterceptRulesSource,
    /**
     * u9 per-sub 垃圾拦截开关(DataModule 投影 SettingsRepository,同引擎
     * deliveryReportsSource 先例;默认 true = 票面 §7 裁定 5「默认开」)。**只门禁
     * 拦截**:分析照跑(验证码提取不受连坐),verdict=SPAM 且开关关 → intercepted=0
     * 落行(判定保观测),消息行为与旧链一致(票面 §3.2/§3.5 的 intercepted 位细化,
     * 见 MessageAnalysisEntity KDoc)。
     */
    private val spamFilterEnabled: suspend (Int) -> Boolean = { true },
    /**
     * T5 异步打标分类器(u15;:core:analysis 实现经图注入)。null = 不打标
     * (既有装配/测试替身零波;生产由 DataModule 注入真实分类器)。
     */
    private val tagClassifier: dev.bipinnatus.messaging.core.domain.MessageTagClassifier? = null,
    /**
     * T5 打标腿作用域(缺省 IO 单例;测试注入受控调度器以断言落库)。
     */
    private val tagScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    /**
     * 编排器工厂(**每次 receive 新建一个**):新实例 = 无跨条缓存(threadToConversationId
     * 等),与旧接收路径"逐次查库、无 ThreadInfoCache"的语义一致(缓存等价物只属于 sync 链)。
     */
    private val orchestratorFactory: (TelephonySmsGateway) -> SyncConversationOrchestrator,
    /**
     * 副用户判定(旧 OsUtil.isSecondaryUser,OsUtil.java:40-56:serial != 0;缺省 =
     * UserManager.isSystemUser 取反,C3 TelephonySyncObserver 同款换算)。参数化为测试
     * 注入位(fake 面,ReceiveSmsUseCaseTest 的主/secondary 分支锁定)。
     */
    private val isSecondaryUser: () -> Boolean = {
        context.getSystemService(UserManager::class.java)?.isSystemUser != true
    },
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

        // Make sure we have a sender address(:72-77;哨兵串与 legacy
        // ParticipantData.getUnknownSenderDestination 同字面量,locale 契约不收编)。
        var address = messageValues.getAsString(Sms.ADDRESS)
        if (TextUtils.isEmpty(address)) {
            address = SyncParticipant.UNKNOWN_SENDER_DESTINATION
            messageValues.put(Sms.ADDRESS, address)
        }

        val received = messageValues.getAsLong(Sms.DATE) ?: 0L
        // 每次接收一个编排器(见工厂参数 KDoc);刷新钩子由工厂装配(SubscriptionInfo/CP2)。
        val orchestrator = orchestratorFactory(gateway)

        // ---- 接收前置(旧 :78-98 的原样顺序)------------------------------------
        // 构建发件人(旧 :80-79 ParticipantData.getFromRawPhoneBySimLocale)。
        val sender = orchestrator.newOtherParticipant(address, subId)
        // Inform sync that message has been added at local received timestamp(旧 :82-83)。
        SyncAccess.onNewMessageInserted(context, received)
        // Make sure we've got a thread id(旧 :87-89;失败抛 IllegalArgumentException,
        // 与旧 MmsSmsUtils.Threads.getOrCreateThreadId 同语义)。
        val threadId = runBlocking { gateway.getOrCreateThreadId(address) }
        // blocked 判定(旧 :91-92;participants.blocked,normalized + sub_id = -2)。
        val blocked = orchestrator.isBlockedDestination(sender.normalizedDestination)
        // 会话 get-or-create,收件人 = 发送者(旧 :94-96 getOrCreateConversationFromRecipient;
        // blocked 以 archived 语义传入,旧 :188 同参)。S16/D9:方法自身事务自持，
        // check-then-insert 与并发接收/发送串行化。
        val conversationId = runBlocking {
            orchestrator.getOrCreateConversationFromRecipient(
                threadId,
                subId,
                archived = blocked,
                recipient = address,
            )
        }.toString()
        // focus/observable 读点(旧 :98-99 经 DataModel;原样保留在 legacy,经 UI 读缝)。
        val ui = ConversationUiReadAccess.reads(context)
        val inFocusedConversation = ui.isFocusedConversation(conversationId)
        val inObservableConversation = ui.isNewMessageObservable(conversationId)

        // ---- u9 门禁分析(通知弹出之前;票面 §0 硬约束 1)------------------------
        // 分析**照跑**(开关只门禁拦截):verdict=SPAM 且开关开 → intercepted(拦截,
        // 跳元数据推进/通知/toast/广播);开关关 → 分析行照落、验证码照提取、
        // intercepted=0(消息行为与旧链一致)。失败/超时 → UNKNOWN(照常)。
        val text = messageValues.getAsString(Sms.BODY) ?: ""
        val gate = analyzeForGate(address, text, subId)
        val isSpam = gate.isSpam

        val inserted: Boolean
        var messageId: String? = null
        if (!isSecondaryUser()) {
            // Only the primary user inserts(旧 :100-114;secondary user 只走通知)。
            // 旧接收链(SmsReceiver)恒预填 READ;其他入口(调试注入)缺键时按未读。
            // u9:拦截行 read=0(用户未读,垃圾箱未读标记面)、seen=1(系统已处置,
            // 不参与提醒门;票面 §3.2 第 4 条)。
            val (read, seen) = resolveReadSeen(
                isSpam = isSpam,
                baseRead = (messageValues.getAsBoolean(Sms.Inbox.READ) ?: false) ||
                    inFocusedConversation,
                inObservable = inObservableConversation,
                blocked = blocked,
            )
            messageValues.put(Sms.Inbox.READ, if (read) 1 else 0)
            // incoming messages are marked as seen in the telephony db(telephony SEEN 恒 1,
            // 与 bugle 行的 seen/read 无对齐关系——W1c 惊讶点 3)。
            messageValues.put(Sms.Inbox.SEEN, 1)

            // Insert into telephony(旧 :117-127 的 ContentResolver.insert → X3 网关;返回
            // null = telephony insert 失败,旧码同样继续落 bugle 行,uri 记 null)。
            // u9:**拦截行照插**(系统底账不变;sync 复合同 URI 不重复落库,判定随
            // analysis 行存续,票面 §3.2 第 5 条)。
            val telephonyUri = runBlocking {
                gateway.insertInbox(messageValues.toIncomingSms(subId, read, threadId))
            }

            // bugle 落库事务(旧 :140-161 的语句序列;Room 单事务)。
            messageId = runBlocking {
                database.withTransaction {
                    // 发件人/self 参与者 get-or-create(旧 :143-146;插入前经刷新钩子回填
                    // SubscriptionInfo 槽位/号码——auto-switch 的使能事实,W1c 惊讶点 1)。
                    val senderParticipantId = orchestrator.getOrCreateParticipant(sender)
                    val selfId = orchestrator.getOrCreateParticipant(
                        SyncParticipant.selfParticipant(subId),
                    )

                    // MessageData.createReceivedSmsMessage 的列语义(MessageData.java:278-296):
                    // INCOMING_COMPLETE + SMS 协议 + 一条 text part,其余列取缺省。
                    val rowId = database.syncDao().insertSyncMessage(
                        MessageEntity(
                            conversationId = conversationId.toLong(),
                            senderParticipantId = senderParticipantId,
                            selfParticipantId = selfId,
                            sentTimestamp = messageValues.getAsLong(Sms.DATE_SENT) ?: 0L,
                            receivedTimestamp = received,
                            protocol = Protocol.SMS.toLegacyValue(),
                            status = MessageState.INCOMING_COMPLETE.toLegacyValue(),
                            seen = if (seen) 1 else 0,
                            read = if (read) 1 else 0,
                            smsMessageUri = telephonyUri,
                            // 伪主题(Sms.SUBJECT;解析路径仅非空才写入,可为 null)。
                            mmsSubject = messageValues.getAsString(Sms.SUBJECT),
                            smsPriority = 0,
                            smsMessageSize = 0L,
                            mmsExpiry = 0L,
                            rawTelephonyStatus = 0,
                            retryStartTimestamp = 0L,
                        ),
                    )
                    database.syncDao().insertSyncPart(
                        messageTextPart(rowId, conversationId.toLong(), text),
                    )

                    // u9:分析行与消息行同事务(原子,票面 §3.2;REPLACE 幂等)。
                    // intercepted = 门禁是否实际生效(语义锚,见实体 KDoc)。
                    database.analysisDao().insertAnalysis(
                        MessageAnalysisEntity(
                            messageId = rowId,
                            spamVerdict = gate.analysis.spamVerdict.name,
                            spamScore = gate.analysis.spamScore,
                            spamSource = gate.analysis.spamSource.name,
                            verificationCode = gate.analysis.verificationCode,
                            latencyUs = gate.latencyUs,
                            analyzedAt = received,
                            intercepted = gate.interceptedColumn,
                        ),
                    )

                    // u9:拦截行跳过整块会话状态触碰(票面 §3.2 第 1 条)——元数据
                    // 刷新/latest_message_id/snippet/auto-switch 都不动;垃圾首条创建
                    // 的会话因 sort_timestamp 保持 0 而天然不出现在列表。
                    if (!isSpam) {
                        // 会话元数据刷新(旧 :152-156:smsServiceCenter 条件、
                        // keepArchived = blocked、shouldAutoSwitchSelfId = true;auto-switch
                        // 决策经 domain SelfIdAutoSwitch)。
                        orchestrator.updateConversationMetadataInTransaction(
                            conversationId = conversationId.toLong(),
                            messageId = rowId,
                            latestTimestamp = received,
                            keepArchived = blocked,
                            shouldAutoSwitchSelfId = true,
                            // Only set service center if message REPLY_PATH_PRESENT = 1(旧 :135-139)。
                            smsServiceCenter = conversationServiceCenter(messageValues),
                        )

                        // **无条件** self id 广播(旧 :549-555 的 quirk:忽略切换布尔,
                        // 未切换也通告当前 self id;接收面特征测试 #2/#3 锁定)。
                        // u9 条件化(票面 §6.1 惊讶点 2 翻案):拦截行不广播——垃圾
                        // 不得触碰会话状态。
                        ConversationSelfIdNotifierAccess.notifier(context)
                            .broadcastConversationSelfIdChange(
                                conversationId,
                                orchestrator.getConversationSelfId(conversationId.toLong())
                                    ?.toString(),
                            )

                        // 接收 toast(旧 :158-159;无障碍面,判定在 :app 实现)。
                        // u9:拦截行跳过(垃圾不播报)。
                        val senderRow = orchestrator.getParticipantRow(senderParticipantId)
                        legacy.toastMessageReceived(
                            conversationId,
                            senderRow?.displayName(preferFullName = false),
                            text,
                        )
                    }
                    rowId
                }
            }.toString()
            inserted = true
        } else {
            inserted = false
        }

        // Show a notification ...(旧 :174-178;主/secondary user 都走,顺序照旧)。
        // u9 接收门禁:拦截行不通知——垃圾弹出通知后再拦已无意义(票面 §0 硬约束 1;
        // legacy 无此概念,新增行为,登记见票面 §6.2)。
        if (!isSpam) {
            legacy.notifyReceiveHandled(conversationId)
        }

        // T5(u15):通知落定后异步打标(fire-and-forget;失败 = tags 空,不影响接收)。
        // 拦截行同样打标(垃圾箱子分类展示需要;分类无命中不写)。
        enqueueTagging(messageId, text)

        return ReceiveSmsUseCaseResult(
            subId = subId,
            inserted = inserted,
            conversationId = conversationId,
            messageId = messageId,
            // u9:实际判定(观测;门禁是否生效 = verdict 与 per-sub 开关的交,
            // 排除面锚在 message_analysis.intercepted 位)。
            spamVerdict = gate.analysis.spamVerdict,
        )
    }

    /**
     * T5 异步打标入队(u15):通知落定后 fire-and-forget——分类在 IO 作用域执行,
     * 写 message_analysis.tags(门禁不读;无命中/无分类器/无消息行 = 静默跳过;
     * 任何异常只落 RingLog,永不回抛接收链)。
     */
    private fun enqueueTagging(messageId: String?, text: String) {
        val classifier = tagClassifier ?: return
        val id = messageId?.toLongOrNull() ?: return
        tagScope.launch {
            runCatching {
                val tags = classifier.classify(text)
                val encoded = tags?.let { MessageTagsJson.encode(it) }
                if (encoded != null) {
                    database.analysisDao().updateTags(id, encoded)
                    RingLog.log("TAG", "message=$id tags=$encoded")
                }
            }.onFailure { error ->
                RingLog.log("TAG", "message=$id failed=${error.javaClass.simpleName}")
            }
        }
    }

    /**
     * u9 门禁分析(链头,通知弹出之前):分析照跑(开关只门禁拦截,验证码提取不
     * 受连坐),verdict=SPAM 且 per-sub 开关开 → 拦截位;读数经 RingLog(真机复核
     * 面,票面 §6.4)。提取成法 = 复杂度预算:receive 主体保留 legacy 语句序列的
     * 忠实编排,门禁增量独立。
     */
    private fun analyzeForGate(address: String, text: String, subId: Int): SpamGate {
        val startNanos = System.nanoTime()
        val analysis = runBlocking { analyzer.analyze(address, text, subId) }
        val filterOn = runBlocking { spamFilterEnabled(subId) }
        // u10:发件人白/黑名单裁决(白优先于黑;黑高于 per-sub 开关——用户手动拉黑
        // 是显式意志)。快照读 O(1),零查库。
        val senderVerdict = interceptRules.senderVerdict(address)
        val engineSpam = analysis.spamVerdict == SpamVerdict.SPAM && filterOn
        val isSpam = when (senderVerdict) {
            SenderVerdict.ALLOW -> false
            SenderVerdict.DENY -> true
            SenderVerdict.NEUTRAL -> engineSpam
        }
        val latencyUs = (System.nanoTime() - startNanos) / NANOS_PER_MICROSECOND
        RingLog.log(
            "ANALYZE",
            "verdict=${analysis.spamVerdict} sender=$senderVerdict intercepted=$isSpam " +
                "score=${analysis.spamScore} source=${analysis.spamSource} " +
                "code=${analysis.verificationCode ?: "-"} sub=$subId latencyUs=$latencyUs",
        )
        return SpamGate(
            analysis = analysis,
            isSpam = isSpam,
            latencyUs = latencyUs,
            interceptedColumn = if (isSpam) {
                MessageAnalysisEntity.INTERCEPTED_YES
            } else {
                MessageAnalysisEntity.INTERCEPTED_NO
            },
        )
    }

    /**
     * u9 read/seen 判定(旧 :107-110 的条件化扩展):拦截行 read=0(用户未读,垃圾箱
     * 未读标记面)、seen=1(系统已处置,不参与提醒门);未拦截行照旧
     * (read = READ || focused;seen = read || observable || blocked)。
     */
    private fun resolveReadSeen(
        isSpam: Boolean,
        baseRead: Boolean,
        inObservable: Boolean,
        blocked: Boolean,
    ): Pair<Boolean, Boolean> = if (isSpam) {
        false to true
    } else {
        baseRead to (baseRead || inObservable || blocked)
    }

    /** [analyzeForGate] 的产出(分析结果 + 拦截位 + 观测列)。 */
    private data class SpamGate(
        val analysis: MessageAnalysis,
        val isSpam: Boolean,
        val latencyUs: Long,
        /** message_analysis.intercepted 列值(门禁语义锚)。 */
        val interceptedColumn: Int,
    )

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

        /** u9:分析耗时换算(纳秒 → 微秒)。 */
        const val NANOS_PER_MICROSECOND = 1_000L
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
 * @property spamVerdict     u9 分析判定(观测;开关关闭时消息行为不受影响——门禁生效
 *                           与否 = verdict 与开关的交)。
 */
data class ReceiveSmsUseCaseResult(
    val subId: Int,
    val inserted: Boolean,
    val conversationId: String,
    val messageId: String?,
    val spamVerdict: SpamVerdict? = null,
)
