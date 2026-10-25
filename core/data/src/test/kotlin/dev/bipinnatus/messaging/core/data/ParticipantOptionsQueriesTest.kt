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
package dev.bipinnatus.messaging.core.data

import dev.bipinnatus.messaging.core.data.sync.SyncConversationOrchestrator

import android.content.Context
import dev.bipinnatus.messaging.core.domain.ConversationRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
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
 * S7a P3/P4 数据面测试:participants 域新查询(拉黑列表 / 会话非自身参与者 / 单会话
 * 元数据行)与旧 loader 语义的对照。harness 同 ConversationDaoTest(execSQL 按旧 DDL
 * seed 行;读路径测试,legacy 缝传"写入即炸"哨兵)。
 *
 * 语义锚点:
 *  - 拉黑列表 = `participants WHERE blocked = 1`,无排序(BlockedParticipantsData.java:63-66);
 *  - 会话参与者 = conversation_participants JOIN participants 且排除 self
 *    (PeopleAndOptionsData.java:83-89 + ConversationParticipantsData :60-70 的
 *    getParticipantListExcludingSelf);
 *  - 单会话元数据行 = conversation_list_view 按 _id(PeopleAndOptionsData.java:76-80 的
 *    CONVERSATION_OPTIONS_LOADER)。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ParticipantOptionsQueriesTest {

    private lateinit var db: BugleDatabase
    private lateinit var repository: ConversationRepository

    @Before
    fun setUp() {
        val context = RuntimeEnvironment.getApplication() as Context
        db = BugleDatabase.create(context, "s7a-test-${System.nanoTime()}")
        repository = RoomConversationRepository(
            db,
            object : dev.bipinnatus.messaging.core.data.subscription.ActiveSubscriptionsSource {
                override fun activeSubIds(): Set<Int> = emptySet()
            },
            // S9/T3.1 编排器(本测试不触达,惰性实例);S12 起写面 = 三哨兵 fake。
            SyncConversationOrchestrator(
                database = db,
                gateway = FailingWriteTelephonyGateway(),
                simCountryForSub = { null },
            ),
            FailingWriteTelephonyGateway(),
            FailingMessagingNotifier(),
            FailingUiWrites(),
            FailingUiWrites(),
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun execSql(sql: String) {
        db.openHelper.writableDatabase.execSQL(sql)
    }

    private fun insertParticipant(
        id: Long,
        normalizedDestination: String,
        blocked: Int = 0,
        subId: Int = -2,
        fullName: String? = null,
        sendDestination: String? = null,
        displayDestination: String? = null,
        profilePhotoUri: String? = null,
        subscriptionName: String? = null,
    ) {
        fun orNull(value: String?) = value?.let { "'${it.replace("'", "''")}'" } ?: "NULL"
        execSql(
            "INSERT INTO participants (_id, sub_id, normalized_destination, send_destination, " +
                "display_destination, full_name, profile_photo_uri, blocked, subscription_name) " +
                "VALUES ($id, $subId, '$normalizedDestination', ${orNull(sendDestination)}, " +
                "${orNull(displayDestination)}, ${orNull(fullName)}, ${orNull(profilePhotoUri)}, " +
                "$blocked, ${orNull(subscriptionName)})",
        )
    }

    private fun insertConversationParticipant(id: Long, conversationId: Long, participantId: Long) {
        execSql(
            "INSERT INTO conversation_participants (_id, conversation_id, participant_id) " +
                "VALUES ($id, $conversationId, $participantId)",
        )
    }

    private fun insertConversation(id: Long, sortTimestamp: Long, archiveStatus: Int) {
        execSql(
            "INSERT INTO conversations (_id, sort_timestamp, archive_status) " +
                "VALUES ($id, $sortTimestamp, $archiveStatus)",
        )
    }

    @Test
    fun blockedParticipants_returnsOnlyBlockedRows() = runBlocking {
        insertParticipant(101, "+8610001", blocked = 1, fullName = "Alice")
        insertParticipant(102, "+8610002", blocked = 0, fullName = "Bob")
        insertParticipant(103, "+8610003", blocked = 1)

        val blocked = repository.observeBlockedParticipants().first()

        assertEquals(listOf("101", "103"), blocked.map { it.id })
        // 未拉黑行不出现(102 = Bob,blocked=0)。
        assertTrue(blocked.none { it.id == "102" })
    }

    @Test
    fun conversationParticipants_excludesSelfAndMapsRow() = runBlocking {
        // Self 行(sub_id >= 0)不入域(旧 getParticipantListExcludingSelf)。
        insertParticipant(100, "+8610000", subId = 4, fullName = "Self")
        insertParticipant(
            id = 102,
            normalizedDestination = "+8613800138000",
            blocked = 1,
            fullName = "Alice Zhang",
            sendDestination = "+86 138 0013 8000",
            profilePhotoUri = "content://avatar/2",
        )
        insertParticipant(103, "+8613900139000", sendDestination = "+86 139 0013 9000")
        // conversation_participants 带 FK(conversation_id → conversations._id):
        // 先种会话行。
        insertConversation(id = 7, sortTimestamp = 0, archiveStatus = 0)
        insertConversationParticipant(1, conversationId = 7, participantId = 100)
        insertConversationParticipant(2, conversationId = 7, participantId = 102)
        insertConversationParticipant(3, conversationId = 7, participantId = 103)

        val participants = repository.observeConversationParticipants("7").first()

        assertEquals(listOf("102", "103"), participants.map { it.id })
        val alice = participants.first()
        assertEquals("Alice Zhang", alice.fullName)
        assertEquals("+86 138 0013 8000", alice.sendDestination)
        assertEquals("content://avatar/2", alice.profilePhotoUri)
        assertTrue(alice.blocked)
    }

    @Test
    fun conversationOptions_mapsArchiveStatusAndSortTimestamp() = runBlocking {
        insertConversation(id = 7, sortTimestamp = 1_000L, archiveStatus = 1)

        val options = repository.observeConversationOptions("7").first()

        assertEquals("7", options?.conversationId)
        assertEquals(true, options?.archived)
        assertEquals(1_000L, options?.sortTimestamp)
    }

    @Test
    fun conversationOptions_missingRowEmitsNull() = runBlocking {
        assertNull(repository.observeConversationOptions("404").first())
    }

    @Test
    fun conversationSelfParticipants_returnsSelfRowsWithSubscriptionName() = runBlocking {
        // S7a.5 P-C:按会话取 self 行(sub_id >= 0),供 messages.self_id → 卡名解析;
        // 非自身行不入结果。
        insertParticipant(100, "+8610000", subId = 4, subscriptionName = "卡一")
        insertParticipant(101, "+8610001", subId = 9)
        insertParticipant(102, "+8613800138000")
        insertConversation(id = 7, sortTimestamp = 0, archiveStatus = 0)
        insertConversationParticipant(1, conversationId = 7, participantId = 100)
        insertConversationParticipant(2, conversationId = 7, participantId = 102)
        // 另一会话的 self 不串(会话过滤)。
        insertConversation(id = 8, sortTimestamp = 0, archiveStatus = 0)
        insertConversationParticipant(3, conversationId = 8, participantId = 101)

        val selfs = repository.observeConversationSelfParticipants("7").first()

        assertEquals(listOf("100"), selfs.map { it.id })
        assertEquals("卡一", selfs.single().subscriptionName)
        assertEquals(4, selfs.single().subscriptionId)
    }
}
