package dev.bipinnatus.messaging.core.data

import android.content.Context
import dev.bipinnatus.messaging.core.data.sync.SyncConversationOrchestrator
import dev.bipinnatus.messaging.core.data.sync.SyncParticipant
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * OR-17..19：参与者 get-or-create 与收件人 sanitize（旧 BugleDatabaseOperations
 * :1599-1614 的 initializer 门 + :98-135 的去重/去 self）。
 *
 * - OR-17：contactId 未解析时先跑 participantInitializer；已解析壳直接落库不刷新；
 * - OR-18：self/other 各两次幂等（同一 id），缓存键 = SELF(subId) / normalized；
 * - OR-19：sanitize 走公开发送链 `getOrCreateConversationFromRecipients`——重复收件人去重、
 *   群发剔 self、全员 self 原样保留（不测 private）。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SyncParticipantGetOrCreateTest {

    private lateinit var context: Context
    private lateinit var db: BugleDatabase
    private val dbRaw get() = db.openHelper.writableDatabase

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication() as Context
        db = BugleDatabase.create(context, "s16-participant-${System.nanoTime()}")
    }

    @After
    fun tearDown() {
        db.close()
    }

    private class RecordingGateway : FakeTelephonyGateway() {
        val threadRecipientCalls = mutableListOf<List<String>>()
        private var nextThreadId = 500L

        override suspend fun getOrCreateThreadId(recipients: List<String>): Long {
            threadRecipientCalls += recipients
            return nextThreadId++
        }
    }

    private fun orchestrator(
        gateway: FakeTelephonyGateway = FakeTelephonyGateway(),
        selfNumbers: Set<String> = emptySet(),
        initializer: (SyncParticipant) -> SyncParticipant = { it },
    ): SyncConversationOrchestrator =
        SyncConversationOrchestrator(
            database = db,
            gateway = gateway,
            simCountryForSub = { null },
            participantInitializer = initializer,
            normalizedSelfNumbers = { selfNumbers },
        )

    private fun participantCount(normalizedDestination: String): Int =
        dbRaw.query(
            "SELECT COUNT(*) FROM participants WHERE normalized_destination = ?",
            arrayOf(normalizedDestination),
        ).use { cursor ->
            cursor.moveToFirst()
            cursor.getInt(0)
        }

    private fun participantSubId(participantId: Long): Int =
        dbRaw.query("SELECT sub_id FROM participants WHERE _id = ?", arrayOf(participantId.toString()))
            .use { cursor ->
                cursor.moveToFirst()
                cursor.getInt(0)
            }

    @Test
    fun participantInitializer_onlyForUnresolvedContactId() = runTest {
        val initialized = mutableListOf<SyncParticipant>()
        val ops = orchestrator(
            initializer = { participant ->
                initialized += participant
                participant.copy(contactId = 42L)
            },
        )

        val raw = ops.newOtherParticipant("+8610001", 1)
        assertEquals("原始壳未解析", -1L, raw.contactId)
        val id = ops.getOrCreateParticipant(raw)

        assertEquals("未解析 → initializer 一次", 1, initialized.size)
        assertEquals(1, participantCount("+8610001"))
        assertEquals(SyncParticipant.OTHER_THAN_SELF_SUB_ID, participantSubId(id))

        // 已解析壳（不同号码，绕过首个号码的缓存）→ 直接落库，不再刷新。
        val resolved = ops.newOtherParticipant("+8610002", 1).copy(contactId = 77L)
        ops.getOrCreateParticipant(resolved)

        assertEquals("已解析 → initializer 不调用", 1, initialized.size)
        assertEquals(1, participantCount("+8610002"))
    }

    @Test
    fun participantGetOrCreate_selfAndOther_idempotent() = runTest {
        var initializerCalls = 0
        val ops = orchestrator(
            initializer = { participant ->
                initializerCalls++
                participant.copy(contactId = 9L)
            },
        )

        val self = SyncParticipant.selfParticipant(2).copy(contactId = -1L)
        val selfId = ops.getOrCreateParticipant(self)
        assertEquals("self 幂等（缓存/库命中）", selfId, ops.getOrCreateParticipant(self))
        assertEquals("self 行按 sub_id 键", 2, participantSubId(selfId))

        val other = ops.newOtherParticipant("+8610003", 1)
        val otherId = ops.getOrCreateParticipant(other)
        assertEquals("other 幂等（缓存/库命中）", otherId, ops.getOrCreateParticipant(other))
        assertEquals("other 行 sub_id=-2", SyncParticipant.OTHER_THAN_SELF_SUB_ID, participantSubId(otherId))

        assertEquals("两个键各初始化一次", 2, initializerCalls)
    }

    @Test
    fun sanitizeRecipients_dedupeRemoveSelfKeepAllSelf() = runTest {
        // 1) 重复收件人 → 去重（线程解析只见一个目的地）。
        val dedupeGateway = RecordingGateway()
        orchestrator(dedupeGateway)
            .getOrCreateConversationFromRecipients(listOf("+8610001", "+8610001"))
        assertEquals(listOf("+8610001"), dedupeGateway.threadRecipientCalls.single())

        // 2) 群发含 self → 剔 self（只留他人）。
        val groupGateway = RecordingGateway()
        orchestrator(groupGateway, selfNumbers = setOf("+8610002"))
            .getOrCreateConversationFromRecipients(listOf("+8610001", "+8610002"))
        assertEquals(listOf("+8610001"), groupGateway.threadRecipientCalls.single())

        // 3) 全员 self（双卡本机自聊）→ 原样保留。
        val allSelfGateway = RecordingGateway()
        orchestrator(allSelfGateway, selfNumbers = setOf("+8610001", "+8610002"))
            .getOrCreateConversationFromRecipients(listOf("+8610001", "+8610002"))
        assertEquals(
            listOf("+8610001", "+8610002"),
            allSelfGateway.threadRecipientCalls.single().sorted(),
        )
    }
}
