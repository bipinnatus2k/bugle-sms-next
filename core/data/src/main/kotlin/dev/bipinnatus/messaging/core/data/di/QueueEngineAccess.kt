package dev.bipinnatus.messaging.core.data.di

import android.content.Context
import android.util.Log
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import dev.bipinnatus.messaging.core.data.BugleDatabase
import dev.bipinnatus.messaging.core.data.queue.QueuePokeWorker
import dev.bipinnatus.messaging.core.domain.QueueEngine

/**
 * src(legacy Java 侧)访问队列引擎的单一入口(phase-3 Y3 绞杀翻转的接缝)。
 *
 * 旧 Action 类经 `new`/Parcel 构造、无法走构造注入,故对引擎的引用只有两条合法来路:
 *  1. **生产**:Hilt 单例图 — 经 [MessagingCoreEntryPoint] 从 `SingletonComponent` 取
 *     [DataModule.queueEngine] 装配的同一个 `@Singleton`(保证 bootstrap 交棒的
 *     [dev.bipinnatus.messaging.core.data.BugleDatabase] 与引擎持有的是同一实例,
 *     见 DataModule"双实例注意"与 y1-report §6);
 *  2. **测试**:Robolectric 特征测试不用 Hilt(CharacterizationTestApplication 是 no-op
 *     Application),由测试支撑(QueueEngineTestHarness)把建在**测试自身 Room 库**上的
 *     引擎装进 [testOverride]。
 *
 * 图不可用且无 override 时**快速失败**(IllegalStateException):静默 no-op 会把"漏接"
 * 伪装成"队列正常"。
 */
object QueueEngineAccess {

    /** 测试注入位(Robolectric 特征测试);生产恒为 null。每测试须在 finally 清除。 */
    @Volatile
    var testOverride: QueueEngine? = null

    /** 旧码调用点用:`QueueEngineAccess.engine(Factory.get().getApplicationContext())`。 */
    @JvmStatic
    fun engine(context: Context): QueueEngine {
        testOverride?.let { return it }
        return EntryPointAccessors.fromApplication(
            context.applicationContext,
            MessagingCoreEntryPoint::class.java,
        ).queueEngine()
    }

    /**
     * WM 回程扳机接线(y2-report §6.2 接线清单第 2 条):`QueuePokeWorker.onPoke = engine::poke`。
     * Z2 追加 MMS 下载车道回程:`QueuePokeWorker.onMmsPoke = engine::pokeDownload`。
     * 钩子是进程生命周期静态;进程重建后由 BugleApplication 的 bootstrap 路径重新挂。
     * (收进本对象让 Java 调用方免写 `Function1`/`Unit` 适配。)
     */
    /**
     * Phase 6 收敛:legacy 写连接的失效桥——:app 在 DatabaseWrapper.setWriteListener 里
     * 调本方法;Room 类型经此收在 :core:data 内(:app 编译面不见 androidx.room)。
     * refreshVersionsAsync 内部合并并发调用,高频写入安全。
     */
    @JvmStatic
    fun refreshInvalidations(context: Context) {
        bugleDatabase(context).invalidationTracker.refreshVersionsAsync()
    }

    /** Phase 6 收敛::app 给 legacy DatabaseWrapper 挂失效监听时取图内 Room 实例用。 */
    @JvmStatic
    fun bugleDatabase(context: Context): BugleDatabase {
        return EntryPointAccessors.fromApplication(
            context.applicationContext,
            MessagingCoreEntryPoint::class.java,
        ).bugleDatabase()
    }

    @JvmStatic
    fun hookPokeWorker(engine: dev.bipinnatus.messaging.core.data.queue.SendQueueEngine) {
        QueuePokeWorker.onPoke = engine::poke
        QueuePokeWorker.onMmsPoke = engine::pokeDownload
        // S11/T11.2:无线电恢复扳机(进程内回调 + WM 周期兜底共用同一引擎面)。
        dev.bipinnatus.messaging.core.data.queue.RadioRecoveryWorker.onRecover =
            engine::pokeRecoverable
    }

    /**
     * S7b L2.3d:旧 `ProcessPendingMessagesAction.schedule` 队列扳机的引擎等价物——对
     * [subId] 的发送与下载两车道各补一发进程内扳机(旧 queueActions 的"发送队首 +
     * 下载队首"语义,由引擎 drain 的自身 FIFO 选取等价承载)。默认短信应用门在调用方
     * (PhoneUtils.isDefaultSmsApp,与旧 queueActions 同位);生产实现恒为
     * [SendQueueEngine],测试 override 同型(可安全 cast)。
     */
    @JvmStatic
    fun pokeSendAndDownload(context: Context, subId: Int) {
        val engine = engine(context)
        (engine as? dev.bipinnatus.messaging.core.data.queue.SendQueueEngine)?.poke(subId)
        (engine as? dev.bipinnatus.messaging.core.data.queue.SendQueueEngine)?.pokeDownload(subId)
    }

    /**
     * Y3 生产装配入口(BugleApplication bootstrap 线程、进程启动时调用一次);Y4 扩展多站
     * 启动接线,S13③ 订正后为四站(bridge handover 站随 LegacyDatabaseBridge 消亡):
     *
     *  1. **先挂 WM 回程扳机钩子**([hookPokeWorker])——必须在自愈/统一 drain 之前:自愈
     *     对受影响订阅立即扳机([SendQueueEngine.healOnStartup] 内部 `trigger.pokeNow`,
     *     回程经 `QueuePokeWorker.onPoke`),钩子未挂时回程会丢;先挂再扳机,
     *     "挂接前早到的 WM 扳机丢失"竞态的**前半**由此闭合(y3-report §5 残余登记);
     *  2. **引擎启动自愈**([SendQueueEngine.healOnStartup],同步 runBlocking 完成)——
     *     取代旧 `FixupMessageStatusOnStartupAction.fixupMessageStatus()` 的启动调度点
     *     (DataModelImpl.onApplicationCreated,Y4 起移除):卡在 SENDING/RESENDING 的上个
     *     进程残骸按 per-subId 重试预算裁决为 AWAITING_RETRY/FAILED(旧 Fixup 一律 FAILED,
     *     ADR-0002 缺陷修正 b),FixupAction 本体保留但不再被调度;
     *  3. **统一 drain**([SendQueueEngine.pokePendingSubIds])——竞态收口的**后半**:对当前
     *     所有有排队行(4/5/6/7)的订阅补一发进程内扳机,兜底"钩子挂接前丢失的 WM 扳机"
     *     与"进程重建前遗留在队的 YET_TO_SEND 行",启动确定性自此不依赖任何扳机的存活时序。
     *
     * 签名只含 android 框架类型(S13③ 前与 `LegacyDatabaseBridge.openAndSetHandle(context)`
     * 同款纪律):Room/BugleDatabase 类型不进 :app 的编译类路径(:core:data 将
     * room-runtime 收在 implementation)。
     */
    @JvmStatic
    fun wireQueueInfrastructureAtStartup(context: Context) {
        Log.i(PERF_TAG, "bootstrap.begin") // 真机测量桩(临时,量完移除)
        val entryPoint = EntryPointAccessors.fromApplication(
            context.applicationContext,
            MessagingCoreEntryPoint::class.java,
        )
        // S13③ 订正(LegacyDatabaseBridge 终判):bridge handover 第 1 站删除——桥对象
        // 全删(awaitHandle 生产零消费、bootstrap 交棒站无接盘方);Room open 时点后移到
        // healOnStartup 首查(同线程先 open 后用,语义同效)。
        Log.i(PERF_TAG, "bootstrap.dbOpen.done")
        val engine = entryPoint.sendQueueEngine()
        // 2) arm the WM return-path hook BEFORE anything pokes(WM 扳机的回程由此进进程)。
        hookPokeWorker(engine)
        // 3) engine self-heal replaces the FixupMessageStatusOnStartupAction startup dispatch
        //    (synchronous; runs on this bootstrap worker thread, DB already open).
        Log.i(PERF_TAG, "bootstrap.heal.begin")
        engine.healOnStartup()
        Log.i(PERF_TAG, "bootstrap.heal.end")
        // 4) uniform drain: one in-process poke per subId that has queued rows(covers pokes
        //    lost before step 2 + YET_TO_SEND rows orphaned by the previous process).
        //    Z2: download lane gets the same uniform drain(102-105 rows, e.g. an auto
        //    download orphaned by the previous process).
        engine.pokePendingSubIds()
        engine.pokePendingDownloadSubIds()
        // 5) S6/C3: sync 数据预热(hasFirstSyncCompleted 缓存);启动 catch-up 同步由
        //    DataModelImpl.onApplicationCreated 的 SyncAccess.immediateSync 触发,时序照旧。
        SyncAccess.wireSyncAtStartup(context)
        Log.i(PERF_TAG, "bootstrap.done")
    }
}

/** 真机测量桩 tag(临时:启动 DB 链计时,量完移除)。 */
private const val PERF_TAG = "ConvEntryPerf"

/**
 * 应用级 EntryPoint:非注入消费方(BugleApplication bootstrap、[QueueEngineAccess])从
 * `SingletonComponent` 单例图取绑定的窗口。与 [DataModule] 同图同单例。
 */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface MessagingCoreEntryPoint {
    /** 图内唯一 [dev.bipinnatus.messaging.core.data.BugleDatabase] 单例(bootstrap 交棒用)。 */
    fun bugleDatabase(): dev.bipinnatus.messaging.core.data.BugleDatabase

    /** 图内唯一队列引擎单例。 */
    fun queueEngine(): QueueEngine

    /**
     * 图内唯一 SMS 接收入库用例单例(Y4 接收链翻转的供给点;其依赖
     * [dev.bipinnatus.messaging.core.data.receive.LegacySmsReceiveOperations] 由 :app 侧
     * Hilt 模块绑定,见 DataModule)。
     */
    fun receiveSmsUseCase(): dev.bipinnatus.messaging.core.data.receive.ReceiveSmsUseCase

    /**
     * 同一单例的实现形态(SendQueueEngine 的 [SendQueueEngine.poke] 是 WM 回程扳机接线点,
     * 不在 domain 接口上;BugleApplication 以方法引用挂 QueuePokeWorker.onPoke 用)。
     */
    fun sendQueueEngine(): dev.bipinnatus.messaging.core.data.queue.SendQueueEngine

    /**
     * MMS 接收入库用例单例(Z2 接收翻转的供给点;依赖 [dev.bipinnatus.messaging.core.data.mms.LegacyMmsOperations]
     * 由 :app 侧 Hilt 模块绑定,见 DataModule)。
     */
    fun receiveMmsUseCase(): dev.bipinnatus.messaging.core.data.mms.ReceiveMmsUseCase

    /**
     * MMS 传输通道手动开关的设置面句柄(Z2,Z1 清单第 7 条"TransportModeStore 接设置面
     * (Hilt 暴露,UI 后接)"):设置 UI 经本入口读/写 `mms_transport_mode`
     * (文件 `mms_transport`,键登记见 TransportModeStore)。
     */
    fun mmsTransportModeStore(): dev.bipinnatus.messaging.core.mmsprotocol.selector.TransportModeStore

    /** 图内唯一同步服务单例(S6/C3 接缝供给点,消费方 = [SyncAccess])。 */
    fun syncService(): dev.bipinnatus.messaging.core.domain.SyncService

    /**
     * 接收链的 UI 读点缝实现(S6/C4;[ConversationUiReadAccess] 的供给点,绑定在 :app 的
     * LegacySmsReceiveModule → LegacyConversationUiBridgeImpl)。
     */
    fun conversationUiReads(): ConversationUiReadAccess.ConversationUiReads

    /**
     * 接收链的 self id 变更通告缝实现(S6/C4 同源,S14/T14.5 拆缝;
     * [ConversationSelfIdNotifierAccess] 的供给点,绑定同上)。
     */
    fun conversationSelfIdNotifier(): ConversationSelfIdNotifierAccess.ConversationSelfIdNotifier

    /** 参与者批量刷新服务单例(S6/C5 接缝供给点,消费方 = [ParticipantRefreshAccess])。 */
    fun participantRefreshService():
        dev.bipinnatus.messaging.core.data.participant.ParticipantRefreshService

    /**
     * S13③:现代通知实现单例(BugleNotifications 转发壳终结后,receiver/service 等
     * EntryPoint 保留面的通知直呼供给点;@Singleton 构造注入类直接注入)。
     */
    fun messagingNotifier(): dev.bipinnatus.messaging.core.domain.MessagingNotifier
}
