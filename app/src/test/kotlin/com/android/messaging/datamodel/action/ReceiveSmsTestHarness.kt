package com.android.messaging.datamodel.action

import android.telephony.SubscriptionManager
import com.android.messaging.CharacterizationTestRule
import com.android.messaging.datamodel.LegacyConversationUiBridgeImpl
import com.android.messaging.datamodel.LegacySmsReceiveOperationsImpl
import dev.bipinnatus.messaging.core.data.TelephonySmsGatewayImpl
import dev.bipinnatus.messaging.core.data.di.ConversationSelfIdNotifierAccess
import dev.bipinnatus.messaging.core.data.di.ConversationUiReadAccess
import dev.bipinnatus.messaging.core.data.di.ReceiveSmsAccess
import dev.bipinnatus.messaging.core.data.participant.ParticipantRefresher
import dev.bipinnatus.messaging.core.data.receive.ReceiveSmsUseCase
import dev.bipinnatus.messaging.core.data.sync.SyncConversationOrchestrator
import dev.bipinnatus.messaging.core.data.sync.SyncPhoneCodec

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
    }

    @JvmStatic
    fun clear() {
        ReceiveSmsAccess.testOverride = null
        ConversationUiReadAccess.testOverride = null
        ConversationSelfIdNotifierAccess.testOverride = null
    }
}
