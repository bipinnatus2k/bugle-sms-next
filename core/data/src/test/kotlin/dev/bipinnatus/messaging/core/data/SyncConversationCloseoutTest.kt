package dev.bipinnatus.messaging.core.data

import android.content.ContentValues
import android.content.Context
import dev.bipinnatus.messaging.core.data.sync.SyncConversationOrchestrator
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * P3-6（OR-25..28）：会话收尾语义（旧 BugleDatabaseOperations
 * :1153-1178 / :771-805 / :811-820 / :1660-1676）。
 *
 * - OR-25：仅草稿的空会话可删；有非草稿消息则保留。
 * - OR-26：名称/头像重算——单人照片优先、无照片走 letter tile、群发 g 型且 ≤4 人。
 * - OR-27：self-id 落列的 slot 门——slot=-1 不写、slot>=0 才写。
 * - OR-28：按他人地址反查会话——1:1 命中、群发（participant_count>1）不命中、无行 null。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SyncConversationCloseoutTest {

    private lateinit var context: Context
    private lateinit var db: BugleDatabase
    private lateinit var ops: SyncConversationOrchestrator
    private val dbRaw get() = db.openHelper.writableDatabase

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication() as Context
        db = BugleDatabase.create(context, "s16-closeout-${System.nanoTime()}")
        ops = SyncConversationOrchestrator(
            database = db,
            gateway = FakeTelephonyGateway(),
            simCountryForSub = { null },
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun insertParticipant(
        subId: Int = -2,
        normalized: String,
        slotId: Int = 0,
        fullName: String? = null,
        lookupKey: String? = null,
        photoUri: String? = null,
        contactId: Long = -1L,
    ): Long = dbRaw.insert(
        "participants",
        0,
        ContentValues().apply {
            put("sub_id", subId)
            put("sim_slot_id", slotId)
            put("normalized_destination", normalized)
            put("send_destination", normalized)
            put("display_destination", normalized)
            put("full_name", fullName)
            put("lookup_key", lookupKey)
            put("profile_photo_uri", photoUri)
            put("contact_id", contactId)
        },
    )

    private fun insertConversation(
        selfId: Long?,
        threadId: Long = 1L,
        participantCount: Int = 1,
    ): Long = dbRaw.insert(
        "conversations",
        0,
        ContentValues().apply {
            put("sms_thread_id", threadId)
            put("sort_timestamp", 1L)
            put("current_self_id", selfId)
            put("participant_count", participantCount)
        },
    )

    private fun link(conversationId: Long, participantId: Long) {
        dbRaw.insert(
            "conversation_participants",
            0,
            ContentValues().apply {
                put("conversation_id", conversationId)
                put("participant_id", participantId)
            },
        )
    }

    private fun insertMessage(
        conversationId: Long,
        senderId: Long?,
        status: Int = 100,
        received: Long = 1_000L,
    ): Long = dbRaw.insert(
        "messages",
        0,
        ContentValues().apply {
            put("conversation_id", conversationId)
            put("sender_id", senderId)
            put("message_status", status)
            put("message_protocol", 0)
            put("received_timestamp", received)
            put("sent_timestamp", received)
        },
    )

    private fun conversationCount(): Int =
        dbRaw.query("SELECT COUNT(*) FROM conversations").use { cursor ->
            cursor.moveToFirst()
            cursor.getInt(0)
        }

    private fun conversationString(conversationId: Long, column: String): String? =
        dbRaw.query(
            "SELECT $column FROM conversations WHERE _id=?",
            arrayOf(conversationId.toString()),
        ).use { cursor ->
            if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getString(0) else null
        }

    private fun conversationLong(conversationId: Long, column: String): Long? =
        dbRaw.query(
            "SELECT $column FROM conversations WHERE _id=?",
            arrayOf(conversationId.toString()),
        ).use { cursor ->
            if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getLong(0) else null
        }

    @Test
    fun deleteConversationIfEmpty_draftOnly() = runTest {
        val self = insertParticipant(subId = 1, normalized = "self-1")
        val draftOnly = insertConversation(selfId = self, threadId = 1L)
        insertMessage(draftOnly, senderId = self, status = 3) // DRAFT

        val nonDraft = insertConversation(selfId = self, threadId = 2L)
        insertMessage(nonDraft, senderId = self, status = 3)
        insertMessage(nonDraft, senderId = self, status = 100, received = 2_000L)

        assertTrue("仅草稿 → 删会话", ops.deleteConversationIfEmptyInTransaction(draftOnly))
        assertEquals(1, conversationCount())

        assertTrue(
            "有非草稿消息 → 保留",
            !ops.deleteConversationIfEmptyInTransaction(nonDraft),
        )
        assertEquals(1, conversationCount())
    }

    @Test
    fun updateConversationNameAvatar_variants() = runTest {
        // 1) 单人 + 真照片 → icon 取照片 uri，名称取全名。
        val photoPerson = insertParticipant(
            normalized = "+8610001",
            fullName = "Alice",
            lookupKey = "lookup-alice",
            photoUri = "content://photo/alice",
        )
        val single = insertConversation(selfId = null, threadId = 1L)
        link(single, photoPerson)

        ops.updateConversationNameAndAvatarInTransaction(single)

        assertEquals("Alice", conversationString(single, "name"))
        assertEquals(
            "单人照片优先",
            "content://photo/alice",
            conversationString(single, "icon"),
        )

        // 2) 单人无照片、有姓名 → letter tile。
        val letterPerson = insertParticipant(
            normalized = "+8610002",
            fullName = "Bob",
            lookupKey = "lookup-bob",
        )
        val letterConv = insertConversation(selfId = null, threadId = 2L)
        link(letterConv, letterPerson)

        ops.updateConversationNameAndAvatarInTransaction(letterConv)

        assertEquals("Bob", conversationString(letterConv, "name"))
        val letterIcon = conversationString(letterConv, "icon").orEmpty()
        assertTrue("letter tile 形态（实际：$letterIcon）", letterIcon.contains("messaging://avatar/l"))
        assertTrue(letterIcon.contains("n=Bob"))

        // 3) 群发 5 人 → g 型且最多 4 层，名称以 ", " 拼接。
        val group = insertConversation(selfId = null, threadId = 3L, participantCount = 5)
        repeat(5) { index ->
            link(
                group,
                insertParticipant(
                    normalized = "+861001$index",
                    fullName = "Member$index",
                    lookupKey = "lookup-$index",
                ),
            )
        }

        ops.updateConversationNameAndAvatarInTransaction(group)

        val groupName = conversationString(group, "name").orEmpty()
        assertTrue("群发名称逗号拼接（实际：$groupName）", groupName.contains(", "))
        val groupIcon = conversationString(group, "icon").orEmpty()
        assertTrue("g 型头像（实际：$groupIcon）", groupIcon.contains("messaging://avatar/g"))
        assertEquals("最多 4 层 p 参数", 4, Regex("[?&]p=").findAll(groupIcon).count())
    }

    @Test
    fun updateConversationSelfId_slotGate() = runTest {
        val conversationId = insertConversation(selfId = null, threadId = 1L)
        val inactive = insertParticipant(subId = 2, normalized = "self-inactive", slotId = -1)
        val active = insertParticipant(subId = 3, normalized = "self-active", slotId = 0)

        assertTrue(
            "slot=-1 → 不落列",
            !ops.updateConversationSelfIdInTransaction(conversationId, inactive),
        )
        assertNull(conversationLong(conversationId, "current_self_id"))

        assertTrue(
            "slot>=0 → 落列",
            ops.updateConversationSelfIdInTransaction(conversationId, active),
        )
        assertEquals(active, conversationLong(conversationId, "current_self_id"))
    }

    @Test
    fun conversationFromOtherParticipantDestination_onlyOneToOne() = runTest {
        // 1:1 → 命中。
        val oneToOne = insertConversation(selfId = null, threadId = 1L, participantCount = 1)
        val other = insertParticipant(normalized = "+8610001")
        link(oneToOne, other)
        assertEquals(
            oneToOne,
            ops.conversationFromOtherParticipantDestination("+8610001"),
        )

        // 群发（participant_count>1）→ 不命中。
        val group = insertConversation(selfId = null, threadId = 2L, participantCount = 2)
        val groupMember = insertParticipant(normalized = "+8610002")
        link(group, groupMember)
        assertNull(
            "群发不命中",
            ops.conversationFromOtherParticipantDestination("+8610002"),
        )

        // 无行 → null。
        assertNull(ops.conversationFromOtherParticipantDestination("+8619999"))
    }
}
