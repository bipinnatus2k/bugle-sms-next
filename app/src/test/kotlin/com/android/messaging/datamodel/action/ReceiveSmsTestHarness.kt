package com.android.messaging.datamodel.action

import android.telephony.SubscriptionManager
import com.android.messaging.CharacterizationTestRule
import com.android.messaging.datamodel.BugleNotifications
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
        ReceiveSmsAccess.testOverride = ReceiveSmsUseCase(
            context = context,
            database = rule.getRoomDatabase(),
            gateway = gateway,
            legacy = LegacySmsReceiveOperationsImpl(),
            orchestratorFactory = { gw ->
                SyncConversationOrchestrator(
                    database = rule.getRoomDatabase(),
                    gateway = gw,
                    simCountryForSub = simCountryForSub,
                    participantInitializer = refresher::refreshParticipant,
                )
            },
        )
        val uiBridge = LegacyConversationUiBridgeImpl()
        ConversationUiReadAccess.testOverride = uiBridge
        ConversationSelfIdNotifierAccess.testOverride = uiBridge
        // S13② 重锚前置:通知腿改锚现代通知面(S4 choke 转发)——②内删后
        // BugleNotifications 的 legacy 构建链不存在,sModernNotifier==null 路径消亡;
        // 特征测试的通知断言经 MessagingNotifierImpl(MessagingNotifierImplTest:52 同款
        // 构造:app context + 同一 Room 持有的 bugle_db 的 NotificationDao)在
        // MessagingStyle 面上观测。包装 = 顺序化执行器承载(见 clear 的排空注)。
        BugleNotifications.setModernNotifier(
            SequencedModernNotifier(
                MessagingNotifierImpl(context, rule.getRoomDatabase().notificationDao()),
                notifierExecutor.asCoroutineDispatcher(),
            ),
        )
    }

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
            BugleNotifications.setModernNotifier(null)
        }
    }
}
