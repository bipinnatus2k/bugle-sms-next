package dev.bipinnatus.messaging.core.data.di

import android.content.Context
import android.os.Build
import android.os.UserManager
import android.telephony.PhoneNumberUtils
import android.telephony.SmsManager
import android.telephony.SubscriptionManager
import android.util.Log
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dev.bipinnatus.messaging.core.data.BugleDatabase
import dev.bipinnatus.messaging.core.data.RoomConversationRepository
import dev.bipinnatus.messaging.core.data.RoomMessageRepository
import dev.bipinnatus.messaging.core.data.RoomSearchRepository
import dev.bipinnatus.messaging.core.data.RoomSyncService
import dev.bipinnatus.messaging.core.data.TelephonySmsGatewayImpl
import dev.bipinnatus.messaging.core.data.datastore.MessagingDataStore
import dev.bipinnatus.messaging.core.data.datastore.SubscriptionDataStore
import dev.bipinnatus.messaging.core.data.mms.LegacyMmsOperations
import dev.bipinnatus.messaging.core.data.mms.MmsEngineChannels
import dev.bipinnatus.messaging.core.data.mms.MmsPlaceholderWriter
import dev.bipinnatus.messaging.core.data.mms.MmsReceiveFinalizer
import dev.bipinnatus.messaging.core.data.mms.MmsTelephonyGateway
import dev.bipinnatus.messaging.core.data.mms.MmsTelephonyGatewayImpl
import dev.bipinnatus.messaging.core.data.mms.ReceiveMmsUseCase
import dev.bipinnatus.messaging.core.data.participant.ParticipantRefreshService
import dev.bipinnatus.messaging.core.data.participant.ParticipantRefresher
import dev.bipinnatus.messaging.core.data.queue.DeliveryReportProcessor
import dev.bipinnatus.messaging.core.data.queue.FgsWindowImpl
import dev.bipinnatus.messaging.core.data.queue.MmsRetryCounter
import dev.bipinnatus.messaging.core.data.queue.PlatformSmsTransport
import dev.bipinnatus.messaging.core.data.queue.QueueNotifierImpl
import dev.bipinnatus.messaging.core.data.queue.SendFailureNotifier
import dev.bipinnatus.messaging.core.data.queue.SendQueueEngine
import dev.bipinnatus.messaging.core.data.queue.SendReceiptProcessor
import dev.bipinnatus.messaging.core.data.queue.SendSettler
import dev.bipinnatus.messaging.core.data.queue.SubscriptionRetryCounter
import dev.bipinnatus.messaging.core.data.queue.WindowSessions
import dev.bipinnatus.messaging.core.data.queue.WorkManagerQueueTrigger
import dev.bipinnatus.messaging.core.data.rcs.RcsEventProcessor
import dev.bipinnatus.messaging.core.data.rcs.RcsInboundPump
import dev.bipinnatus.messaging.core.data.rcs.RoomRcsEventProcessor
import dev.bipinnatus.messaging.core.data.receive.LegacySmsReceiveOperations
import dev.bipinnatus.messaging.core.data.receive.ReceiveSmsUseCase
import dev.bipinnatus.messaging.core.data.sync.SyncConversationOrchestrator
import dev.bipinnatus.messaging.core.data.sync.SyncPhoneCodec
import dev.bipinnatus.messaging.core.domain.ConversationRepository
import dev.bipinnatus.messaging.core.domain.MmsTransport
import dev.bipinnatus.messaging.core.domain.QueueEngine
import dev.bipinnatus.messaging.core.domain.QueueEngineConfig
import dev.bipinnatus.messaging.core.domain.QueueEngineLimits
import dev.bipinnatus.messaging.core.domain.SmsSendRequest
import dev.bipinnatus.messaging.core.domain.SubscriptionCatalog
import dev.bipinnatus.messaging.core.domain.SyncService
import dev.bipinnatus.messaging.core.domain.SystemEngineClock
import dev.bipinnatus.messaging.core.domain.TelephonySmsGateway
import dev.bipinnatus.messaging.core.mmsprotocol.config.MmsConfigStore
import dev.bipinnatus.messaging.core.mmsprotocol.pdu.PduFacade
import dev.bipinnatus.messaging.core.mmsprotocol.pdu.PduPersisterBridge
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import javax.inject.Singleton

/**
 * Y1(phase-3 Hilt 接线票):`:core:data` 的 Hilt 绑定,装入应用级单例图。
 *
 * **绑定面(Y1 票面)**:
 *  - [BugleDatabase]:@ApplicationContext 构造、@Singleton(Room 是 bugle_db 唯一 opener,
 *    ADR-0001;见下"双实例注意");
 *  - [MessagingDataStore]:应用级单例键值库,@Provides 走其文件缓存工厂 `create(context)`,
 *    DataStore 单文件单实例纪律由工厂自身维持(X3 语义不变);
 *  - [SubscriptionDataStore]:**不设 @Provides**——它是 per-subId 多例(每活跃订阅一个文件
 *    `buglesub_<subId>`),单例图表达不了"按 subId 取例";票面明确"per-subId 用工厂方法保留":
 *    消费方(Y2 引擎)继续用 `SubscriptionDataStore.create(context, subId)`(文件缓存保证同一
 *    订阅恒同例),待引擎票如需注入再以多绑定/工厂接口形态进图。
 *
 * **LegacyDatabaseBridge 不进图(有意)**:它是 static 桥——phase-2 X2 交付的 legacy 接缝,
 * 生产 bootstrap(`BugleApplication.bootstrapRoomDatabase` 后台线程)与测试
 * (`CharacterizationTestRule`)都直接静态调它,桥的生命周期 = 进程而非 Hilt 图;把它包成
 * @Provides 只会造出第二份可变状态入口,不改变任何调用点。待 Y3/Y4 翻转掉 legacy 调用面后,
 * 桥随之退役,更无需进图。
 *
 * **双实例注意(Y3 已收敛,登记于 y1-report/y3-report)**:本图提供的 [BugleDatabase] 是
 * **惰性单例**(首个注入点才 build),build() 不开库。Y1 时点的生产 opener 是 bootstrap 线程
 * `BugleDatabase.create` 造出的**另一**实例(对象不保留,裸句柄进 [LegacyDatabaseBridge])。
 * Y3 起 bootstrap 改从**本图取同一实例**再交棒(`MessagingCoreEntryPoint.bugleDatabase()`),
 * 引擎([queueEngine])注入的也是同一实例——单一实例、单一 open,双实例并存面消失。
 *
 * **Y3 追加:队列引擎装配**([queueEngine],ADR-0002 决定 2/3 的接线点):
 * 单例、构造即启动;[QueueEngineConfig.sendTimeoutMs] 按平台分档 clamp——API 34+ 的
 * shortService 窗口 ≤3 分钟不可续(ADR-0002 决定 3),硬超时取 **165s**(2min45s:3min 预算
 * 留出状态落库/FGS 收尾余量);API 26–33(dataSync 分档)无此约束,保持旧常量
 * [QueueEngineLimits.SEND_HARD_TIMEOUT_MS](5min,BugleGservicesKeys.java:50 移植)。
 */
@Module
@InstallIn(SingletonComponent::class)
object DataModule {

    @Provides
    @Singleton
    fun bugleDatabase(@ApplicationContext context: Context): BugleDatabase =
        BugleDatabase.create(
            context,
            // S11/T11.1:回执台账两表(v2→v3);v3→v4 = 会话 icon 存量 tile URI 回填
            // 真照片(见 MIGRATION_3_4 KDoc);v4→v5 = u9 消息分析侧表(纯 CREATE
            // TABLE,无回填)。测试自空库建表无需迁移。
            migrations = listOf(
                BugleDatabase.MIGRATION_2_3,
                BugleDatabase.MIGRATION_3_4,
                BugleDatabase.MIGRATION_4_5,
                BugleDatabase.MIGRATION_5_6,
                BugleDatabase.MIGRATION_6_7,
                BugleDatabase.MIGRATION_7_8,
            ),
        )

    @Provides
    @Singleton
    fun messagingDataStore(@ApplicationContext context: Context): MessagingDataStore =
        MessagingDataStore.create(context)

    /** hygiene T2.3:widget 绑定读点的域缝(实现即 [MessagingDataStore])。 */
    @Provides
    @Singleton
    fun conversationWidgetBindings(
        store: MessagingDataStore,
    ): dev.bipinnatus.messaging.core.domain.ConversationWidgetBindings = store

    /**
     * 队列引擎单例(ADR-0002 第 ② 层;Y3 发送链翻转的供给点)。依赖面与 y2-report §6.1
     * 接线清单一一对应;测试注入 testDispatcher 驱动的 scope 的形态见 SendQueueEngineTest。
     *
     * S6/C6 追加:
     *  - **送达报告偏好**([SettingsRepository] per-sub → [SmsSendRequest.deliveryReportRequired],
     *    旧 MmsUtils.isDeliveryReportRequired(subId) 读 BugleSubscriptionPrefs 的引擎对应物);
     *  - **DELIVERED 回执落点**(PlatformSmsTransport 的 sink → [DeliveryReportProcessor],
     *    双回写 telephony + bugle,ADR-0002 后果节"送达报告消费属引擎职责")。
     */

    /**
     * S11/T11.1:回执结算器(manifest 接收器路径的注入面;与引擎内实例同参同实现,
     * 状态守卫在 DB 条件更新上,双实例 = 双入口共用同一守卫)。生产限额 =
     * QueueEngineLimits 默认(引擎按 API 分档覆写的只有 sendTimeoutMs,结算面无涉)。
     */
    @Provides
    @Singleton
    fun sendSettler(
        @ApplicationContext context: Context,
        database: BugleDatabase,
        gateway: TelephonySmsGateway,
        sendFailureNotifier: SendFailureNotifier,
    ): SendSettler = SendSettler(
        database = database,
        gateway = gateway,
        retryCounter = SubscriptionRetryCounter(context.applicationContext),
        trigger = WorkManagerQueueTrigger(context.applicationContext),
        sendFailureNotifier = sendFailureNotifier,
        resendWindowMs = QueueEngineConfig().resendWindowMs,
        maxSendRetries = QueueEngineConfig().maxSendRetries,
        isEmergencyNumber = { number -> PhoneNumberUtils.isEmergencyNumber(number) },
    )

    /** S11/T11.1:送达报告处理器(manifest 接收器与运行期 sink 共用同一实现)。 */
    @Provides
    @Singleton
    fun deliveryReportProcessor(
        database: BugleDatabase,
        gateway: TelephonySmsGateway,
        sendFailureNotifier: SendFailureNotifier,
    ): DeliveryReportProcessor = DeliveryReportProcessor(
        database = database,
        gateway = gateway,
        sendFailureNotifier = sendFailureNotifier,
    )

    @Provides
    @Singleton
    fun sendQueueEngine(
        database: BugleDatabase,
        @ApplicationContext context: Context,
        gateway: TelephonySmsGateway,
        mms: MmsEngineChannels,
        sendFailureNotifier: SendFailureNotifier,
        settings: dev.bipinnatus.messaging.core.domain.SettingsRepository,
        // S11/T11.3:非默认短信应用 → 启动自愈把在途行一次性 FAILED(无排水路径的滞留清算)。
        defaultSmsAppGate: dev.bipinnatus.messaging.core.domain.DefaultSmsAppGate,
        // S11/T11.1:运行期回执 sink 与 manifest 接收器共用同一处理器(图内单例)。
        deliveryProcessor: DeliveryReportProcessor,
        rcsDelivery: dev.bipinnatus.messaging.core.data.rcs.RcsOutboundDelivery,
    ): SendQueueEngine {
        val appContext = context.applicationContext
        val sendTimeoutMs =
            if (Build.VERSION.SDK_INT >= 34) {
                SHORT_SERVICE_SEND_TIMEOUT_MS
            } else {
                QueueEngineLimits.SEND_HARD_TIMEOUT_MS
            }
        // S11/T11.1:回执台账(武装/结算/清扫)——manifest 接收器与引擎共用同一处理器;
        // 结算器与引擎内实例同参同实现(无状态,双实例 = 双入口共用 DB 守卫)。
        val receiptSettler = SendSettler(
            database = database,
            gateway = gateway,
            retryCounter = SubscriptionRetryCounter(appContext),
            trigger = WorkManagerQueueTrigger(appContext),
            sendFailureNotifier = sendFailureNotifier,
            resendWindowMs = QueueEngineConfig().resendWindowMs,
            maxSendRetries = QueueEngineConfig().maxSendRetries,
            isEmergencyNumber = { number -> PhoneNumberUtils.isEmergencyNumber(number) },
        )
        val receiptProcessor = SendReceiptProcessor(database, receiptSettler)
        return SendQueueEngine(
            database = database,
            gateway = gateway,
            transport = PlatformSmsTransport(
                appContext,
                deliveryReportSink = { uri, resultCode, subId, format ->
                    // onReceive 在主线程(ordered broadcast):双回写甩 IO 协程 fire-and-forget
                    // (旧链在 ActionService 工作线程落库同型;回执分派不等落库)。
                    deliveryReportScope.launch {
                        deliveryProcessor.process(uri, resultCode, subId, format)
                    }
                },
                // S11/T11.1:回执武装(持久化台账;manifest 接收器按它收齐结算)。
                registerExpectation = { uri, partsTotal ->
                    receiptProcessor.registerExpectation(uri, partsTotal)
                },
            ),
            fgsWindow = FgsWindowImpl(WindowSessions.forDevice(appContext)),
            notifier = QueueNotifierImpl(appContext),
            sendFailureNotifier = sendFailureNotifier,
            clock = SystemEngineClock,
            subscriptions = SubscriptionCatalog { activeSubscriptionIds(appContext) },
            retryCounter = SubscriptionRetryCounter(appContext),
            // V 评审分账:MMS 车道(发送+下载)重试账本独立于 SMS(键 buglesub_mms_retry,
            // X3 键清单已登记)——防任一车道成功 reset 清掉对方退避档位(跨车道互踩)。
            mmsRetryCounter = MmsRetryCounter(appContext),
            trigger = WorkManagerQueueTrigger(appContext),
            config = QueueEngineConfig(sendTimeoutMs = sendTimeoutMs),
            // 旧 ProcessSentMessageAction.java:254-268 的 PhoneNumberUtils.isEmergencyNumber
            // 对应物(平台静态,默认国家区);紧急收件人 → FAILED_EMERGENCY_NUMBER 终态。
            isEmergencyNumber = { number -> PhoneNumberUtils.isEmergencyNumber(number) },
            // S11/T11.1:自愈前死台账清扫(manifest 回执台账滞留面)。
            sweepDeadReceipts = { receiptProcessor.sweepDead() },
            // S11/T11.3:非默认短信应用的在途清算门。
            defaultSmsAppGate = defaultSmsAppGate,
            // S6/C6:每卡送达报告偏好(SmsSendRequest.deliveryReportRequired 的供给源)。
            // 引擎消费协程在 Dispatchers.IO 调用,BuglePrefs 同步读经 runBlocking 桥接与旧
            // 发送链的同步读同语义(主线程不触达;per-sub 语义 =
            // LegacySettingsRepositoryImpl.getSubscriptionSettings.deliveryReports 同款读取)。
            deliveryReportsSource = { subId ->
                runBlocking { settings.getSubscriptionSettings(subId).deliveryReports }
            },
            // Z2(phase-4):MMS 发送/下载车道(协议守卫解封 SMS|MMS;healDownloading
            // 随 QueueEngineConfig 默认解冻)。
            mms = mms,
            // u12/04:RCS 发送车道(协议 3 的行;投递成功即 COMPLETE,否则唯一一次回落)。
            rcsDelivery = rcsDelivery,
        ).also { engine ->
            // S11/T11.2:无线电恢复扳机两腿(进程内蜂窝回调即时 + WM 周期兜底;回程钩子
            // 在 QueueEngineAccess.hookPokeWorker 挂 engine::pokeRecoverable,引擎侧
            // 自守卫空转)。注册在引擎装配处 = 进程生命周期单次。
            dev.bipinnatus.messaging.core.data.queue.RadioRecoveryMonitor(appContext)
                .start { engine.pokeRecoverable() }
            dev.bipinnatus.messaging.core.data.queue.RadioRecoveryWorker.ensurePeriodic(appContext)
        }
    }

    /** domain 面绑定(同一单例;src 与消费方依赖 [QueueEngine] 接口)。 */
    @Provides
    @Singleton
    fun queueEngine(impl: SendQueueEngine): QueueEngine = impl

    /**
     * telephony SMS 网关(X3;无状态可共享)。Y4 起引擎与接收用例共享同一单例
     * (原为 sendQueueEngine 内联构造,抽出为图内绑定以避免第二实例)。
     */
    @Provides
    @Singleton
    fun telephonySmsGateway(@ApplicationContext context: Context): TelephonySmsGateway =
        TelephonySmsGatewayImpl(context)

    /**
     * 同步引擎单例(S6/C2 接线点;X4/X3 期为"备胎不接线",C3 起改道生产调用面)。
     * 时钟 = UTC 墙钟(System.currentTimeMillis() 同一参照系,旧 SyncMessagesAction 的
     * now 派生);编排器工厂注入 SIM 国别源(号码规范化照旧 getCanonicalBySimLocale 的
     * SIM 优先语义,PhoneUtils.java:493-495;缺权限/无订阅 → null → 系统 locale 回退)。
     * S6/C5:编排器工厂注入参与者刷新钩子 —— **C2 登记差异 1 闭合**(sync 链创建参与者时
     * 的内联联系人刷新,旧 BugleDatabaseOperations.java:1599-1602,与接收链同一实现)。
     */
    @Provides
    @Singleton
    fun syncService(
        @ApplicationContext context: Context,
        gateway: TelephonySmsGateway,
        database: BugleDatabase,
        dataStore: MessagingDataStore,
        refresher: ParticipantRefresher,
    ): SyncService {
        val clock: java.time.Clock = java.time.Clock.systemUTC()
        return RoomSyncService(
            gateway = gateway,
            database = database,
            dataStore = dataStore,
            clock = clock,
            orchestratorFactory = { gw ->
                SyncConversationOrchestrator(
                    database = database,
                    gateway = gw,
                    simCountryForSub = simCountryForSub(context),
                    participantInitializer = refresher::refreshParticipant,
                )
            },
        )
    }

    /**
     * 参与者批量刷新服务单例(S6/C5):行级刷新器与接收/同步编排器共享同一实例(单一
     * 刷新实现);消费方 = ParticipantRefreshAccess(receiver/DataModelImpl 接线点)。
     */
    @Provides
    @Singleton
    fun participantRefreshService(
        @ApplicationContext context: Context,
        database: BugleDatabase,
        dataStore: MessagingDataStore,
        gateway: TelephonySmsGateway,
        refresher: ParticipantRefresher,
    ): ParticipantRefreshService = ParticipantRefreshService(
        context = context,
        database = database,
        dataStore = dataStore,
        refresher = refresher,
        gateway = gateway,
    )

    /**
     * 行级参与者刷新器单例(S6 评审修正:syncService 与 participantRefreshService 共享同一
     * 实例——刷新服务 KDoc 的"单一刷新实现"承诺自此成立)。
     */
    @Provides
    @Singleton
    fun participantRefresher(@ApplicationContext context: Context): ParticipantRefresher {
        val subscriptionInfoForSub = { subId: Int ->
            try {
                context.getSystemService(SubscriptionManager::class.java)
                    ?.getActiveSubscriptionInfo(subId)
            } catch (_: SecurityException) {
                null
            }
        }
        return ParticipantRefresher(
            context = context,
            codec = SyncPhoneCodec(
                simCountryForSub = { subId ->
                    subscriptionInfoForSub(subId)?.countryIso
                        ?.uppercase()?.takeIf { it.isNotEmpty() }
                },
                defaultSmsSubscriptionId = { SmsManager.getDefaultSmsSubscriptionId() },
            ),
            subscriptionInfoForSub = subscriptionInfoForSub,
        )
    }

    /** SIM 国别源(编排器号码规范化用;缺权限/无订阅 → null → 系统 locale 回退)。
     *  订阅查询按有效订阅归一(默认订阅 -1 → 系统 SMS 默认;legacy PhoneUtils.get 语义)。 */
    private fun simCountryForSub(context: Context): (Int) -> String? = { subId ->
        try {
            val effective = if (subId == -1) SmsManager.getDefaultSmsSubscriptionId() else subId
            context.getSystemService(SubscriptionManager::class.java)
                ?.getActiveSubscriptionInfo(effective)
                ?.countryIso
                ?.uppercase()
                ?.takeIf { it.isNotEmpty() }
        } catch (_: SecurityException) {
            null
        }
    }

    /**
     * SMS 接收入库用例(Y4 接收链翻转的供给点,ReceiveSmsAccess 经 EntryPoint 取用)。
     * S6/C4 起落库事务自持(编排器 + Room):编排器工厂注入刷新钩子(SubscriptionInfo/
     * CP2,S6/C4 闭合 C2 登记差异 1 的接收侧);[LegacySmsReceiveOperations] 的绑定在 :app
     * 侧(通知/toast 残余面)。
     *
     * u9:门禁分析器(:core:analysis 的图绑定,经 SingletonComponent 聚合取用)与
     * per-sub 开关投影在此接线——投影**窄读 DataStore 键**(SubscriptionDataStore,
     * 理由见函数体注释),不经 SettingsRepository 全量装配。
     */
    @Provides
    @Singleton
    fun receiveSmsUseCase(
        @ApplicationContext context: Context,
        database: BugleDatabase,
        gateway: TelephonySmsGateway,
        legacy: LegacySmsReceiveOperations,
        analyzer: dev.bipinnatus.messaging.core.domain.SmsContentAnalyzer,
        interceptRules: dev.bipinnatus.messaging.core.domain.InterceptRulesSource,
    ): ReceiveSmsUseCase = ReceiveSmsUseCase(
        context = context,
        database = database,
        gateway = gateway,
        legacy = legacy,
        analyzer = analyzer,
        interceptRules = interceptRules,
        // u9 审查窄化(rev.1):直读 DataStore 键(经 SubscriptionDataStore,进程内
        // 首读后缓存),不走 SettingsRepository.getSubscriptionSettings 全量装配——
        // 后者每读携带 MmsConfig(carrier 配置读)+ PhoneUtils 副面,接收线程不该
        // 重复触碰(票面 §1「不得在接收线程做磁盘 IO」的窄化落实;开关语义同源
        // 同键 buglesub_spam_filter,默认 true)。
        spamFilterEnabled = { subId ->
            dev.bipinnatus.messaging.core.data.datastore.SubscriptionDataStore
                .create(context, subId).getSpamFilter(true)
        },
        orchestratorFactory = receiveOrchestratorFactory(context, database),
    )

    /**
     * u10:拦截规则缓存(门禁/分析器的 O(1) 同步读快照;装配即启动三流收集)。
     * [InterceptRulesSource][dev.bipinnatus.messaging.core.domain.InterceptRulesSource]
     * 与写面仓库同键同库,缓存刷新经 Room 失效链自动完成。
     */
    @Provides
    @Singleton
    fun interceptRulesCache(
        database: BugleDatabase,
    ): dev.bipinnatus.messaging.core.domain.InterceptRulesSource =
        dev.bipinnatus.messaging.core.data.InterceptRulesCache(database.interceptRuleDao())

    /** u11:自适应模型字节持久化(filesDir;失败语义见域契约 KDoc)。 */
    @Provides
    @Singleton
    fun adaptiveModelStore(
        @ApplicationContext context: Context,
    ): dev.bipinnatus.messaging.core.domain.AdaptiveModelStore =
        dev.bipinnatus.messaging.core.data.AdaptiveModelStoreImpl(context)

    @Provides
    @Singleton
    fun interceptRuleRepository(
        database: BugleDatabase,
    ): dev.bipinnatus.messaging.core.domain.InterceptRuleRepository =
        dev.bipinnatus.messaging.core.data.InterceptRuleRepositoryImpl(database.interceptRuleDao())

    /**
     * u9 T4:垃圾箱仓库(读源/翻案/删除)。orchestrator 经 receiveOrchestratorFactory
     * 造(低频用户操作,翻案路径不吃 get-or-create 缓存);删除腿复用
     * [MessageRepository][dev.bipinnatus.messaging.core.domain.MessageRepository]
     * 的完整删除语义。
     */
    @Provides
    @Singleton
    fun spamboxRepository(
        @ApplicationContext context: Context,
        database: BugleDatabase,
        gateway: TelephonySmsGateway,
        messageRepository: dev.bipinnatus.messaging.core.domain.MessageRepository,
        notifier: dev.bipinnatus.messaging.core.domain.MessagingNotifier,
        feedbackTrainer: dev.bipinnatus.messaging.core.domain.SpamFeedbackTrainer,
    ): dev.bipinnatus.messaging.core.domain.SpamboxRepository =
        dev.bipinnatus.messaging.core.data.RoomSpamboxRepository(
            database = database,
            analysisDao = database.analysisDao(),
            messageRepository = messageRepository,
            orchestrator = receiveOrchestratorFactory(context, database)(gateway),
            interceptRuleDao = database.interceptRuleDao(),
            notifier = notifier,
            feedbackTrainer = feedbackTrainer,
        )

    /**
     * MMS 下载成功的最终落行承接者(S6/C4):消费方 = :app 的 LegacyMmsOperationsImpl
     * (telephony/通知面留在 :app,落库半边在此)。
     */
    @Provides
    @Singleton
    fun mmsReceiveFinalizer(
        @ApplicationContext context: Context,
        database: BugleDatabase,
        gateway: TelephonySmsGateway,
    ): MmsReceiveFinalizer = MmsReceiveFinalizer(
        context = context,
        database = database,
        gateway = gateway,
        orchestratorFactory = receiveOrchestratorFactory(context, database),
    )

    /**
     * MMS 占位行/失败收尾的落库半边(S12;消费方 = ReceiveMmsUseCase + MmsEngineChannels,
     * :app 适配器只余 telephony/媒体/UI 面)。
     */
    @Provides
    @Singleton
    fun mmsPlaceholderWriter(
        @ApplicationContext context: Context,
        database: BugleDatabase,
        gateway: TelephonySmsGateway,
    ): MmsPlaceholderWriter = MmsPlaceholderWriter(
        context = context,
        database = database,
        gateway = gateway,
        orchestratorFactory = receiveOrchestratorFactory(context, database),
    )

    /**
     * 接收链编排器工厂(每次接收/落行新建一个;刷新钩子 = [ParticipantRefresher])。
     * SIM 国别源与 [syncService] 的编排器工厂同款(号码规范化 SIM 优先语义)。
     */
    private fun receiveOrchestratorFactory(
        context: Context,
        database: BugleDatabase,
    ): (TelephonySmsGateway) -> SyncConversationOrchestrator {
        val refresher = participantRefresher(context)
        return { gw ->
            SyncConversationOrchestrator(
                database = database,
                gateway = gw,
                simCountryForSub = subscriptionCountrySource(context),
                participantInitializer = refresher::refreshParticipant,
            )
        }
    }

    /** 订阅 → 订阅国别源(号码规范化订阅优先语义;sync/接收/发送链同一实现)。 */
    private fun subscriptionCountrySource(context: Context): (Int) -> String? = { subId ->
        try {
            context.getSystemService(SubscriptionManager::class.java)
                ?.getActiveSubscriptionInfo(subId)
                ?.countryIso
                ?.uppercase()
                ?.takeIf { it.isNotEmpty() }
        } catch (_: SecurityException) {
            null
        }
    }

    /**
     * 写路径编排器(S9/T3.1+T3.2:会话创建/消息生命周期的 Room 事务直写机械;单例——
     * 发送链旧无 ThreadInfoCache 缓存,单例缓存与库一致仅性能面)。
     */
    @Provides
    @Singleton
    fun messagingWriteOps(
        @ApplicationContext context: Context,
        database: BugleDatabase,
        gateway: TelephonySmsGateway,
        refresher: ParticipantRefresher,
        // S11/T11.3:非默认短信应用禁发门(:app 绑定 PhoneUtils;默认应用身份变更由
        // 各入口现查,无缓存)。
        defaultSmsAppGate: dev.bipinnatus.messaging.core.domain.DefaultSmsAppGate,
        // S11/T11.5:sync 导入腿的通知合流重建(批量导入每行一调 → 尾部窗口单次)。
        notificationRefresher: dev.bipinnatus.messaging.core.data.NotificationRefresher,
    ): SyncConversationOrchestrator = SyncConversationOrchestrator(
        database = database,
        gateway = gateway,
        simCountryForSub = subscriptionCountrySource(context),
        participantInitializer = refresher::refreshParticipant,
        normalizedSelfNumbers = refresher::normalizedSelfNumbers,
        onNewMessageInserted = { timestamp ->
            SyncAccess.onNewMessageInserted(context, timestamp)
            // S11/T11.5:导入落库 → 合流通知重建(接收单条的即时刷新在 ReceiveSmsUseCase;
            // 本面兜 sync 批量导入,尾部窗口合并为单次静默 rebuild)。
            notificationRefresher.schedule()
        },
        deleteOrphanAttachments = { uris ->
            // 旧 MessagePartData.destroySync(:333-339):scratch 附件文件 contentResolver 删。
            uris.forEach { uri ->
                runCatching {
                    context.contentResolver.delete(android.net.Uri.parse(uri), null, null)
                }
            }
        },
        isSecondaryUser = {
            try {
                context.getSystemService(UserManager::class.java)?.isSystemUser == false
            } catch (_: Exception) {
                false
            }
        },
        defaultSmsAppGate = defaultSmsAppGate,
    )

    /**
     * 会话仓库(U1 列表读 + S12 列表写族直写的供给点;:feature:conversationlist 的
     * ViewModel 经 Hilt 注入此单例)。写路径(归档/删除/已读/聚焦/拉黑)全经编排器
     * Room 直写 + telephony 网关 + 通知器——legacy 委托缝 LegacyConversationOperations
     * 退役(ADR-0001 绞杀收官面);聚焦/toast 的 :app UI 写腿经 ConversationFocusWrites /
     * DestinationBlockedToasts 绑定(S14/T14.5 拆缝后各归其位)。
     */
    @Provides
    @Singleton
    fun conversationRepository(
        database: BugleDatabase,
        activeSubscriptions: dev.bipinnatus.messaging.core.data.subscription.ActiveSubscriptionsSource,
        ops: SyncConversationOrchestrator,
        gateway: TelephonySmsGateway,
        notifier: dev.bipinnatus.messaging.core.domain.MessagingNotifier,
        focusWrites: ConversationFocusWrites,
        destinationBlockedToasts: DestinationBlockedToasts,
    ): ConversationRepository = RoomConversationRepository(
        database = database,
        activeSubscriptions = activeSubscriptions,
        ops = ops,
        gateway = gateway,
        notifier = notifier,
        focusWrites = focusWrites,
        destinationBlockedToasts = destinationBlockedToasts,
    )

    /** D1:调试检查器 DAO(仅调试工具消费)。 */
    @Provides
    @Singleton
    fun debugDao(
        database: BugleDatabase,
    ): dev.bipinnatus.messaging.core.data.dao.DebugDao = database.debugDao()

    /** S12:会话域核心 DAO(:app 设置 hub 的 self 行查询消费)。 */
    @Provides
    @Singleton
    fun conversationDao(
        database: BugleDatabase,
    ): dev.bipinnatus.messaging.core.data.dao.ConversationDao = database.conversationDao()

    /** S4:通知查询 DAO(消息/失败通知数据面)。 */
    @Provides
    @Singleton
    fun notificationDao(
        database: BugleDatabase,
    ): dev.bipinnatus.messaging.core.data.dao.NotificationDao = database.notificationDao()

    /** S2/U3:联系人选人仓库(ContactsContract 直查,公共 API 非 legacy 耦合)。 */
    @Provides
    @Singleton
    fun contactRepository(
        impl: dev.bipinnatus.messaging.core.data.contacts.ContactsContractContactRepository,
    ): dev.bipinnatus.messaging.core.domain.ContactRepository = impl

    /** U7:搜索域 DAO(复合搜索行集的窗口化分页源;BugleDatabase 同款惰性装配追加)。 */
    @Provides
    @Singleton
    fun searchDao(
        database: BugleDatabase,
    ): dev.bipinnatus.messaging.core.data.dao.SearchDao = database.searchDao()

    /** U7:复合搜索仓库(:feature:search 的 ViewModel 经 Hilt 注入此单例)。 */
    @Provides
    @Singleton
    fun searchRepository(
        dao: dev.bipinnatus.messaging.core.data.dao.SearchDao,
    ): dev.bipinnatus.messaging.core.domain.SearchRepository = RoomSearchRepository(dao)

    /** B1:SIM 选择器活动性过滤源(telephony 实现,缺权限安全回退空集)。 */
    @Provides
    @Singleton
    fun activeSubscriptionsSource(
        impl: dev.bipinnatus.messaging.core.data.subscription.TelephonyActiveSubscriptionsSource,
    ): dev.bipinnatus.messaging.core.data.subscription.ActiveSubscriptionsSource = impl

    /**
     * 消息仓库(U2,phase-5 会话页发送/草稿的供给点)。S9/T3.2+T3.3 起五方法全部核心
     * 直写(SyncConversationOrchestrator;legacy 委托缝 LegacyMessagingOperations 删除)。
     */
    @Provides
    @Singleton
    fun messageRepository(
        @ApplicationContext context: Context,
        ops: SyncConversationOrchestrator,
        notifier: dev.bipinnatus.messaging.core.domain.MessagingNotifier,
        // C1 扳机缝重塑:非默认短信应用门改走 S11/T11.3 领域门(:app 绑定 PhoneUtils 现查,
        // 与 ReceiveOpsDirect 同源);原 inline Telephony.Sms.getDefaultSmsPackage 比较删除
        // ——扳机面上的门卫机制自此单源。
        defaultSmsAppGate: dev.bipinnatus.messaging.core.domain.DefaultSmsAppGate,
        // u12/04:出向 RCS 入口(不许走 RCS 时由既有 SMS 路径接管)。
        rcsSendCoordinator: dev.bipinnatus.messaging.core.data.rcs.RcsSendCoordinator,
    ): dev.bipinnatus.messaging.core.domain.MessageRepository = RoomMessageRepository(
        ops,
        notifier,
        queuePoke = { subId ->
            // 旧 queueActions 的默认短信应用门(与扳机同位,QueueEngineAccess KDoc)。
            if (defaultSmsAppGate.isDefaultSmsApp()) {
                QueueEngineAccess.pokeSendAndDownload(context, subId)
            }
        },
        rcsSendCoordinator = rcsSendCoordinator,
    )

    /** telephony mms 表镜像网关(Z2;无状态可共享,引擎通道与接收用例共用)。 */
    @Provides
    @Singleton
    fun mmsTelephonyGateway(@ApplicationContext context: Context): MmsTelephonyGateway =
        MmsTelephonyGatewayImpl(context)

    /**
     * 引擎 MMS 通道(Z2,phase-4 发送/下载翻转的协议层):PDU 门面/传输选择器/MMS 配置
     * 库为 MmsProtocolModule(:core:mms-protocol)装配的同一 Hilt 单例;[PduPersisterBridge]
     * 经 @BindsOptionalOf 由 :app 提供真绑定(缺省 null = persist 空转,Z1 的安全行为)。
     */
    @Provides
    @Singleton
    fun mmsEngineChannels(
        @ApplicationContext context: Context,
        database: BugleDatabase,
        pduFacade: PduFacade,
        transport: MmsTransport,
        config: MmsConfigStore,
        mmsGateway: MmsTelephonyGateway,
        legacy: LegacyMmsOperations,
        placeholderWriter: MmsPlaceholderWriter,
    ): MmsEngineChannels = MmsEngineChannels(
        context = context,
        pduFacade = pduFacade,
        transport = transport,
        config = config,
        mmsGateway = mmsGateway,
        legacy = legacy,
        placeholderWriter = placeholderWriter,
        dao = database.queueDao(),
    )

    /**
     * MMS 接收入库用例(Z2 接收翻转的供给点,ReceiveMmsAccess 经 EntryPoint 取用)。
     * [LegacyMmsOperations] 的绑定在 :app 侧(占位行事务/最终落行只能从 :app 触达,
     * 过渡态、Phase 5 随 DB 写路径统一撤除)。
     */
    @Provides
    @Singleton
    fun receiveMmsUseCase(
        @ApplicationContext context: Context,
        pduFacade: PduFacade,
        channels: MmsEngineChannels,
        config: MmsConfigStore,
        mmsGateway: MmsTelephonyGateway,
        legacy: LegacyMmsOperations,
        placeholderWriter: MmsPlaceholderWriter,
    ): ReceiveMmsUseCase = ReceiveMmsUseCase(
        context = context,
        pduFacade = pduFacade,
        channels = channels,
        config = config,
        mmsGateway = mmsGateway,
        legacy = legacy,
        placeholderWriter = placeholderWriter,
        clock = SystemEngineClock,
    )

    /**
     * u12/03:入向 RCS 事件泵(Provider 回调 → 落库 → ack)。bootstrap 经
     * [RcsInboundAccess.wireAtStartup] 起动;ack 由泵在事务提交后发出。
     */
    @Provides
    @Singleton
    fun rcsEventProcessor(
        @ApplicationContext context: Context,
        database: BugleDatabase,
        writeOps: dev.bipinnatus.messaging.core.data.sync.SyncConversationOrchestrator,
        gateway: dev.bipinnatus.messaging.core.domain.TelephonySmsGateway,
        notificationRefresher: dev.bipinnatus.messaging.core.data.NotificationRefresher,
    ): RcsEventProcessor = RoomRcsEventProcessor(
        context = context,
        database = database,
        orchestrator = writeOps,
        gateway = gateway,
        onNewMessageInserted = { timestamp ->
            SyncAccess.onNewMessageInserted(context, timestamp)
            notificationRefresher.schedule()
        },
    )

    @Provides
    @Singleton
    @RcsInboundScope
    fun rcsInboundScope(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Provides
    @Singleton
    fun rcsInboundPump(
        rcsClient: dev.bipinnatus.messaging.core.domain.RcsClient,
        processor: RcsEventProcessor,
        statusHandler: dev.bipinnatus.messaging.core.data.rcs.RcsStatusHandler,
        @RcsInboundScope scope: CoroutineScope,
    ): RcsInboundPump = RcsInboundPump(rcsClient, processor, scope, statusHandler)

    /**
     * 活动订阅目录(引擎就绪判定的数据源,ADR-0002 Phase 3 确认 1 的黑洞修正):旧
     * PhoneUtils.getActiveSubscriptionInfoList 同源(PhoneUtils.java:662-668)。权限缺失或
     * 订阅未就绪 → 空集(引擎按"订阅无效"处理:不调度、行留队)。
     */
    private fun activeSubscriptionIds(context: Context): Set<Int> = try {
        val manager = context.getSystemService(SubscriptionManager::class.java)
        manager?.activeSubscriptionInfoList
            ?.mapNotNull { info -> info?.subscriptionId?.takeIf { it >= 0 } }
            ?.toSet()
            ?: emptySet()
    } catch (e: SecurityException) {
        Log.w("DataModule", "activeSubscriptionIds denied; engine treats all subs invalid", e)
        emptySet()
    }

    /**
     * 送达报告回执的处理 scope(S6/C6):接收器 onReceive 在主线程,双回写甩本 scope 的
     * IO 协程 fire-and-forget(SupervisorJob:单份回执处理失败不连坐后续回执)。
     */
    private val deliveryReportScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** API 34+ 的发送硬超时:shortService 3 分钟预算内的 clamp 档(见类 KDoc)。 */
    private const val SHORT_SERVICE_SEND_TIMEOUT_MS: Long = 165_000L
}
