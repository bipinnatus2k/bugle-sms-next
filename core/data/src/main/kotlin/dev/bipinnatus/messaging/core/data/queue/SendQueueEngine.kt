package dev.bipinnatus.messaging.core.data.queue

import dev.bipinnatus.messaging.core.data.BugleDatabase
import dev.bipinnatus.messaging.core.data.dao.QueueMessageRow
import dev.bipinnatus.messaging.core.domain.EngineClock
import dev.bipinnatus.messaging.core.domain.FgsWindow
import dev.bipinnatus.messaging.core.domain.MessageState
import dev.bipinnatus.messaging.core.domain.QueueEngine
import dev.bipinnatus.messaging.core.domain.QueueEngineConfig
import dev.bipinnatus.messaging.core.domain.QueueEngineLimits
import dev.bipinnatus.messaging.core.domain.QueueNotifier
import dev.bipinnatus.messaging.core.domain.QueueRetryCounter
import dev.bipinnatus.messaging.core.domain.QueueTrigger
import dev.bipinnatus.messaging.core.domain.SendOutcome
import dev.bipinnatus.messaging.core.domain.SmsSendRequest
import dev.bipinnatus.messaging.core.domain.SmsTransport
import dev.bipinnatus.messaging.core.domain.SubscriptionCatalog
import dev.bipinnatus.messaging.core.domain.TelephonySmsGateway
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.CoroutineContext

/**
 * [QueueEngine] 的协程实现(phase-3 Y2,ADR-0002 第 ② 层重写物)。
 *
 * ## 生命周期
 * 全部依赖经构造函数注入(**Y3 以 Hilt 单例装配**——Y2 不接 DI 框架;单例构造即启动:
 * 引擎持有自己的 [SupervisorJob] scope,消费协程按 subId 惰性创建、随 scope 取消而终止。
 * 测试注入 testDispatcher 驱动的 scope 获得确定性)。接线清单见 migration-notes/phase3/y2-report.md。
 *
 * ## 线程模型
 *
 * ```
 * enqueue(messageId)                       (任意线程;只做路由,不阻塞调用方)
 *   └─ scope.launch { subId = dao.findSubIdForMessage(id)
 *                     channelOf(subId).trySend(Unit) }   ── 扳机信号(CONFLATED,幂等合并)
 *
 * per-subId Channel<Unit>(CONFLATED) ──▶ 每订阅恰好一条消费协程(lazy,一次)
 *   └─ for (poke in channel) drain(subId)
 *        drain: while(true) {                      ← DB 即队列:每轮即时读 DB
 *          peek(oldest 4/7, received ASC) ── 无: break
 *          队首非 SMS(协议守卫,MMS 归 legacy)── break
 *          超窗(retry_start 基准)→ FAILED,continue(先于就绪判定:订阅缺位的行同样老化出队)
 *          ready(订阅有效)? ── 否: break(不调度,行留队等订阅回来)
 *          sendingCnt>0? ── 是: break(串行不变式,防御)
 *          dispatch(row)                           ← 挂起直到终态,天然串行
 *        }
 *        刷新通知 + 排空则清零重试计数(旧 setRetry(0))
 *
 * 异 subId = 不同消费协程 ⇒ 并行;同 subId = 单消费者 + 内联 dispatch ⇒ 严格串行。
 * ```
 *
 * ## 单条消息的状态机(W1b §6.1 锚点 + 票面)
 *
 * ```
 * YET_TO_SEND(4) ──dispatch──▶ SENDING(5, retry_start=now)      [telephony 先行:TYPE_SENT]
 * AWAITING_RETRY(7) ──dispatch──▶ RESENDING(6, retry_start 不动) [telephony 先行:TYPE_SENT]
 * 5/6 ──SENT──▶ COMPLETE(1) + 重试计数清零
 * 5/6 ──FAILED_RETRY/TIMEOUT(窗口内且预算内)──▶ AWAITING_RETRY(7, seen 不动) + pokeAfter(退避)
 * 5/6 ──FAILED_PERMANENT / 超窗 / 超预算 / 紧急号码──▶ FAILED(8, seen=0)或 FAILED_EMERGENCY_NUMBER(9, seen=0)
 * ```
 *
 * **黑洞修正的落点**([QueueEngine] KDoc 第 3 条):[drain] 的就绪判定只问
 * [SubscriptionCatalog.activeSubIds];库内 `sim_slot_id = -1`(默认 self 的 bootstrap 态,
 * W1d §4.1 队列黑洞)不再否决发送。订阅无效时行留队不调度(修正旧"对非活跃 self 的全部
 * 候选立即置 FAILED"——黑盒处决改为等订阅回来);超窗裁决**先于**就绪判定,订阅永久消失
 * 的行仍按重发窗口老化到 FAILED——行不无限滞留,队列通知不常亮(V 评审实证后的次序修正)。
 */
class SendQueueEngine(
    private val database: BugleDatabase,
    private val gateway: TelephonySmsGateway,
    private val transport: SmsTransport,
    private val fgsWindow: FgsWindow,
    private val notifier: QueueNotifier,
    private val clock: EngineClock,
    private val subscriptions: SubscriptionCatalog,
    private val retryCounter: QueueRetryCounter,
    private val trigger: QueueTrigger,
    private val config: QueueEngineConfig = QueueEngineConfig(),
    /**
     * 紧急号码判定(旧 ProcessSentMessageAction.java:254-268 的 PhoneNumberUtils.isEmergencyNumber
     * 对应物;任何失败结局遇紧急收件人 → FAILED_EMERGENCY_NUMBER + 立即终态)。
     * 默认恒 false(零 Android 模块无法自带国家数据,W1b §5 同款限制),Y3 接线时注入
     * 平台实现。
     */
    private val isEmergencyNumber: (String) -> Boolean = { false },
    /** 引擎 scope(消费协程的家;生产 = SupervisorJob + IO,测试注入虚拟调度)。 */
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) : QueueEngine {

    private val dao = database.queueDao()

    /** per-subId 扳机信号通道(CONFLATED:drain 期重复 enqueue 合并为一次,幂等)。 */
    private val channels = ConcurrentHashMap<Int, Channel<Unit>>()

    /** 已启动消费协程的 subId 集(防重复启动)。 */
    private val consumers = ConcurrentHashMap.newKeySet<Int>()

    // ---------------------------------------------------------------------------
    // QueueEngine
    // ---------------------------------------------------------------------------

    override fun enqueue(messageId: Long) {
        // 路由在 scope 内做(enqueue 不阻塞调用线程;DB 读走 Room 自己的执行器)。
        // 消息不存在/无 self 行 → 路由结果 null → no-op(见 launch 体内)。
        scope.launch {
            val subId = dao.findSubIdForMessage(messageId) ?: return@launch
            // 双扳机(票面"引擎 enqueue 时调它"):①进程内通道信号(立即排水);
            // ②WorkManager expedited 任务(ADR-0002 决定 2——进程死亡后 WM 活口把引擎
            // 拉回来)。②的回程经 [poke](Y3 把 QueuePokeWorker.onPoke 接到这里);
            // 重复信号被 CONFLATED 通道合并,幂等。
            channelOf(subId).trySend(Unit)
            trigger.pokeNow(subId)
        }
    }

    /**
     * WorkManager 回程扳机(QueuePokeWorker.onPoke 的 Y3 接线点):WM 任务到期时由此
     * 把对应订阅的排水拉起来。与 [enqueue] 共用同一 CONFLATED 通道,幂等。
     * QueueEngine 接口不声明本方法(WM 细节不进 domain),Y3 装配时以方法引用注入
     * `QueuePokeWorker.onPoke = engine::poke`。
     */
    fun poke(subId: Int) {
        scope.launch { channelOf(subId).trySend(Unit) }
    }

    /**
     * 启动统一 drain(Y4,poke 竞态收口的第二半):扫描当前所有有排队行(4/5/6/7)的
     * 订阅并逐个 [poke]。兜底两类"钩子挂上之前丢失的扳机"——
     *  1. 进程重建前遗留在队的 YET_TO_SEND 行(上个进程的 enqueue 扳机随进程消亡);
     *  2. 钩子挂接前到期回程的 WM poke(y3-report §5 残余登记:Y3 的 onPoke 钩子在
     *     bootstrap 线程尾部才挂,首个早到的 WM 扳机会丢)。
     * 异步执行(消费协程在引擎 scope 上排水);与 [healOnStartup] 的先后顺序见
     * QueueEngineAccess.wireQueueInfrastructureAtStartup 的顺序注释。
     */
    fun pokePendingSubIds() {
        scope.launch {
            dao.pendingSubIds().forEach { channelOf(it).trySend(Unit) }
        }
    }

    override fun healOnStartup() {
        // 同步完成(旧 Fixup 亦同步 Action);调用方须在工作线程(类 KDoc)。
        // runBlocking 而非 scope.launch:Y4 接线点(App 启动)需要"自愈完成"先行保证,
        // 且残骸终态必须先于任何 dispatch 生效。
        runBlocking { healNow() }
    }

    override fun observeQueueDepth(): Flow<Int> = dao.observeQueueDepth()

    // ---------------------------------------------------------------------------
    // 消费协程与排水
    // ---------------------------------------------------------------------------

    /** subId → 信号通道(双检创建;消费协程恰启动一次,由 [consumers] 去重)。 */
    private fun channelOf(subId: Int): Channel<Unit> {
        channels[subId]?.let { return it }
        synchronized(this) {
            channels[subId]?.let { return it }
            val channel = Channel<Unit>(Channel.CONFLATED)
            channels[subId] = channel
            launchConsumer(subId, channel)
            return channel
        }
    }

    private fun launchConsumer(subId: Int, channel: Channel<Unit>) {
        if (!consumers.add(subId)) return
        scope.launch {
            try {
                for (poke in channel) {
                    drain(subId)
                }
            } finally {
                consumers.remove(subId)
                channels.remove(subId, channel)
            }
        }
    }

    /**
     * 一轮排水:即时读 DB 选取下一条(类 KDoc 线程模型图),直到队列空或被
     * 就绪/串行条件挡住。**同 subId 恒单协程执行**(单消费者),异 subId 并行。
     */
    private suspend fun drain(subId: Int) {
        val selfId = dao.findSelfParticipantIdBySubId(subId) ?: return

        // 黑洞修正的就绪判定(QueueEngine KDoc 第 3 条):订阅在活动列表 = 可发;
        // sim_slot_id 不参与判定。无效订阅 → 不调度(行留队,不裁决)。
        val ready = subId in subscriptions.activeSubIds()

        while (true) {
            val row = dao.peekOldestPending(selfId) ?: break
            // 协议守卫(Y3;票面"MMS 留 legacy,Phase 4 翻转"):引擎只派发 SMS 行
            // (MessageData.PROTOCOL_SMS=0)。队首是 MMS 行(或协议未知的旧行)时整轮停手——
            // 行留队、不裁决,发送/下载归旧 ProcessPendingMessagesAction → SendMessageAction /
            // DownloadMmsAction 路径。这样保持旧码的 FIFO 串行语义(队首 MMS 挡住身后的 SMS,
            // 与旧 findNextMessageToSend 在首个候选处 break 的行为一致)。
            if (row.protocol != null && row.protocol != LEGACY_PROTOCOL_SMS) break

            // 超窗裁决(窗口基准 = retry_start_timestamp,MessageData.java:564-568;
            // W1d §4.2:0 哨兵 = 上古遗留,即刻超窗)。**先于就绪判定**——订阅缺位的行同样
            // 老化出队,否则订阅永久消失的行会无限滞留且队列通知常亮(V 评审实证)。
            // 过期候选逐个转 FAILED、循环继续(ProcessPendingMessagesAction.java:344-363
            // ——过期消息不卡队)。
            val retryStart = row.retryStartTimestamp ?: 0L
            if (clock.nowMillis() - retryStart >= config.resendWindowMs) {
                dao.markExpiredFailed(row.id)
                continue
            }

            if (!ready) break
            // 串行不变式(W1d §2.1 sendingCnt):单消费者已保证,此处防御
            // heal/外部状态写入等非常规在途。
            if (dao.countSending(selfId) > 0) break

            // 返回 false(AWAITING_RETRY)→ 退出本轮,等退避扳机(旧失败路径经
            // getNextRetry + 闹钟延迟重试,ProcessPendingMessagesAction.java:124-125,
            // 不在选取循环里忙等);true → 循环继续,下一条立即接力。
            if (!dispatch(row, subId)) break
        }

        // 队列排空(或被挡)→ 通知与计数收尾。
        refreshNotification()
        if (ready && dao.peekOldestPending(selfId) == null && dao.countSending(selfId) == 0) {
            retryCounter.reset(subId) // 旧 setRetry(0),ProcessPendingMessagesAction.java:132
        }
    }

    /**
     * 发送一条:状态推进(YET_TO_SEND→SENDING / AWAITING_RETRY→RESENDING,**telephony
     * 先行**,W1b §6.4)→ FGS 窗口 + 硬超时内调传输器 → 终态裁决 + 退避扳机。
     *
     * @return true = 本轮排水可继续接力下一条(SENT/终态 FAILED/telephony 丢失——
     *         终态行已出队);false = 落 AWAITING_RETRY,本轮排水到此为止,等退避扳机。
     *         (与旧行为的登记差异:终态失败后旧码经全局退避闹钟才发下一条;新引擎立即
     *         接力——终态行不重试、不阻塞队列,属行为增强,记 y2-report。)
     */
    private suspend fun dispatch(row: QueueMessageRow, subId: Int): Boolean {
        val now = clock.nowMillis()
        val fromRetry = row.status == MessageState.OUTGOING_AWAITING_RETRY.toLegacyValue()
        val sendingState = if (fromRetry) {
            MessageState.OUTGOING_RESENDING
        } else {
            MessageState.OUTGOING_SENDING
        }
        // 重发窗口基准:重发行保持原 retry_start(窗口从首发起连续计时,MessageData.java:764-767
        // 不动 retry_start 的旧语义);首发行以本次 SENDING 时刻为新基准(票面"SENDING 标
        // retry_start_timestamp";对新鲜插入与旧行为等价——旧码插入时 retry_start=received)。
        val windowBase = if (fromRetry) (row.retryStartTimestamp ?: 0L) else now

        // telephony 先行(W1b §6.4:任何重写不得改变"先 telephony 后本地")。
        // 行地址缺失或更新不生效 = telephony 行已丢(旧 queueAction 的 return false 分支,
        // SendMessageAction.java:131-134 + updateMessageAndStatus 的 markMessageFailed
        // 分支 :363-366)→ 本地兜底终态,不发送。
        val uri = row.smsMessageUri
        val telephonyOk = uri != null &&
            gateway.updateSmsSendingStatus(uri, sendingState, now)
        if (!telephonyOk) {
            dao.markTelephonyLostFailed(row.id, now)
            refreshNotification()
            return true
        }
        if (fromRetry) {
            dao.markResending(row.id, now) // retry_start 不动(窗口连续计时)
        } else {
            dao.markSending(row.id, now) // 首发落窗口基准
        }
        refreshNotification()

        // 重试计数(旧 getNextRetry:读加写,per-subId;ProcessPendingMessagesAction.java:185-191)。
        retryCounter.increment(subId) // 旧 getNextRetry:计数即副作用;settleFailure 处另行读取

        val request = SmsSendRequest(
            messageId = row.id,
            smsMessageUri = uri,
            recipient = dao.findRecipientsForConversation(row.conversationId)
                .firstOrNull { it != null } ?: "",
            text = dao.findMessageText(row.id) ?: "",
            subId = subId,
            serviceCenter = dao.findSmsServiceCenter(row.conversationId),
        )

        val outcome = try {
            // FGS 窗口内 + 硬超时内完成一次发送尝试(ADR-0002 决定 3)。
            fgsWindow.inSendWindow(subId) {
                withTimeout(config.sendTimeoutMs) {
                    transport.send(request)
                }
            }
        } catch (e: TimeoutCancellationException) {
            // 硬超时 → 按旧语义走自动重试裁决(ADR-0002 决定 3;TIMEOUT ∈ 可重试结局)。
            // 外部取消(普通 CancellationException)不经此路,自然向上传播。
            SendOutcome.TIMEOUT
        }

        return when (outcome) {
            SendOutcome.SENT -> {
                settleSent(row, subId, clock.nowMillis())
                true
            }
            else -> settleFailure(row, subId, outcome, windowBase)
        }
    }

    /** 成功终态:COMPLETE(旧 markMessageSent,MessageData.java:770-773;seen 不动)+ 计数清零(旧 setRetry(0),java:86)。 */
    private suspend fun settleSent(row: QueueMessageRow, subId: Int, now: Long) {
        gateway.updateSmsSendingStatus(row.smsMessageUri!!, MessageState.OUTGOING_COMPLETE, now)
        dao.markComplete(row.id, now)
        retryCounter.reset(subId)
    }

    /**
     * 失败裁决(W1b §3.7/§6.1 锚点):
     *  - 可自动重试结局(FAILED_RETRY/TIMEOUT)且窗口未过(基准 [windowBase],即行上
     *    生效的 retry_start)且预算未超 → AWAITING_RETRY(seen 不动)+ 退避扳机,返回 false;
     *  - 其余(FAILED_PERMANENT/超窗/超预算)→ 终态 FAILED,返回 true;
     *  - 紧急号码收件人:任何非成功结局立即终态 FAILED_EMERGENCY_NUMBER
     *    (ProcessSentMessageAction.java:254-268——连 AUTO_RETRY 也被覆盖,failed=true)。
     */
    private suspend fun settleFailure(
        row: QueueMessageRow,
        subId: Int,
        outcome: SendOutcome,
        windowBase: Long,
    ): Boolean {
        val now = clock.nowMillis()
        val inWindow = now - windowBase < config.resendWindowMs
        val attempt = retryCounter.get(subId)
        val autoRetryable = outcome == SendOutcome.FAILED_RETRY || outcome == SendOutcome.TIMEOUT

        val recipients = dao.findRecipientsForConversation(row.conversationId)
        val emergency = recipients.any { it != null && isEmergencyNumber(it) }

        if (autoRetryable && inWindow && attempt <= config.maxSendRetries && !emergency) {
            // telephony 先行:AWAITING_RETRY → TYPE_SENT(SendMessageAction.java:339-342 映射)。
            gateway.updateSmsSendingStatus(row.smsMessageUri!!, MessageState.OUTGOING_AWAITING_RETRY, now)
            dao.markAwaitingRetry(row.id, now)
            // 分钟级重试 = WM 一次性延迟任务(ADR-0002 决定 2;旧 AlarmManager 路径退役)。
            trigger.pokeAfter(QueueEngineLimits.backoffDelayMs(attempt), subId)
            return false
        }
        val state = if (emergency) {
            MessageState.OUTGOING_FAILED_EMERGENCY_NUMBER
        } else {
            MessageState.OUTGOING_FAILED
        }
        gateway.updateSmsSendingStatus(row.smsMessageUri!!, state, now) // → TYPE_FAILED
        dao.markFailed(row.id, state.toLegacyValue(), now)
        return true
    }

    /** 深度 → 常驻通知(ADR-0002 决定 4:非空显示、空即撤;不可作开关,QueueNotifier KDoc)。 */
    private suspend fun refreshNotification() {
        val depth = dao.observeQueueDepth().first()
        if (depth > 0) notifier.showQueueActive(depth) else notifier.clear()
    }

    private companion object {
        /** 旧 MessageData.PROTOCOL_SMS(MessageData.java:116;message_protocol 列值,域外契约不收编)。 */
        const val LEGACY_PROTOCOL_SMS: Int = 0
    }

    // ---------------------------------------------------------------------------
    // 启动自愈
    // ---------------------------------------------------------------------------

    /**
     * 自愈([QueueEngine.healOnStartup] 语义):在途残骸(5,6)按 per-subId 预算裁决——
     * 预算内 → AWAITING_RETRY(缺陷修正 b:旧 Fixup 直接 FAILED,
     * FixupMessageStatusOnStartupAction.java:73-81)、超预算 → FAILED(seen=0);随后对每个
     * 受影响 subId 立即扳机(残骸的超时已过,无需退避)。下载残骸(103,105) → 106 由
     * [config.healDownloading] 门控(Phase 4 冻结,默认 false)。
     *
     * 预算账本:残骸行本身不计次,但**每修复一次计一次**(无进展的重启不能无限重试);
     * 计数 >= 预算即终态。计数经 [QueueRetryCounter](键对齐 X3 SubscriptionDataStore)。
     * 进程刚启动 ⇒ 无在途工作,残骸行无需再按 sendTimeout 过滤(旧码前置条件同款:
     * "never run this when a message might actually be sending",
     * FixupMessageStatusOnStartupAction.java:33-34 类注释)。
     */
    private suspend fun healNow() {
        val touched = LinkedHashSet<Int>()
        for (row in dao.staleSendingRows()) {
            val subId = row.subId
            if (subId == null) {
                // 无 self 行的残骸(极端:参与者被清)——无预算可查,直接终态 FAILED,
                // 不给自动重试(旧 Fixup 对全行置 FAILED 的保守面对应)。
                dao.healToFailed(row.id, MessageState.OUTGOING_FAILED.toLegacyValue())
                continue
            }
            val used = retryCounter.get(subId)
            if (used >= config.maxSendRetries) {
                dao.healToFailed(row.id, MessageState.OUTGOING_FAILED.toLegacyValue())
            } else {
                retryCounter.increment(subId)
                dao.healToAwaitingRetry(row.id)
                touched.add(subId)
            }
        }

        if (config.healDownloading) {
            // Phase 4 冻结位的原样语义(旧 Fixup java:63-71):DOWNLOADING 两态 → 106。
            for (row in dao.staleDownloadingRows()) {
                dao.healToDownloadFailed(row.id)
            }
        }

        refreshNotification()
        // 残骸的超时已过 → 立即拉起受影响订阅的队列(不等退避)。
        touched.forEach { trigger.pokeNow(it) }
    }
}
