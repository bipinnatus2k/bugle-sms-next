/*
 * Copyright (C) 2026 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package dev.bipinnatus.messaging.core.data.participant

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.provider.Telephony
import android.telephony.SubscriptionManager
import dev.bipinnatus.messaging.core.data.BugleDatabase
import dev.bipinnatus.messaging.core.data.FakeTelephonyProvider
import dev.bipinnatus.messaging.core.data.TelephonySmsGatewayImpl
import dev.bipinnatus.messaging.core.data.datastore.MessagingDataStore
import dev.bipinnatus.messaging.core.data.di.ConversationSelfIdNotifierAccess
import dev.bipinnatus.messaging.core.data.di.ConversationUiReadAccess
import dev.bipinnatus.messaging.core.data.di.SyncAccess
import dev.bipinnatus.messaging.core.data.receive.LegacySmsReceiveOperations
import dev.bipinnatus.messaging.core.data.receive.ReceiveSmsUseCase
import dev.bipinnatus.messaging.core.data.sync.SyncConversationOrchestrator
import dev.bipinnatus.messaging.core.data.sync.SyncPhoneCodec
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSubscriptionManager

/**
 * S6 真机回归复现(对端参与者被写成卡1号码):**生产同款装配**——订阅信息/国别源接
 * ShadowSubscriptionManager(卡1 = 默认 SMS 订阅),CP2 用 FakeContactsProvider(无匹配),
 * 权限齐备。锁定两条路径下的行完整性:
 *  1. 注入接收([ReceiveSmsUseCase.receive])后:对端行 normalized/send = 对端号,
 *     self(-1) 行不被对端数据污染;
 *  2. 批量刷新([ParticipantRefreshService.refreshParticipants] FULL)后:对端行号码
 *     **仍**是对端号(self 行获得卡1号码才是正确行为)。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ParticipantIntegrityReproTest {

    private lateinit var context: Context
    private lateinit var db: BugleDatabase
    private lateinit var dataStore: MessagingDataStore
    private lateinit var useCase: ReceiveSmsUseCase
    private lateinit var refreshService: ParticipantRefreshService
    private lateinit var codec: SyncPhoneCodec

    /** 卡1(默认 SMS 订阅)与对端号码。 */
    private val sim1Number = "+15550009999"
    private val peerNumber = "16502531234"
    private val peerNormalized = "+16502531234"

    @Before
    fun setUp() = runBlocking {
        context = RuntimeEnvironment.getApplication() as Context
        Shadows.shadowOf(context as android.app.Application).grantPermissions(
            Manifest.permission.READ_CONTACTS,
            Manifest.permission.READ_PHONE_STATE,
        )
        val shadowSm = Shadows.shadowOf(context.getSystemService(SubscriptionManager::class.java))
        shadowSm.setActiveSubscriptionInfoList(
            arrayListOf(
                ShadowSubscriptionManager.SubscriptionInfoBuilder.newBuilder()
                    .setId(1).setSimSlotIndex(0).setIccId("icc1").setCountryIso("us")
                    .setNumber(sim1Number).setDisplayName("SIM1").setIconTint(111)
                    .buildSubscriptionInfo(),
            ),
        )

        db = BugleDatabase.create(context, "pir")
        dataStore = MessagingDataStore.create(context)

        // 生产同款装配(DataModule 的源形态):订阅信息/国别从 SubscriptionManager 读。
        codec = SyncPhoneCodec(
            simCountryForSub = { subId ->
                val effective = if (subId == -1) 1 else subId
                context.getSystemService(SubscriptionManager::class.java)
                    ?.getActiveSubscriptionInfo(effective)?.countryIso?.uppercase()
                    ?.takeIf { it.isNotEmpty() }
            },
            defaultSmsSubscriptionId = { 1 },
        )
        val refresher = ParticipantRefresher(
            context = context,
            codec = codec,
            subscriptionInfoForSub = { subId ->
                val effective = if (subId == -1) 1 else subId
                context.getSystemService(SubscriptionManager::class.java)
                    ?.getActiveSubscriptionInfo(effective)
            },
        )
        FakeTelephonyProvider.create("sms")
        FakeTelephonyProvider.create("mms")
        val threads = FakeTelephonyProvider.create("mms-sms")
        threads.db().execSQL("INSERT INTO threads (_id, recipient_ids) VALUES (100, '1')")
        threads.db().execSQL(
            "INSERT INTO canonical_addresses (_id, address) VALUES (1, '$peerNumber')",
        )
        val gateway = TelephonySmsGatewayImpl(context)
        val refreshServiceLocal = ParticipantRefreshService(
            context = context,
            database = db,
            dataStore = dataStore,
            refresher = refresher,
            gateway = gateway,
            defaultSmsSubscriptionId = { 1 },
            activeSubscriptionInfoList = {
                context.getSystemService(SubscriptionManager::class.java)
                    ?.activeSubscriptionInfoList.orEmpty()
            },
        )
        refreshService = refreshServiceLocal
        useCase = ReceiveSmsUseCase(
            context = context,
            database = db,
            gateway = gateway,
            legacy = FakeLegacyOps(),
            // u9:门禁面与本测试无关(参与者完整性),UNKNOWN = 照常接收的忠实语义。
            analyzer = UnknownAnalyzer,
            interceptRules = UnknownRules,
            orchestratorFactory = { gw ->
                SyncConversationOrchestrator(
                    database = db,
                    gateway = gw,
                    simCountryForSub = { subId ->
                        val effective = if (subId == -1) 1 else subId
                        context.getSystemService(SubscriptionManager::class.java)
                            ?.getActiveSubscriptionInfo(effective)?.countryIso?.uppercase()
                            ?.takeIf { it.isNotEmpty() }
                    },
                    defaultSmsSubscriptionId = { 1 },
                    participantInitializer = refresher::refreshParticipant,
                )
            },
            isSecondaryUser = { false },
        )
        SyncAccess.testOverride = RecordingSync()
        ConversationUiReadAccess.testOverride = FakeUiReads()
        ConversationSelfIdNotifierAccess.testOverride = FakeSelfIdNotifier()
    }

    @After
    fun tearDown() {
        SyncAccess.testOverride = null
        ConversationUiReadAccess.testOverride = null
        ConversationSelfIdNotifierAccess.testOverride = null
        db.close()
    }

    @Test
    fun peerRowSurvivesReceiveAndFullRefreshWithOwnNumber() = runBlocking {
        // 1) 注入一条来自对端的短信(D1 注入器同款 ContentValues 形状)。
        val values = ContentValues().apply {
            put(Telephony.Sms.ADDRESS, peerNumber)
            put(Telephony.Sms.BODY, "hello from peer")
            put(Telephony.Sms.Inbox.DATE, 2_000L)
            put(Telephony.Sms.Inbox.READ, 0)
            put(Telephony.Sms.Inbox.SEEN, 0)
            put(Telephony.Sms.SUBSCRIPTION_ID, -1)
        }
        useCase.receive(values)

        // 接收后:对端行 = 对端号;self(-1) 行不得被对端数据污染。
        val afterReceive = dumpParticipants()
        val peerAfterReceive = afterReceive.single { it.subId == -2 }
        assertEquals(peerNormalized, peerAfterReceive.normalized)
        assertEquals(
            "send column keeps the raw form (legacy toContentValues semantics)",
            peerNumber,
            peerAfterReceive.send,
        )
        val selfAfterReceive = afterReceive.single { it.subId == -1 }
        assertTrue(
            "self must not carry the peer number after receive: $selfAfterReceive",
            selfAfterReceive.normalized != peerNormalized,
        )

        // 2) 全量刷新(应用启动/联系人变更触发的同一入口)。
        refreshService.refreshParticipants(ParticipantRefresher.RefreshMode.FULL)

        val afterRefresh = dumpParticipants()
        val peerAfterRefresh = afterRefresh.single { it.subId == -2 }
        assertEquals(
            "peer row must keep its own number after FULL refresh",
            peerNormalized,
            peerAfterRefresh.normalized,
        )
        assertEquals(peerNumber, peerAfterRefresh.send)
        val selfAfterRefresh = afterRefresh.single { it.subId == -1 }
        assertEquals(
            "self row should now carry the SIM1 number (normalization fix)",
            sim1Number,
            selfAfterRefresh.normalized,
        )
    }

    private fun dumpParticipants(): List<ParticipantSnapshot> {
        val rows = ArrayList<ParticipantSnapshot>()
        db.openHelper.writableDatabase.query(
            "SELECT _id, sub_id, normalized_destination, send_destination, " +
                "display_destination, full_name FROM participants ORDER BY _id",
        ).use { cursor ->
            while (cursor.moveToNext()) {
                fun s(idx: Int) = if (cursor.isNull(idx)) null else cursor.getString(idx)
                rows.add(
                    ParticipantSnapshot(
                        id = cursor.getLong(0),
                        subId = cursor.getInt(1),
                        normalized = s(2),
                        send = s(3),
                        display = s(4),
                        fullName = s(5),
                    ),
                )
            }
        }
        return rows
    }

    private data class ParticipantSnapshot(
        val id: Long,
        val subId: Int,
        val normalized: String?,
        val send: String?,
        val display: String?,
        val fullName: String?,
    )

    // ------------------------------------------------------------------ 替身

    private class RecordingSync : dev.bipinnatus.messaging.core.domain.SyncService {
        val inserted = mutableListOf<Long>()
        override fun onNewMessageInserted(timestamp: Long) {
            inserted.add(timestamp)
        }
        override suspend fun sync(full: Boolean, startTimestamp: Long) =
            dev.bipinnatus.messaging.core.domain.SyncResult(started = false)
        override suspend fun shouldSync(full: Boolean, startTimestamp: Long) = false
        override fun startSyncBatch(upperBoundTimestamp: Long) = Unit
        override fun isBatchDirty(lowerBoundTimestamp: Long) = false
        override fun complete() = Unit
        override fun isSyncing() = false
        override fun isSyncing(upperBoundTimestamp: Long) = false
        override suspend fun delayUntilFullSync(startTimestamp: Long) = 0L
        override suspend fun hasFirstSyncCompleted() = false
        override suspend fun resetLastSyncTimestamps() = Unit
        override fun observeInitialSyncPending() = kotlinx.coroutines.flow.flowOf(false)
    }

    private class FakeUiReads : dev.bipinnatus.messaging.core.data.di.ConversationUiReadAccess.ConversationUiReads {
        override fun isFocusedConversation(conversationId: String) = false
        override fun isNewMessageObservable(conversationId: String) = false
    }

    private class FakeSelfIdNotifier : dev.bipinnatus.messaging.core.data.di.ConversationSelfIdNotifierAccess.ConversationSelfIdNotifier {
        override fun broadcastConversationSelfIdChange(conversationId: String, selfId: String?) = Unit
    }

    /** u9:恒 UNKNOWN 的分析器替身(参与者完整性测试与门禁无关;UNKNOWN = 照常)。 */
    private object UnknownRules : dev.bipinnatus.messaging.core.domain.InterceptRulesSource {
        override fun codeRules() = emptyList<dev.bipinnatus.messaging.core.domain.CustomCodeRule>()
        override fun spamRules() = emptyList<dev.bipinnatus.messaging.core.domain.CustomSpamRule>()
        override fun senderVerdict(destination: String) =
            dev.bipinnatus.messaging.core.domain.SenderVerdict.NEUTRAL
    }
    private object UnknownAnalyzer : dev.bipinnatus.messaging.core.domain.SmsContentAnalyzer {
        override suspend fun analyze(
            sender: String,
            body: String,
            subId: Int,
        ) = dev.bipinnatus.messaging.core.domain.MessageAnalysis.unknown()
    }

    private class FakeLegacyOps : dev.bipinnatus.messaging.core.data.receive.LegacySmsReceiveOperations {
        override fun notifyReceiveHandled(conversationId: String) = Unit
        override fun toastMessageReceived(
            conversationId: String,
            senderDisplayName: String?,
            messageText: String,
        ) = Unit
    }
}
