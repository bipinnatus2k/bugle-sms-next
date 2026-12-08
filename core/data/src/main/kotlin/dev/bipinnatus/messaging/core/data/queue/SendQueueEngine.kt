package dev.bipinnatus.messaging.core.data.queue

import android.provider.Telephony.Mms
import dev.bipinnatus.messaging.core.data.BugleDatabase
import dev.bipinnatus.messaging.core.data.dao.QueueDownloadRow
import dev.bipinnatus.messaging.core.data.dao.QueueMessageRow
import dev.bipinnatus.messaging.core.data.debug.RingLog
import dev.bipinnatus.messaging.core.data.mms.MmsDownloadFailureParams
import dev.bipinnatus.messaging.core.data.mms.MmsDownloadResult
import dev.bipinnatus.messaging.core.data.mms.MmsEngineChannels
import dev.bipinnatus.messaging.core.data.mms.MmsSendResult
import dev.bipinnatus.messaging.core.data.rcs.RcsDeliveryOutcome
import dev.bipinnatus.messaging.core.data.rcs.RcsOutboundDelivery
import dev.bipinnatus.messaging.core.domain.EngineClock
import dev.bipinnatus.messaging.core.domain.FgsWindow
import dev.bipinnatus.messaging.core.domain.MessageState
import dev.bipinnatus.messaging.core.domain.MmsErrorKind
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
    /** 终态失败通知(Phase 6;legacy 锚点 ProcessSentMessageAction.java:319)。默认 no-op 保引擎旧测试零改。 */
    private val sendFailureNotifier: SendFailureNotifier = SendFailureNotifier { _, _, _ -> },
    private val clock: EngineClock,
    private val subscriptions: SubscriptionCatalog,
    private val retryCounter: QueueRetryCounter,
    /**
     * MMS 车道(发送+下载)的重试账本(V 评审修复:与 SMS 车道**分账**——共享账本时
     * 任一车道成功 reset 会清掉对方退避档位,跨车道互踩)。独立 DataStore 键
     * "buglesub_mms_retry"(生产装配 [MmsRetryCounter];键名已登记 X3 键清单)。
     * null = 与 [retryCounter] 共享账本,即被修复的缺陷形态——仅既有测试的缺省构造
     * (不区分车道)保留此兼容缺省,生产行为恒分账。
     */
    private val mmsRetryCounter: QueueRetryCounter? = null,
    private val trigger: QueueTrigger,
    private val config: QueueEngineConfig = QueueEngineConfig(),
    /**
     * 紧急号码判定(旧 ProcessSentMessageAction.java:254-268 的 PhoneNumberUtils.isEmergencyNumber
     * 对应物;任何失败结局遇紧急收件人 → FAILED_EMERGENCY_NUMBER + 立即终态)。
     * 默认恒 false(零 Android 模块无法自带国家数据,W1b §5 同款限制),Y3 接线时注入
     * 平台实现。
     */
    private val isEmergencyNumber: (String) -> Boolean = { false },
    /**
     * S11/T11.1:自愈期死台账清扫的注入缝(manifest 回执台账的滞留清理;生产 = 
     * SendReceiptProcessor.sweepDead,测试缺省 no-op)。
     */
    private val sweepDeadReceipts: suspend () -> Unit = {},
    /**
     * 默认短信应用门(S11/T11.3):非默认时启动自愈把全部在途行(4/5/6/7)一次性置
     * FAILED——非默认态无排水路径(扳机门在调用方),滞留只会永远假"在途"。缺省恒
     * true(既有测试零改)。
     */
    private val defaultSmsAppGate: dev.bipinnatus.messaging.core.domain.DefaultSmsAppGate =
        dev.bipinnatus.messaging.core.domain.DefaultSmsAppGate { true },
    /**
     * 每卡送达报告偏好的窄源(S6/C6):构造 [SmsSendRequest] 时喂入
     * `deliveryReportRequired`(旧发送链在 MmsUtils.sendSmsMessage →
     * isDeliveryReportRequired(subId) 读 BugleSubscriptionPrefs 的引擎对应物;票面
     * "现恒 false,引擎不读偏好" 的接线点)。默认恒 false = 旧
     * `delivery_reports_pref_default`(既有引擎测试零改);生产装配(DataModule)从
     * SettingsRepository 的 per-sub 读取喂入。
     */
    private val deliveryReportsSource: (subId: Int) -> Boolean = { false },
    /**
     * MMS 通道(Z2,phase-4 发送/下载翻转;null = 无 MMS 车道,协议守卫保持 Y3 的
     * "MMS 留队" 冻结行为)。生产装配恒非空(DataModule);既有测试的缺省构造不传,
     * 行为不变。
     */
    private val mms: MmsEngineChannels? = null,
    /**
     * u12/04:RCS 发送车道(null = 无 RCS 车道,协议 3 的行留队不裁决——既有测试缺省)。
     * 生产装配恒非空(DataModule);投递/回落语义见 [RcsOutboundDelivery]。
     */
    private val rcsDelivery: RcsOutboundDelivery? = null,
    /** 引擎 scope(消费协程的家;生产 = SupervisorJob + IO,测试注入虚拟调度)。 */
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) : QueueEngine {

    private val dao = database.queueDao()

    /** MMS 车道(发送/下载)生效的重试账本(未注入独立账本时兼容回退共享,见构造参数 KDoc)。 */
    private val mmsLedger: QueueRetryCounter get() = mmsRetryCounter ?: retryCounter

    /** per-subId 扳机信号通道(CONFLATED:drain 期重复 enqueue 合并为一次,幂等)。 */
    private val channels = ConcurrentHashMap<Int, Channel<Unit>>()

    /** 已启动消费协程的 subId 集(防重复启动)。 */
    private val consumers = ConcurrentHashMap.newKeySet<Int>()

    /** MMS 下载车道(Z2):独立于发送车道的 per-subId 通道与消费协程(旧"下载与发送
     * 并行"语义,ProcessPendingMessagesAction.java:249-251)。 */
    private val downloadChannels = ConcurrentHashMap<Int, Channel<Unit>>()
    private val downloadConsumers = ConcurrentHashMap.newKeySet<Int>()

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
     * MMS 下载车道扳机(Z2,[QueueEngine.enqueueDownload]):按行 subId 路由到独立的
     * 下载消费协程。与 [enqueue] 同型的双扳机——进程内通道 + WM 任务;回程扳机带网络
     * 约束([QueueTrigger.pokeMmsNow],QueuePokeWorker.onMmsPoke 接到 [pokeDownload])。
     */
    override fun enqueueDownload(messageId: Long) {
        scope.launch {
            val subId = dao.findSubIdForMessage(messageId) ?: return@launch
            downloadChannelOf(subId).trySend(Unit)
            trigger.pokeMmsNow(subId)
        }
    }

    /**
     * WorkManager 回程扳机([QueueEngine.poke];QueuePokeWorker.onPoke 的 Y3 接线点,
     * QueueEngineAccess.hookPokeWorker 以方法引用挂接):WM 任务到期时由此把对应订阅的
     * 排水拉起来。与 [enqueue] 共用同一 CONFLATED 通道,幂等。
     */
    override fun poke(subId: Int) {
        scope.launch { channelOf(subId).trySend(Unit) }
    }

    /**
     * [QueueEngine.pokeRecoverable](S11/T11.2):飞行模式关闭/蜂窝网络恢复的唤醒面——库内存在可续发
     * 行(4/7, [QueueDao.recoverableSubIds] 的独立投影)才逐订阅 poke;无可续发行 no-op
     * (空转成本 = 一次 DAO 查询)。FAILED(8) 不复活(legacy 终态语义,失败靠诚实
     * 徽标 + 手动重发)。该项不扫 5/6(在途残骸归 heal)与 102-105(下载车道)。
     */
    override fun pokeRecoverable() {
        scope.launch {
            val subs = dao.recoverableSubIds()
            if (subs.isEmpty()) return@launch
            RingLog.log("TRIGGER", "radio recovery poke subs=$subs")
            subs.forEach { poke(it) }
        }
    }

    /** MMS 下载车道的 WM 回程扳机(Z2;[QueueEngine.pokeDownload];`QueuePokeWorker.onMmsPoke = engine::pokeDownload`)。 */
    override fun pokeDownload(subId: Int) {
        scope.launch { downloadChannelOf(subId).trySend(Unit) }
    }

    /**
     * 启动统一 drain(Y4,poke 竞态收口的第二半):扫描当前所有有排队行(4/5/6/7 发送
     * 四态 + 102-105 下载待重试/在途,V 评审修复后两对状态同入"队列活跃"集)的订阅并
     * 逐个 [poke];Z2 追加下载车道的统一 drain([pokePendingDownloadSubIds],扫描面
     * 102-105)。兜底两类"钩子挂上之前丢失的扳机"——
     *  1. 进程重建前遗留在队的 YET_TO_SEND 行(上个进程的 enqueue 扳机随进程消亡);
     *  2. 钩子挂接前到期回程的 WM poke(y3-report §5 残余登记:Y3 的 onPoke 钩子在
     *     bootstrap 线程尾部才挂,首个早到的 WM 扳机会丢)。
     * 异步执行(消费协程在引擎 scope 上排水);与 [healOnStartup] 的先后顺序见
     * QueueEngineAccess.wireQueueInfrastructureAtStartup 的顺序注释。
     */
    private fun pokePendingSubIds() {
        scope.launch {
            dao.pendingSubIds().forEach { channelOf(it).trySend(Unit) }
        }
    }

    /** 下载车道的启动统一 drain(Z2;有 102/103/104/105 行的订阅各补一发进程内扳机)。 */
    private fun pokePendingDownloadSubIds() {
        scope.launch {
            dao.pendingDownloadSubIds().forEach { downloadChannelOf(it).trySend(Unit) }
        }
    }

    /**
     * [QueueEngine.pokePending]:发送/下载两车道统一 drain 的合体(bootstrap 唯一调用点
     * wireQueueInfrastructureAtStartup;两车道扫描面不同,见各自实现)。
     */
    override fun pokePending() {
        pokePendingSubIds()
        pokePendingDownloadSubIds()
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

    /** subId → 下载车道通道(双检创建;单消费协程 = 旧 downloadingCnt==0 的串行对应物)。 */
    private fun downloadChannelOf(subId: Int): Channel<Unit> {
        downloadChannels[subId]?.let { return it }
        synchronized(this) {
            downloadChannels[subId]?.let { return it }
            val channel = Channel<Unit>(Channel.CONFLATED)
            downloadChannels[subId] = channel
            launchDownloadConsumer(subId, channel)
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

    private fun launchDownloadConsumer(subId: Int, channel: Channel<Unit>) {
        if (!downloadConsumers.add(subId)) return
        scope.launch {
            try {
                for (poke in channel) {
                    drainDownloads(subId)
                }
            } finally {
                downloadConsumers.remove(subId)
                downloadChannels.remove(subId, channel)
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

        var dispatchedSms = false
        while (true) {
            val row = dao.peekOldestPending(selfId) ?: break
            // u12/04:RCS 行独立车道(投递成功即 COMPLETE;被拒/不可用 → 唯一一次回落
            // 为 SMS 行,下一轮迭代由既有 SMS 车道接力)。
            if (row.protocol != null && row.protocol == LEGACY_PROTOCOL_RCS) {
                val delivery = rcsDelivery ?: break
                if (!dispatchRcs(row, delivery)) break
                continue
            }
            // 协议守卫(Y3 引入;**Z2 解封**):队首是 MMS 行(PROTOCOL_MMS=1 /
            // MMS_PUSH_NOTIFICATION=2)且 MMS 通道在位时,由引擎的 MMS 发送车道派发
            // (票面"协议守卫解封 SMS-only 为 SMS|MMS");通道缺位(既有测试的缺省
            // 构造)保持 Y3 冻结行为——行留队、不裁决,归 legacy。
            if (row.protocol != null && row.protocol != LEGACY_PROTOCOL_SMS) {
                val mmsChannels = mms
                if (mmsChannels == null) break
                if (!dispatchMms(row, subId, mmsChannels)) break
                continue
            }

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
            dispatchedSms = true
        }

        // 队列排空(或被挡)→ 通知与计数收尾。
        refreshNotification()
        val smsLaneDrained = dao.countPendingSms(selfId) == 0 && dao.countSending(selfId) == 0
        if (ready && dispatchedSms && smsLaneDrained) {
            // 旧 setRetry(0)(ProcessPendingMessagesAction.java:132)的**分账**对应物:
            // 只有本轮确实派发过 SMS、且 SMS 待发/在途为空才清零。MMS-only 排水
            // (protocol 1/2)不得清 SMS 退避档位(QM-10:settleMmsSent 只清 MMS 账本)。
            retryCounter.reset(subId)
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
        RingLog.log(
            "SEND",
            "dispatch msg=${row.id} sub=$subId from=${row.status} uri=${row.smsMessageUri}",
        )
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
            RingLog.log("SEND", "telephony-lost msg=${row.id} → FAILED(local)")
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
            // S6/C6:每卡送达报告偏好接线(偏好 on → PlatformSmsTransport 挂 DELIVERED
            // PendingIntent,回执经 DeliveryReportProcessor 收口)。
            deliveryReportRequired = deliveryReportsSource(subId),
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

    /**
     * RCS 发送一条(u12/04):SENDING → Provider 投递。
     *  - 接受 → COMPLETE(送达/已读回执随后经 `RcsStatusProcessor` 推进);
     *  - 被拒/不可用 → **唯一一次**回落:行改回 SMS 协议 + telephony 行就位,本轮
     *    drain 的下一次迭代由既有 SMS 车道发送;回落本身失败 → 终态 FAILED。
     */
    private suspend fun dispatchRcs(
        row: QueueMessageRow,
        delivery: RcsOutboundDelivery,
    ): Boolean {
        dao.markSending(row.id, clock.nowMillis())
        refreshNotification()
        return when (delivery.deliver(row.id)) {
            RcsDeliveryOutcome.SENT -> {
                dao.markComplete(row.id, clock.nowMillis())
                refreshNotification()
                true
            }

            RcsDeliveryOutcome.FALLBACK -> {
                if (!delivery.fallbackToSms(row.id)) {
                    dao.markFailed(
                        row.id,
                        MessageState.OUTGOING_FAILED.toLegacyValue(),
                        clock.nowMillis(),
                    )
                }
                refreshNotification()
                true
            }
        }
    }

    /**
     * SMS 结算器(S11/T11.1 抽出):成功/失败落库裁决的实现体迁往 [SendSettler]——
     * 与 manifest 回执路径(SendReceiptReceiver)共用同一实现与状态守卫,单一写入面;
     * 本类只保留薄委托(裁决时点由引擎的时钟/窗口基准供给)。
     */
    private val smsSettler = SendSettler(
        database = database,
        gateway = gateway,
        retryCounter = retryCounter,
        trigger = trigger,
        sendFailureNotifier = sendFailureNotifier,
        resendWindowMs = config.resendWindowMs,
        maxSendRetries = config.maxSendRetries,
        isEmergencyNumber = isEmergencyNumber,
    )

    private suspend fun settleSent(row: QueueMessageRow, subId: Int, now: Long) {
        smsSettler.settleSent(row, subId, now)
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
    ): Boolean = smsSettler.settleFailure(
        row = row,
        subId = subId,
        outcome = outcome,
        windowBase = windowBase,
        now = clock.nowMillis(),
    )

    // ---------------------------------------------------------------------------
    // MMS 发送车道(Z2,phase-4 发送翻转;协议守卫解封的派发面)
    // ---------------------------------------------------------------------------

    /**
     * 发送一条 MMS:状态推进(4→5 / 7→6,telephony 先行——旧 updateMessageAndStatus 的
     * MMS 分支对无 telephony 行的首发跳过回写并视为成功,SendMessageAction.java:395-403)
     * → FGS 窗口 + 硬超时内调 [MmsEngineChannels.sendMms](组装/persist/SendConf/结局)
     * → 终态裁决 + 退避扳机(与 SMS 车道同型的状态机;差异仅在 telephony 回写面为
     * mms 表 MESSAGE_BOX)。
     *
     * @return true = 本轮排水可继续接力;false = 落 AWAITING_RETRY,等退避扳机。
     */
    private suspend fun dispatchMms(
        row: QueueMessageRow,
        subId: Int,
        channels: MmsEngineChannels,
    ): Boolean {
        val now = clock.nowMillis()
        val fromRetry = row.status == MessageState.OUTGOING_AWAITING_RETRY.toLegacyValue()
        val sendingState = if (fromRetry) {
            MessageState.OUTGOING_RESENDING
        } else {
            MessageState.OUTGOING_SENDING
        }
        val windowBase = if (fromRetry) (row.retryStartTimestamp ?: 0L) else now

        // telephony 先行:uri 缺失(首发,镜像行由发送通道落库)→ 跳过回写视为成功
        // (旧 :395-403 的 MMS 分支同语义);uri 在 → MESSAGE_BOX 回写。
        val uri = row.smsMessageUri
        val telephonyOk = channels.updateSendingStatus(uri, mmsBoxOf(sendingState), now)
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

        // MMS 车道账本(V 评审分账:与 SMS 车道的 retryCounter 互不干扰)。
        mmsLedger.increment(subId)

        val result = try {
            fgsWindow.inSendWindow(subId) {
                withTimeout(config.sendTimeoutMs) {
                    channels.sendMms(row, subId)
                }
            }
        } catch (e: TimeoutCancellationException) {
            MmsSendResult(SendOutcome.TIMEOUT, null)
        }

        // 发送通道可能落库产出新的 telephony 行地址(旧 updateMessageUri 回写);终态
        // 回写以新地址为准。
        val effectiveUri = result.telephonyUri ?: uri
        return when (result.outcome) {
            SendOutcome.SENT -> {
                settleMmsSent(channels, row, effectiveUri, subId, clock.nowMillis())
                true
            }

            else -> settleMmsFailure(channels, row, effectiveUri, subId, result, windowBase)
        }
    }

    /** MMS 成功终态:box=SENT + COMPLETE(旧 markMessageSent/updateMessageAndStatus 映射)+ MMS 账本清零。 */
    private suspend fun settleMmsSent(
        channels: MmsEngineChannels,
        row: QueueMessageRow,
        uri: String?,
        subId: Int,
        now: Long,
    ) {
        channels.updateSendingStatus(uri, Mms.MESSAGE_BOX_SENT, now)
        dao.markComplete(row.id, now)
        mmsLedger.reset(subId)
    }

    /**
     * MMS 失败裁决(锚 = ProcessSentMessageAction.processResult :237-289 的 MMS 语义,
     * 状态机与 SMS 车道 [settleFailure] 同型):
     *  - FAILED_RETRY/TIMEOUT ∧ 窗口内 ∧ 预算内 ∧ 非紧急 → AWAITING_RETRY(box=SENT,
     *    旧 :365-368;raw_status 落 response/http status,旧 :244-246)+ 退避扳机;
     *  - 其余 → box=FAILED + FAILED(seen=0,旧 :375-378 + clearSeen)/ 紧急 →
     *    FAILED_EMERGENCY_NUMBER(旧 :254-268)。
     */
    private suspend fun settleMmsFailure(
        channels: MmsEngineChannels,
        row: QueueMessageRow,
        uri: String?,
        subId: Int,
        result: MmsSendResult,
        windowBase: Long,
    ): Boolean {
        val now = clock.nowMillis()
        val inWindow = now - windowBase < config.resendWindowMs
        val attempt = mmsLedger.get(subId)
        val outcome = result.outcome
        val autoRetryable = outcome == SendOutcome.FAILED_RETRY || outcome == SendOutcome.TIMEOUT

        val recipients = dao.findRecipientsForConversation(row.conversationId)
        val emergency = recipients.any { it != null && isEmergencyNumber(it) }

        if (autoRetryable && inWindow && attempt <= config.maxSendRetries && !emergency) {
            channels.updateSendingStatus(uri, Mms.MESSAGE_BOX_SENT, now)
            dao.markMmsAwaitingRetry(row.id, now, result.rawStatus)
            trigger.pokeAfter(QueueEngineLimits.backoffDelayMs(attempt), subId)
            return false
        }
        val state = if (emergency) {
            MessageState.OUTGOING_FAILED_EMERGENCY_NUMBER
        } else {
            MessageState.OUTGOING_FAILED
        }
        channels.updateSendingStatus(uri, Mms.MESSAGE_BOX_FAILED, now)
        dao.markMmsFailed(row.id, state.toLegacyValue(), now, result.rawStatus)
        sendFailureNotifier.onSendFailed(row.id, row.conversationId?.toString(), subId)
        return true
    }

    /**
     * bugle 状态 → telephony mms MESSAGE_BOX(旧 SendMessageAction.updateMessageAndStatus
     * :359-384 的映射;null = MESSAGE_BOX_ALL 档(不回写,旧 :396 的跳过守卫))。
     */
    private fun mmsBoxOf(state: MessageState): Int? = when (state) {
        MessageState.OUTGOING_COMPLETE,
        MessageState.OUTGOING_DELIVERED,
        MessageState.OUTGOING_YET_TO_SEND,
        MessageState.OUTGOING_AWAITING_RETRY,
        MessageState.OUTGOING_SENDING,
        MessageState.OUTGOING_RESENDING,
        -> Mms.MESSAGE_BOX_SENT

        MessageState.OUTGOING_FAILED,
        MessageState.OUTGOING_FAILED_EMERGENCY_NUMBER,
        -> Mms.MESSAGE_BOX_FAILED

        else -> null
    }

    // ---------------------------------------------------------------------------
    // MMS 下载车道(Z2,phase-4 下载翻转;独立于发送车道的 per-subId 串行消费)
    // ---------------------------------------------------------------------------

    /**
     * 下载车道的一轮排水:取最老的待下载行(102/104)逐条派发,直到无候选或落回退态。
     * **无发送车道的就绪门**(旧 findNextMessageToDownload 不做订阅活跃判定,下载由
     * 网络约束扳机把守);串行不变式由单消费协程保证(旧 downloadingCnt==0 门)。
     */
    private suspend fun drainDownloads(subId: Int) {
        val selfId = dao.findSelfParticipantIdBySubId(subId) ?: return
        while (true) {
            val row = dao.peekOldestPendingDownload(selfId) ?: break
            if (!dispatchDownload(row, subId)) break
        }
        refreshNotification()
    }

    /**
     * 下载一条:窗口裁决(超窗 → 106 + auto 补 DEFERRED NotifyResp,锚 =
     * DownloadMmsAction.queueAction :160-176)→ 分派态推进(102/104 → 103/105,
     * telephony clearMmsStatus + 本地状态,旧 updateMessageStatus :308-324)→
     * FGS 窗口 + 硬超时内调 [MmsEngineChannels.downloadMms] → 结局裁决:
     *  - 成功(legacy finalize 已落 100)→ 接力;
     *  - AUTO_RETRY/TIMEOUT ∧ 窗口内 → 回 statusIfFailed(102/104)+ 网络约束退避扳机;
     *  - MANUAL_RETRY/NO_RETRY/超窗 → 终态(106/107)+ auto 补 DEFERRED(旧
     *    processBackgroundResponse :344-352 与 queueAction :168-175)。
     *
     * @return true = 本轮排水可继续接力;false = 落回退态(等退避扳机)或通道缺位
     *         (不裁决,行留队)。
     */
    private suspend fun dispatchDownload(row: QueueDownloadRow, subId: Int): Boolean {
        // 通道缺位(缺省构造)→ 不裁决,行留队。必须返回 false 终止本轮排水:
        // 返回 true 会让 drainDownloads 重新 peek 同一条 102/104 行,形成无限自旋。
        val channels = mms ?: return false
        val now = clock.nowMillis()
        val windowBase = row.retryStartTimestamp ?: 0L

        // 超窗裁决(旧 queueAction :141-176;窗口基准 = retry_start_timestamp)。
        if (now - windowBase >= config.downloadWindowMs) {
            dao.markDownloadExpiredFailed(row.id) // → 106
            if (row.autoDownload) {
                channels.sendDeferredNotifyResp(subId, row.transactionId, row.contentLocation)
            }
            channels.onDownloadSettledFailure(
                MmsDownloadFailureParams(
                    messageId = row.id.toString(),
                    conversationId = row.conversationId?.toString(),
                    bugleStatus = DOWNLOAD_FAILED,
                    rawStatus = 0,
                    autoDownload = row.autoDownload,
                    subId = subId,
                ),
            )
            return true
        }

        // MMS 车道账本(V 评审分账:下载与 SMS 发送互不干扰)。
        mmsLedger.increment(subId)

        // 分派态推进(旧 updateMessageStatus :308-324:telephony 先行清 STATUS 列,
        // 再落本地 DOWNLOADING 两态)。
        channels.clearNotificationStatus(row.notificationUri)
        if (row.autoDownload) {
            dao.markAutoDownloading(row.id)
        } else {
            dao.markManualDownloading(row.id)
        }
        refreshNotification()

        val result = try {
            fgsWindow.inSendWindow(subId) {
                withTimeout(config.sendTimeoutMs) {
                    channels.downloadMms(row, subId)
                }
            }
        } catch (e: TimeoutCancellationException) {
            MmsDownloadResult(MmsErrorKind.AUTO_RETRY) // 超时 ∈ 可自动重试结局(ADR-0002 决定 3)
        }
        return settleDownload(row, subId, result, windowBase)
    }

    /**
     * 下载结局裁决(锚 = ProcessDownloadedMmsAction.processResult else 分支 :512-534 +
     * processBackgroundResponse :344-385):
     *  - 成功 → legacy finalize 已把行推到 100,接力(true);
     *  - AUTO_RETRY/TIMEOUT ∧ 窗口内 → 回 statusIfFailed(104/102;旧 getFailureStatus)+
     *    NETWORK_CONNECTED 退避扳机,返回 false;
     *  - MANUAL_RETRY → 106 + auto 补 DEFERRED(旧 :344-352)→ 终态;
     *  - NO_RETRY → 107(旧 :520-522)→ 终态;
     *  - 超窗/超此前的窗口耗尽 → 106(下一轮 dispatchDownload 的超窗裁决接管,等价旧码
     *    "退避到期后 queueAction 再查窗"的两段式)。
     */
    private suspend fun settleDownload(
        row: QueueDownloadRow,
        subId: Int,
        result: MmsDownloadResult,
        windowBase: Long,
    ): Boolean {
        val channels = mms ?: return true
        val now = clock.nowMillis()
        if (result.errorKind == MmsErrorKind.NONE) {
            mmsLedger.reset(subId) // 旧 setRetry(0) 语义(V 评审分账:落 MMS 车道账本)
            return true
        }
        val inWindow = now - windowBase < config.downloadWindowMs
        val autoRetryable =
            result.errorKind == MmsErrorKind.AUTO_RETRY // TIMEOUT 已并入 AUTO_RETRY

        if (autoRetryable && inWindow) {
            // 回退到下载候选态(旧 statusIfFailed = getFailureStatus(downloadingStatus))。
            val retryStatus = if (row.autoDownload) RETRYING_AUTO_DOWNLOAD else RETRYING_MANUAL_DOWNLOAD
            dao.markDownloadRetryAwaiting(row.id, retryStatus, result.rawStatus)
            // 每次失败结算的 toast/会话刷新交接(旧 processBackgroundResponse 在每次下载
            // 完成时都跑,:354-375;错误通知面收窄为终态 —— :app 适配器仅对 106 触发
            // UPDATE_ERRORS,z2-report 登记差异)。
            channels.onDownloadSettledFailure(
                MmsDownloadFailureParams(
                    messageId = row.id.toString(),
                    conversationId = row.conversationId?.toString(),
                    bugleStatus = retryStatus,
                    rawStatus = result.rawStatus,
                    autoDownload = row.autoDownload,
                    subId = subId,
                ),
            )
            trigger.pokeMmsAfter(QueueEngineLimits.backoffDelayMs(mmsLedger.get(subId)), subId)
            return false
        }

        // 终态:MANUAL_RETRY → 106;NO_RETRY → 107;其余(超窗的 AUTO_RETRY)→ 106。
        val terminal = if (result.errorKind == MmsErrorKind.NO_RETRY) {
            EXPIRED_OR_NOT_AVAILABLE
        } else {
            DOWNLOAD_FAILED
        }
        dao.markDownloadTerminal(row.id, terminal, result.rawStatus)
        if (row.autoDownload && terminal == DOWNLOAD_FAILED) {
            channels.sendDeferredNotifyResp(subId, row.transactionId, row.contentLocation)
        }
        channels.onDownloadSettledFailure(
            MmsDownloadFailureParams(
                messageId = row.id.toString(),
                conversationId = row.conversationId?.toString(),
                bugleStatus = terminal,
                rawStatus = result.rawStatus,
                autoDownload = row.autoDownload,
                subId = subId,
            ),
        )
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

        /** u12:RCS 行的协议列值(Protocol.RCS;旧库无此值,取下一个自由码)。 */
        const val LEGACY_PROTOCOL_RCS: Int = 3

        /** 旧 MessageData 的下载状态列值(MessageData.java:138-143,域外契约不收编)。 */
        const val RETRYING_MANUAL_DOWNLOAD: Int = 102
        const val RETRYING_AUTO_DOWNLOAD: Int = 104
        const val DOWNLOAD_FAILED: Int = 106
        const val EXPIRED_OR_NOT_AVAILABLE: Int = 107
    }

    // ---------------------------------------------------------------------------
    // 启动自愈
    // ---------------------------------------------------------------------------

    /**
     * 自愈([QueueEngine.healOnStartup] 语义):在途残骸(5,6)按 per-subId 预算裁决——
     * 预算内 → AWAITING_RETRY(缺陷修正 b:旧 Fixup 直接 FAILED,
     * FixupMessageStatusOnStartupAction.java:73-81)、超预算 → FAILED(seen=0);随后对每个
     * 受影响 subId 立即扳机(残骸的超时已过,无需退避)。下载残骸(103,105) → 106 由
     * [config.healDownloading] 门控(Z2 起解冻,默认 true;QueueEngineConfig.healDownloading)。
     *
     * 预算账本:残骸行本身不计次,但**每修复一次计一次**(无进展的重启不能无限重试);
     * 计数 >= 预算即终态。计数经 [QueueRetryCounter](键对齐 X3 SubscriptionDataStore)。
     * 自愈沿用 SMS 账本(process_pending 键,协议盲:扫描面不分协议,V 评审分账只
     * 拆"成功 reset 互踩"的派发车道;MMS 修复计次落在 SMS 账本属保守预算,登记
     * v-fixes 报告)。
     * 进程刚启动 ⇒ 无在途工作,残骸行无需再按 sendTimeout 过滤(旧码前置条件同款:
     * "never run this when a message might actually be sending",
     * FixupMessageStatusOnStartupAction.java:33-34 类注释)。
     */
    private suspend fun healNow() {
        val touched = LinkedHashSet<Int>()
        RingLog.log("HEAL", "startup sweep begin")
        if (!defaultSmsAppGate.isDefaultSmsApp()) {
            // 非默认禁发(S11/T11.3):在途行一次性 FAILED(诚实终态;恢复默认后用户
            // 手动重发——与 UI 禁发面同一策略,不再有"永不排水"的滞留行)。
            // **W1b §6.4 偏差登记(S11 复审)**:此路无 telephony 回写——非默认应用
            // 本就无 telephony 写权限,可写面只剩 bugle 库,回写不可行而非遗漏。
            RingLog.log("HEAL", "non-default sms app → fail all in-flight rows")
            dao.failAllInFlight()
            refreshNotification()
            sweepDeadReceipts() // 被清算行的回执台账随之清
            return
        }
        sweepDeadReceipts() // S11/T11.1:自愈前清死台账(挂账 uri 已无在途行)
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
                RingLog.log("HEAL", "msg=${row.id} sub=$subId used=$used → FAILED(budget)")
                dao.healToFailed(row.id, MessageState.OUTGOING_FAILED.toLegacyValue())
            } else {
                RingLog.log("HEAL", "msg=${row.id} sub=$subId used=$used → AWAITING_RETRY")
                retryCounter.increment(subId)
                dao.healToAwaitingRetry(row.id)
                touched.add(subId)
            }
        }

        if (config.healDownloading) {
            // 旧 Fixup 的原样语义(旧 Fixup java:63-71):DOWNLOADING 两态 → 106
            // (Z2 起解冻为默认执行,见 QueueEngineConfig.healDownloading)。
            for (row in dao.staleDownloadingRows()) {
                dao.healToDownloadFailed(row.id)
            }
        }

        refreshNotification()
        // 残骸的超时已过 → 立即拉起受影响订阅的队列(不等退避)。
        touched.forEach { trigger.pokeNow(it) }
    }
}
