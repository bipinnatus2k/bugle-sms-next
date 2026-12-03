package com.android.messaging.datamodel.action

import android.telephony.SubscriptionManager
import com.android.messaging.CharacterizationTestRule
import com.android.messaging.datamodel.LegacyConversationUiBridgeImpl
import com.android.messaging.datamodel.LegacySmsReceiveOperationsImpl
import com.android.messaging.datamodel.MessagingNotifierImpl
import dev.bipinnatus.messaging.core.data.TelephonySmsGatewayImpl
import dev.bipinnatus.messaging.core.data.di.ConversationSelfIdNotifierAccess
import dev.bipinnatus.messaging.core.data.di.ConversationUiReadAccess
import dev.bipinnatus.messaging.core.data.di.ReceiveSmsAccess
import dev.bipinnatus.messaging.core.data.participant.ParticipantRefresher
import dev.bipinnatus.messaging.core.data.receive.ReceiveSmsUseCase
import dev.bipinnatus.messaging.core.data.sync.SyncConversationOrchestrator
import dev.bipinnatus.messaging.core.data.sync.SyncPhoneCodec
import kotlinx.coroutines.asCoroutineDispatcher

/**
 * Y4 test harness (S6/C4-adapted): installs the REAL receive chain into
 * [ReceiveSmsAccess.testOverride] — the self-sustained [ReceiveSmsUseCase] (Room transaction
 * over the characterization rule's own bridged bugle_db + real ContentResolver gateway +
 * SubscriptionInfo/CP2 participant refresh), with the real :app UI remnants
 * ([LegacySmsReceiveOperationsImpl] notifications/toast + [LegacyConversationUiBridgeImpl]
 * DataModel focus reads / UIIntents broadcast). Robolectric tests run without Hilt
 * (CharacterizationTestApplication), hence the override seams (same discipline as
 * [QueueEngineTestHarness] for the engine).
 *
 * No fakes on this path: the flipped ReceiveSmsMessageAction must drive the exact production
 * objects, so the referee (ReceiveSmsMessageActionCharacterizationTest) keeps asserting the
 * W1c end states unchanged.
 *
 * Every test MUST clear in finally / @After: [clear] uninstalls all overrides (ReceiveSmsAccess,
 * ConversationUiReadAccess and ConversationSelfIdNotifierAccess fast-fail when neither override
 * nor Hilt graph is present, so a stale override would mask a broken seam in another test class).
 */
object ReceiveSmsTestHarness {

    @JvmStatic
    fun install(rule: CharacterizationTestRule) {
        val context = rule.getApplicationContext()
        val gateway = TelephonySmsGatewayImpl(context)
        // 接收链编排器工厂(S6/C4):SIM 国别/订阅信息源 = SubscriptionManager(与生产
        // DataModule.receiveOrchestratorFactory 同构);刷新钩子 = ParticipantRefresher。
        val simCountryForSub = { subId: Int ->
            try {
                context.getSystemService(SubscriptionManager::class.java)
                    ?.getActiveSubscriptionInfo(subId)?.countryIso?.uppercase()
                    ?.takeIf { it.isNotEmpty() }
            } catch (_: SecurityException) {
                null
            }
        }
        val subscriptionInfoForSub = { subId: Int ->
            try {
                context.getSystemService(SubscriptionManager::class.java)
                    ?.getActiveSubscriptionInfo(subId)
            } catch (_: SecurityException) {
                null
            }
        }
        val uiBridge = LegacyConversationUiBridgeImpl()
        val sequencedNotifier = newSequencedNotifier(rule, uiBridge)
        installedNotifier = sequencedNotifier
        val refresher = ParticipantRefresher(
            context = context,
            codec = SyncPhoneCodec(
                simCountryForSub = simCountryForSub,
                defaultSmsSubscriptionId = {
                    android.telephony.SmsManager.getDefaultSmsSubscriptionId()
                },
            ),
            subscriptionInfoForSub = subscriptionInfoForSub,
        )
        // u9-u11:门禁分析器 = 生产同一装配面(装配细节见 [productionAnalyzer]),
        // 规则源 = 同一缓存实例(分析器内部消费 + 门禁 sender 白黑共用,快照一致)。
        val rulesCache = dev.bipinnatus.messaging.core.data.InterceptRulesCache(
            rule.getRoomDatabase().interceptRuleDao(),
        )
        ReceiveSmsAccess.testOverride = ReceiveSmsUseCase(
            context = context,
            database = rule.getRoomDatabase(),
            gateway = gateway,
            legacy = LegacySmsReceiveOperationsImpl(sequencedNotifier),
            analyzer = productionAnalyzer(rulesCache),
            // u10:发件人规则 = 生产同一装配面(真缓存,空表启动——特征测试喂 NEUTRAL)。
            interceptRules = rulesCache,
            spamFilterEnabled = { true },
            orchestratorFactory = { gw ->
                SyncConversationOrchestrator(
                    database = rule.getRoomDatabase(),
                    gateway = gw,
                    simCountryForSub = simCountryForSub,
                    participantInitializer = refresher::refreshParticipant,
                )
            },
        )
        ConversationUiReadAccess.testOverride = uiBridge
        ConversationSelfIdNotifierAccess.testOverride = uiBridge
        // S13③:UIIntents.get() 改 EntryPoint 直取(无 Hilt 沙箱快速失败)——CLASS_0 分支
        // (SmsReceiver.deliverSmsMessages → launchClassZeroActivity)经此缝,注入真实实现
        // (构造零依赖;clear() 复位)。
        com.android.messaging.ui.UIIntents.testOverride =
            com.android.messaging.ui.UIIntentsImpl()
    }

    /**
     * u9-u11 门禁分析器 = 生产同一装配面(AnalysisModule @Provides 同构:真规则包,
     * 特征测试喂真垃圾/验证码正文驱动判定,不用替身;per-sub 开关在 use case 侧)。
     * u11:自适应模型 = 真模型 + 内存空 store——未达训练门槛 score 恒 null,特征
     * 测试零行为差(训练/晋升面由 :core:analysis 与 :core:data 单测覆盖)。
     */
    private fun productionAnalyzer(
        rulesCache: dev.bipinnatus.messaging.core.data.InterceptRulesCache,
    ): dev.bipinnatus.messaging.core.domain.SmsContentAnalyzer =
        dev.bipinnatus.messaging.core.analysis.AnalysisModule.smsContentAnalyzer(
            rulesCache,
            dev.bipinnatus.messaging.core.analysis.AdaptiveSpamModel(
                object : dev.bipinnatus.messaging.core.domain.AdaptiveModelStore {
                    override fun load(): ByteArray? = null
                    override fun save(bytes: ByteArray) = Unit
                },
            ),
        )

    /**
     * 通知腿构造(u9 提取成法:install 的 LongMethod 预算)。S13② 重锚 + S13③ 注入位
     * 换型:通知腿直呼 MessagingNotifier——legacy 转发壳(BugleNotifications
     * .setModernNotifier 注入位)随壳消亡,注入位改为 harness 每 install 新建
     * SequencedModernNotifier(MessagingNotifierImpl,MessagingNotifierImplTest:52 同款
     * 构造:app context + 当前测试 rule 的 Room 库 NotificationDao + ConversationUiReads
     * = 本 harness 的 uiBridge,焦点态读 ConversationFocusState)并传入被测缝
     * (LegacySmsReceiveOperationsImpl 的构造注入)。包装 = 顺序化执行器承载(见 clear
     * 的排空注)。**每 install 必须新建**——rule 的 Room 库每测试关闭重建,复用上一测试
     * 的 notifier 会把通知腿绑到已闭库(dao 读被 guarded 吞掉 = 静默无通知,
     * 2026-10-30 mustFix 复审实测语义)。
     */
    private fun newSequencedNotifier(
        rule: CharacterizationTestRule,
        uiBridge: LegacyConversationUiBridgeImpl,
    ): SequencedModernNotifier = SequencedModernNotifier(
        MessagingNotifierImpl(
            rule.getApplicationContext(),
            rule.getRoomDatabase().notificationDao(),
            uiBridge,
        ),
        notifierExecutor.asCoroutineDispatcher(),
    )

    /**
     * S13②:通知注入位 = 本对象(harness 每 install 新建/持有 notifier,clear() 排空后
     * 置 null);var 而非 lazy 单例——rule 的 Room 库每测试关闭重建,跨测试复用会静默失效
     * (旧 BugleNotifications.setModernNotifier 注入位同款 per-test 新建/复位形态)。
     */
    @Volatile
    private var installedNotifier: SequencedModernNotifier? = null

    /** 现代通知腿的顺序化执行器(install 建,clear 排空后弃用;见 [clear] 注)。 */
    private val notifierExecutor =
        java.util.concurrent.Executors.newSingleThreadExecutor {
            Thread(it, "receive-test-modern-notifier")
        }

    /**
     * S13② 重锚的异步腿顺序化包装:LegacyNotifierBridge 对现代通知面是 fire-and-forget
     * GlobalScope(Dispatchers.IO)(MessagingNotifierImpl.kt:457-479),UPDATE_ALL 还会
     * 消息/失败**两腿并发**。特征测试只等待消息腿的可见产出,失败腿可能在
     * CharacterizationTestRule.tearDown 关池后仍触库("connection pool has been closed"
     * 经 GlobalScope 落为 uncaught,毒化下一个 runTest 测试 = UncaughtExceptionsBeforeTest,
     * 2026-10-27 全模块实测)。把所有腿收进单线程顺序执行器,clear() 排空后再拆库;
     * 另兜 try/catch:launch→入队间隙的残腿(排空观测不到)失败时不再落 uncaught。
     */
    private class SequencedModernNotifier(
        private val inner: dev.bipinnatus.messaging.core.domain.MessagingNotifier,
        private val notifierDispatcher: kotlinx.coroutines.CoroutineDispatcher,
    ) : dev.bipinnatus.messaging.core.domain.MessagingNotifier {
        override suspend fun updateMessages(silent: Boolean, conversationId: String?) =
            guarded { inner.updateMessages(silent, conversationId) }

        override suspend fun updateErrors(silent: Boolean) =
            guarded { inner.updateErrors(silent) }

        override suspend fun refreshAfterMarkRead(conversationId: String) =
            guarded { inner.refreshAfterMarkRead(conversationId) }

        override suspend fun refreshAfterMarkAllSeen() =
            guarded { inner.refreshAfterMarkAllSeen() }

        override suspend fun deleteConversationChannel(conversationId: String) =
            guarded { inner.deleteConversationChannel(conversationId) }

        /** 拆库后残腿(池已闭)在此吞掉——测试通知面失败由各测试的可见断言裁判,不落 uncaught。 */
        private suspend fun <T> guarded(block: suspend () -> T): T =
            try {
                kotlinx.coroutines.withContext(notifierDispatcher) { block() }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                @Suppress("UNCHECKED_CAST")
                null as T
            }
    }

    @JvmStatic
    fun clear() {
        ReceiveSmsAccess.testOverride = null
        ConversationUiReadAccess.testOverride = null
        ConversationSelfIdNotifierAccess.testOverride = null
        // 排空:等所有在飞通知腿(消息 + 失败两腿)跑完再拆注入,消除"测试结束仍在触库"
        // 的残腿窗口(10s 上限,超时按 infra 故障大声失败)。
        try {
            notifierExecutor.submit { }.get(10, java.util.concurrent.TimeUnit.SECONDS)
        } finally {
            // S13③:旧 BugleNotifications.setModernNotifier(null) 复位随壳消亡;注入位 =
            // 每 install 新建的 installedNotifier(排空后置 null 拆注入,防下一测试误用
            // 已闭库 notifier——同旧注入位 finally 复位纪律)。
            com.android.messaging.ui.UIIntents.testOverride = null
            installedNotifier = null
        }
    }
}
