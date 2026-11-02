package dev.bipinnatus.messaging.core.domain

import kotlinx.coroutines.flow.Flow

/**
 * 收发队列引擎(phase-3 Y2,ADR-0002 的核心落地物):DB 即队列 + 协程按 subId 串行 +
 * WorkManager 扳机 + FGS 窗口 + 启动自愈。实现位于 :core:data([dev.bipinnatus.messaging.core.data.queue.SendQueueEngine]);
 * 本接口保持零 Android 依赖。
 *
 * 架构权威 = ADR-0002(收发执行引擎),继承旧三层可靠性结构的第 ①/③ 层、重写第 ② 层:
 *
 * 1. **队列真相源不变**:Room `messages` 表的状态列(`MessageState`,即旧
 *    `BUGLE_STATUS_*`)就是队列——YET_TO_SEND/SENDING/RESENDING/AWAITING_RETRY 四态的行
 *    构成待处理队列,**内存只允许存在"正在执行"的瞬态**。因此 [enqueue] 不是"把消息放进
 *    内存队列",而是**扳机(trigger)**:它只负责把引擎的注意力拉到该消息所属的 subId
 *    串行队列上,真正的排队/选取/超窗裁决全部即时读 DB 得出。进程死亡不丢队列——队列
 *    在 DB 里;丢的只是"正在执行"的那一条,由 [healOnStartup] 兜底。扳机面有**两种
 *    路由键**:[enqueue]/[enqueueDownload] 按 messageId(一次 DB 读解析 subId + 附带
 *    WM 任务);[poke]/[pokeDownload]/[pokeRecoverable]/[pokePending] 按 subId(纯
 *    进程内通道信号)——生产插入面(Y3 翻转后)= repository 落行后按 subId 扳机。
 * 2. **按 subId 分串行队列**(保持旧版按 self 排队与双卡隔离语义,W1d 报告 §2.1:
 *    旧 `findNextMessageToSend` 以 `self_id = ?` 过滤、`sendingCnt > 0` 即不选):每个
 *    subId 一条消费协程,同一 subId 严格一次只发一条;不同 subId 互不阻塞。
 * 3. **就绪判定 = 订阅有效性,不依赖 sim_slot_id(队列黑洞修正,ADR-0002 确认项)**:
 *    旧 `ProcessPendingMessagesAction.findNextMessageToSend`(ProcessPendingMessagesAction.java:337-355)
 *    以 `ParticipantData.isActiveSubscription()`(即 participants 行的 `sim_slot_id != -1`,
 *    ParticipantData.java:463-465)判就绪;而 bootstrap 的默认 self 行 `sim_slot_id = -1`
 *    (DatabaseHelper.java:431),在参与者刷新写入 slot 之前它的一律消息被判死转 FAILED、
 *    永不发送——W1d 报告 §4.1 命名为"队列黑洞"。本引擎的修正:**subId 出现在活动订阅
 *    列表([SubscriptionCatalog],即 SubscriptionManager 的 active subscription list,
 *    旧 PhoneUtils.forEachActiveSubscription 的数据源,PhoneUtils.java:662-668)= 可发**,
 *    与库内 sim_slot_id 是否已回填无关;订阅确实不在活动列表时**不调度**(行留在队列,
 *    不转 FAILED——修正旧"对非活跃 self 的全部候选直接置 FAILED"的立即处决,见实现注释)。
 * 4. **执行窗口与硬超时**:实际调用 telephony 前(实现侧)经 [FgsWindow] 升起前台服务
 *    窗口,发送带硬超时(常量见 [QueueEngineLimits],超时按旧语义落 AWAITING_RETRY,
 *    ADR-0002 决定 3:"慢回执场景从无限等待变为超时重试,这是行为增强")。
 * 5. **启动自愈不变**:[healOnStartup] 扫描卡在发送/下载中的消息,按重试预算转
 *    AWAITING_RETRY 或 FAILED(旧 FixupMessageStatusOnStartup 语义 + 票面缺陷修正 b:
 *    SMS 侧不再直接 FAILED)。
 *
 * DI 说明:Y2 提供**构造函数注入形态**(全部依赖经构造参数传入,零静态单例、零框架注解);
 * Hilt 装配(@Provides/@Singleton)归 Y1/Y3 接线票——Y3 以单例构造本实现时,引擎生命周期
 * 即"随单例构造启动"(实现侧 init 起 SupervisorJob scope)。
 */
interface QueueEngine {

    /**
     * 扳机:让引擎关注一条消息(DB 状态列即队列,见类 KDoc 第 1 条)。
     *
     * 实现:查该消息 self 参与者的 subId,把一个"拉起信号"投给该 subId 的串行消费协程
     * (协程不存在则先建);消费协程每收到一次信号就做一轮"读 DB → 选取 → 发送 → 终态"
     * 的排水(drain),直到队列空或被串行/就绪条件挡住。重复 enqueue 幂等(信号合并),
     * 消息不在/不可发时为 no-op。
     *
     * 注意:生产插入面(Y3 翻转后)= repository 落行后按 subId 调 [poke]
     * (RoomMessageRepository 的 queuePoke / ReceiveOpsDirect 的接收扳机,QueueEngineAccess
     * .pokeSendAndDownload 承载);本方法保留 messageId 路由的等价扳机面(多一次 DB 读解析
     * subId + 附带 WM 任务),引擎测试以之驱动。
     */
    fun enqueue(messageId: Long)

    /**
     * 扳机:MMS 下载车道(Z2,Phase 4 下载翻转)。让引擎关注一条待下载的彩信行
     * (状态 ∈ RETRYING_MANUAL_DOWNLOAD=102 / RETRYING_AUTO_DOWNLOAD=104;旧
     * findNextMessageToDownload 的候选态,ProcessPendingMessagesAction.java:442-454)。
     *
     * 与 [enqueue] 的发送车道**并行**(旧码语义:下载不排队在发送之后——"allow downloads
     * to happen even if sending gets blocked until messages time out",
     * ProcessPendingMessagesAction.java:249-251):每 subId 一条独立的下载消费协程,
     * 同订阅一次一条下载;回程扳机(重试退避)带网络约束(见 [QueueTrigger.pokeMmsAfter])。
     * 消息不存在/状态不在候选集时为 no-op。
     */
    fun enqueueDownload(messageId: Long)

    // -----------------------------------------------------------------------
    // subId 扳机面(生产主用;与 [enqueue] 同一 CONFLATED 通道机制,仅路由键不同)
    // -----------------------------------------------------------------------

    /**
     * 扳机:subId 路由(发送车道)。进程内通道信号 + 启动消费协程,幂等;**不**排
     * WM 任务(热路径不制造 WM 碎片;信号随进程死亡丢失由 [pokePending] 兜底)。
     * WM 回程接线点(QueuePokeWorker.onPoke,QueueEngineAccess.hookPokeWorker 以方法
     * 引用挂接)。
     */
    fun poke(subId: Int)

    /**
     * 扳机:subId 路由(MMS 下载车道,Z2)。与 [poke] 同型,信号投给独立的下载通道;
     * WM 回程接线点(QueuePokeWorker.onMmsPoke)。
     */
    fun pokeDownload(subId: Int)

    /**
     * 扳机:无线电恢复(S11/T11.2;RadioRecoveryWorker.onRecover 接线点,进程内蜂窝
     * 回调与 WM 周期兜底共用)。对有可续发行(4/7)的订阅逐个 [poke];无可续发行
     * no-op(FAILED(8) 不复活,legacy 终态语义)。
     */
    fun pokeRecoverable()

    /**
     * 启动统一 drain(Y4,poke 竞态收口的第二半;bootstrap 唯一调用点
     * wireQueueInfrastructureAtStartup):对所有有排队行(发送四态 4/5/6/7 + 下载
     * 102-105)的订阅各补一发进程内扳机,兜底"钩子挂接前丢失的 WM 扳机"与"进程重建前
     * 遗留在队的行"——启动确定性不依赖任何扳机的存活时序。
     */
    fun pokePending()

    /**
     * 启动自愈(旧 FixupMessageStatusOnStartupAction 语义 + 票面缺陷修正):扫描卡在
     * 发送中(SENDING/RESENDING)的消息——进程(重新)启动后它们必然是上个进程的残骸
     * (旧码前置条件同款:"never run this when a message might actually be sending",
     * FixupMessageStatusOnStartupAction.java:33-34 类注释)——按 per-subId 重试预算:
     * 预算内转 **AWAITING_RETRY**(缺陷修正 b:旧 Fixup 直接 FAILED,java:73-81,让
     * 半路崩溃的消息靠引擎自动重试而非用户手动重发)、超预算转 FAILED;随后扳机立即
     * 拉起受影响 subId 的队列(残骸超时已过,无需退避)。彩信下载侧(DOWNLOADING 两态)
     * **Z2 起解冻**([QueueEngineConfig.healDownloading] 默认 true):残骸 →
     * DOWNLOAD_FAILED=106(旧 Fixup java:63-71 的原样语义)。
     *
     * 必须在任何 [enqueue]/发送活动之前调用(通常 App 启动、引擎单例构造后);非 suspend,
     * 内部同步完成(旧 Fixup 亦为同步 Action),调用方须在工作线程。
     */
    fun healOnStartup()

    /**
     * 待处理队列深度(全引擎,跨 subId:状态 ∈ YET_TO_SEND/SENDING/RESENDING/AWAITING_RETRY
     * 的发送四态 + RETRYING_MANUAL/AUTO_DOWNLOAD、MANUAL/AUTO_DOWNLOADING 的下载待重试/
     * 在途两对——V 评审修复:下载重试退避/在途也是"队列活跃",ADR-0002 决定 4 的常驻
     * 通知不得在下载退避期撤空;终态不计)。驱动队列常驻通知([QueueNotifier],
     * ADR-0002 决定 4:仅 pending 非空时显示,清空即撤)与测试观测。
     * Room InvalidationTracker 自动失效,无需手动 notify。
     */
    fun observeQueueDepth(): Flow<Int>
}

/**
 * 活动订阅目录(就绪判定的数据源,类 KDoc 第 3 条黑洞修正):**subId 出现在本集合 =
 * 该订阅有效、可发**。
 *
 * 生产实现包一层 SubscriptionManager.getActiveSubscriptionInfoList(旧
 * PhoneUtils.getActiveSubscriptionInfoList 同源);测试注入假集合。Zero-Android:返回
 * 纯 Set<Int>。
 */
fun interface SubscriptionCatalog {
    fun activeSubIds(): Set<Int>
}

/**
 * WorkManager 扳机接口(ADR-0002 决定 2:expedited 任务作为"把队列引擎拉起来"的扳机)。
 * 实现位于 :core:data([dev.bipinnatus.messaging.core.data.queue.WorkManagerQueueTrigger],
 * enqueueUniqueExpeditedWork);引擎只依赖本抽象,测试注入记录型假扳机。
 *
 * SMS 侧扳机**不带网络约束**(短信走 radio,不依赖 data network;票面:网络 not_required)。
 * **Z2(Phase 4)追加 MMS 扳机族**:MMS 走数据网络,WM 请求带 NETWORK_CONNECTED 约束
 * (ADR-0002 决定 2 的 MMS 措辞在本票更新:原"MMS 网络约束归 Phase 4"冻结注记解冻)。
 */
interface QueueTrigger {
    /** 立即拉起 [subId] 的队列消费(队列引擎的 enqueue/自愈/回执路径使用)。 */
    fun pokeNow(subId: Int)

    /**
     * 延迟 [delayMillis] 后拉起一次(分钟级重试:ADR-0002 决定 2 用 WM 一次性延迟任务,
     * 不再使用精确闹钟——旧 ProcessPendingMessagesAction 的 AlarmManager
     * ELAPSED_REALTIME_WAKEUP 路径,java:137-164,退役)。
     */
    fun pokeAfter(delayMillis: Long, subId: Int)

    /**
     * MMS 下载车道的立即扳机(Z2):带 NETWORK_CONNECTED 约束的 WM 一次性任务。
     * 默认委托 [pokeNow](不感知 MMS 车道分化的测试桩/消费方无需改动)。
     */
    fun pokeMmsNow(subId: Int) {
        pokeNow(subId)
    }

    /**
     * MMS 下载车道的延迟扳机(Z2):带 NETWORK_CONNECTED 约束的 WM 一次性延迟任务
     * (下载重试的退避;网络未通任务挂起、通网自动执行——旧 ConnectivityListener
     * register 路径,ProcessPendingMessagesAction.java:109-127,的 WM 对应物)。
     * 默认委托 [pokeAfter]。
     */
    fun pokeMmsAfter(delayMillis: Long, subId: Int) {
        pokeAfter(delayMillis, subId)
    }
}

/**
 * per-subId 重试计数(退避与预算的账本)。语义对齐旧 ProcessPendingMessagesAction 的
 * getNextRetry/setRetry(ProcessPendingMessagesAction.java:180-191:读加写、成功/队列排空
 * 时清零),存储载体对齐 X3 的 SubscriptionDataStore(键
 * KEY_PROCESS_PENDING_RETRY_COUNT = "buglesub_process_pending_retry",文件 buglesub_<subId>)。
 *
 * **V 评审分账**:本实例语义上承载 **SMS 车道**的账本;MMS 车道(发送+下载)使用
 * 独立实例与独立键("buglesub_mms_retry",legacy 无对应新键,已登记 X3 键清单)——
 * 共享单账本时任一车道成功 reset 会清掉对方退避档位(跨车道互踩)。
 */
interface QueueRetryCounter {
    /** 当前尝试计数(0 = 无退避,下次可立即尝试)。 */
    suspend fun get(subId: Int): Int

    /** 读加写,返回自增后的值(旧 getNextRetry,java:185-191)。 */
    suspend fun increment(subId: Int): Int

    /** 清零(旧 setRetry(0),成功或队列排空时,java:63/86/132)。 */
    suspend fun reset(subId: Int)
}

/**
 * 引擎常量表(默认值全部从旧码移植,来源逐条标注;可经 [QueueEngineConfig] 覆盖)。
 */
object QueueEngineLimits {

    /**
     * 重发窗口:20 分钟。旧 BugleGservicesKeys.MESSAGE_RESEND_TIMEOUT_MS_DEFAULT
     * (BugleGservicesKeys.java:40);窗口基准 = retry_start_timestamp 而非 received
     * (MessageData.getInResendWindow,MessageData.java:564-568,W1d 报告 §2.1 锁定)。
     */
    const val RESEND_WINDOW_MS: Long = 20L * 60L * 1000L

    /**
     * 退避初值:5 秒。旧 BugleGservicesKeys.INITIAL_MESSAGE_RESEND_DELAY_MS_DEFAULT
     * (BugleGservicesKeys.java:30,W1d 报告 §2.1"延迟 5s→10s→…翻倍")。
     */
    const val RETRY_BACKOFF_INITIAL_MS: Long = 5L * 1000L

    /**
     * 退避上限:2 小时。旧 BugleGservicesKeys.MAX_MESSAGE_RESEND_DELAY_MS_DEFAULT
     * (BugleGservicesKeys.java:35)。
     */
    const val RETRY_BACKOFF_MAX_MS: Long = 2L * 60L * 60L * 1000L

    /**
     * 单条消息自动重试上限:3 次。旧 SendMessageAction.MAX_SMS_RETRY(SendMessageAction.java:67,
     * MmsUtils.java:96 同值);超限转 FAILED(终态,允许用户手动重发)。
     */
    const val MAX_SEND_RETRIES: Int = 3

    /**
     * 下载窗口:20 分钟。旧 BugleGservicesKeys.MESSAGE_DOWNLOAD_TIMEOUT_MS_DEFAULT
     * (BugleGservicesKeys.java:45;窗口基准 = retry_start_timestamp,
     * MessageData.getInDownloadWindow,MessageData.java:570-573)。超窗的待下载行按
     * 旧码落 DOWNLOAD_FAILED(106,DownloadMmsAction.queueAction java:160-176;
     * 自动下载失败另发 DEFERRED NotifyResp)。
     */
    const val DOWNLOAD_WINDOW_MS: Long = 20L * 60L * 1000L

    /**
     * 单次发送硬超时:5 分钟。旧 BugleGservicesKeys.SMS_SEND_TIMEOUT_IN_MILLIS_DEFAULT
     * (BugleGservicesKeys.java:50;旧 SmsSender.sendMessage 以该值 pendingResult.wait,
     * SmsSender.java:224-236——旧码同一常量,只是"无界隐患的护栏"变为引擎显式预算)。
     *
     * ADR-0002 决定 3 注(S10/T10.7 定案):API 34+ shortService 窗口 ≤3 分钟不可续,
     * 生产装配已按平台分档 clamp——DataModule 的 SHORT_SERVICE_SEND_TIMEOUT_MS = **165s**
     * (3min 预算留出状态落库/FGS 收尾余量);本常量保持旧码移植值(5min),仅作 API
     * 26–33 dataSync 分档与配置面默认,不静默改写。
     */
    const val SEND_HARD_TIMEOUT_MS: Long = 5L * 60L * 1000L

    /**
     * 第 [attempt](1 起)次尝试的退避延迟:5s → 10s → … 翻倍,封顶 2h
     * (旧 ProcessPendingMessagesAction.register 的 do-while 倍增循环,
     * ProcessPendingMessagesAction.java:149-158 的移植)。
     */
    fun backoffDelayMs(attempt: Int): Long {
        var delay = RETRY_BACKOFF_INITIAL_MS
        var n = attempt - 1
        while (n > 0 && delay < RETRY_BACKOFF_MAX_MS) {
            delay = minOf(delay * 2, RETRY_BACKOFF_MAX_MS)
            n--
        }
        return delay
    }
}

/**
 * 引擎可调参数(默认 = [QueueEngineLimits] 的旧码移植值;测试以小值注入;
 * shortService 3 分钟预算的 clamp 已在生产装配落地——DataModule SHORT_SERVICE_SEND_TIMEOUT_MS
 * = 165s,见 [QueueEngineLimits.SEND_HARD_TIMEOUT_MS] 注的 S10/T10.7 定案)。
 *
 * @property sendTimeoutMs     单次发送硬超时(ADR-0002 决定 3)。
 * @property resendWindowMs    重发窗口(基准 retry_start_timestamp,决定 5/旧语义)。
 * @property maxSendRetries    自动重试上限,超限 FAILED。
 * @property downloadWindowMs  MMS 下载窗口(Z2;基准 retry_start_timestamp,旧
 *                             getInDownloadWindow 语义)。
 * @property healDownloading   自愈是否处理彩信下载两态(MANUAL/AUTO_DOWNLOADING →
 *                             DOWNLOAD_FAILED,旧 Fixup java:63-71)。**Z2 起默认 true
 *                             (Phase 4 冻结解冻)**:引擎持有 MMS 下载车道后,启动残骸
 *                             按旧码落 106,不再无限滞留 DOWNLOADING 态。
 */
data class QueueEngineConfig(
    val sendTimeoutMs: Long = QueueEngineLimits.SEND_HARD_TIMEOUT_MS,
    val resendWindowMs: Long = QueueEngineLimits.RESEND_WINDOW_MS,
    val maxSendRetries: Int = QueueEngineLimits.MAX_SEND_RETRIES,
    val downloadWindowMs: Long = QueueEngineLimits.DOWNLOAD_WINDOW_MS,
    val healDownloading: Boolean = true,
)
